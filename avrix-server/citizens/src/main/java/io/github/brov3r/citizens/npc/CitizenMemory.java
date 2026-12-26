package io.github.brov3r.citizens.npc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/**
 * Stores bounded per-citizen player facts in memory and persists non-temporary facts in SQLite.
 * <p>
 * Facts are scoped by citizen identifier, stable case-sensitive plugin player key and namespaced
 * fact key. Expired facts are pruned on access and insertion, the total number of facts per
 * citizen is bounded across all players, and temporary facts remain in memory only. Mutations are
 * queued asynchronously through the owning {@link CitizenStore} without blocking the caller.
 */
final class CitizenMemory {
    private static final Logger LOGGER = LoggerFactory.getLogger(CitizenMemory.class);
    private static final boolean DEFAULT_ENABLED = true;
    private static final int DEFAULT_MAX_FACTS_PER_CITIZEN = 128;
    private static final int MIN_FACTS_PER_CITIZEN = 1;
    private static final int MAX_FACTS_PER_CITIZEN = 1024;
    private static final int MAX_PLAYER_KEY_LENGTH = 128;
    private static final int MAX_VALUE_LENGTH = 512;
    private static final long MAX_TTL_SECONDS = 31_536_000L;

    private final CitizenStore store;
    private final boolean enabled;
    private final int maxFactsPerCitizen;
    private final LongSupplier clock;
    private final Map<UUID, LinkedHashMap<FactKey, Fact>> facts = new LinkedHashMap<>();

    /**
     * Creates memory state from the configuration root using the system clock.
     *
     * @param store persistence store that owns the citizen scope, not closed by this class
     * @param root  configuration root containing the {@code memory} section, may be null
     * @throws NullPointerException if store is null
     */
    CitizenMemory(CitizenStore store, ConfigurationNode root) {
        this(store, root, System::currentTimeMillis);
    }

    /**
     * Creates memory state from the configuration root with an injectable millisecond clock.
     *
     * @param store persistence store that owns the citizen scope, not closed by this class
     * @param root  configuration root containing the {@code memory} section, may be null
     * @param clock clock returning the current time in milliseconds
     * @throws NullPointerException if store or clock is null
     */
    CitizenMemory(CitizenStore store, ConfigurationNode root, LongSupplier clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
        ConfigurationNode memory = root == null ? null : root.node("memory");
        this.enabled = Routines.readBoolean(memory == null ? null : memory.node("enabled"),
                DEFAULT_ENABLED);
        this.maxFactsPerCitizen = Routines.readClampedInt(
                memory == null ? null : memory.node("maxFactsPerCitizen"),
                DEFAULT_MAX_FACTS_PER_CITIZEN, MIN_FACTS_PER_CITIZEN, MAX_FACTS_PER_CITIZEN);
        List<CitizenStore.LoadedFact> preloaded = store.consumeLoadedMemory();
        if (enabled) {
            loadPersistedFacts(preloaded);
        }
    }

    private void loadPersistedFacts(List<CitizenStore.LoadedFact> preloaded) {
        long now = clock.getAsLong();
        for (CitizenStore.LoadedFact loaded : preloaded) {
            UUID id = loaded.citizenId();
            FactKey key = new FactKey(loaded.playerKey(), loaded.factKey());
            if (isExpired(loaded.expiresAt(), now)) {
                deletePersisted(id, key);
                continue;
            }
            LinkedHashMap<FactKey, Fact> citizenFacts = facts.get(id);
            if (citizenFacts == null) {
                citizenFacts = new LinkedHashMap<>();
                facts.put(id, citizenFacts);
            }
            if (citizenFacts.size() >= maxFactsPerCitizen) {
                continue;
            }
            citizenFacts.putIfAbsent(key, new Fact(loaded.value(), loaded.expiresAt(), false));
        }
    }

    /**
     * Stores or updates a player fact for the citizen when the arguments are valid and the
     * per-citizen cap allows it. Existing facts may be updated at the cap, temporary facts are
     * never persisted, and expired facts are purged before the cap is checked.
     *
     * @param id         identifier of the citizen
     * @param playerKey  stable case-sensitive plugin player key
     * @param key        namespaced fact key accepted by {@link Citizen#validPersonalityId(String)}
     * @param value      fact value of at most 512 characters
     * @param ttlSeconds lifetime in seconds, zero for no expiry, at most 31536000
     * @param temporary  whether the fact must remain in memory only
     * @return true when the fact was stored, false when rejected or memory is disabled
     */
    synchronized boolean remember(UUID id, String playerKey, String key, String value,
            long ttlSeconds, boolean temporary) {
        if (!enabled || !validArguments(id, playerKey, key, value, ttlSeconds)) {
            return false;
        }
        long now = clock.getAsLong();
        long expiresAt = ttlSeconds == 0L ? 0L : now + ttlSeconds * 1000L;
        FactKey factKey = new FactKey(playerKey, key);
        purgeExpired(id, now);
        LinkedHashMap<FactKey, Fact> citizenFacts = facts.get(id);
        Fact previous = citizenFacts == null ? null : citizenFacts.get(factKey);
        if (previous == null) {
            if (citizenFacts != null && citizenFacts.size() >= maxFactsPerCitizen) {
                return false;
            }
            if (citizenFacts == null) {
                citizenFacts = new LinkedHashMap<>();
                facts.put(id, citizenFacts);
            }
            Fact fact = new Fact(value, expiresAt, temporary);
            citizenFacts.put(factKey, fact);
            if (!temporary) {
                savePersisted(id, factKey, fact);
            }
            return true;
        }
        Fact fact = new Fact(value, expiresAt, temporary);
        citizenFacts.put(factKey, fact);
        if (temporary) {
            if (!previous.temporary()) {
                deletePersisted(id, factKey);
            }
        } else {
            savePersisted(id, factKey, fact);
        }
        return true;
    }

    synchronized boolean hasFacts(UUID id) {
        return enabled && facts.containsKey(id);
    }

    /**
     * Recalls an unexpired fact for the citizen and player key. Expired facts are purged on access.
     *
     * @param id        identifier of the citizen
     * @param playerKey stable case-sensitive plugin player key
     * @param key       namespaced fact key
     * @return stored value, or an empty result when absent, expired, invalid, or disabled
     */
    synchronized Optional<String> recall(UUID id, String playerKey, String key) {
        if (!enabled || id == null || !validPlayerKey(playerKey)
                || !Citizen.validPersonalityId(key)) {
            return Optional.empty();
        }
        long now = clock.getAsLong();
        purgeExpired(id, now);
        LinkedHashMap<FactKey, Fact> citizenFacts = facts.get(id);
        if (citizenFacts == null) {
            return Optional.empty();
        }
        Fact fact = citizenFacts.get(new FactKey(playerKey, key));
        return fact == null ? Optional.empty() : Optional.of(fact.value());
    }

    /**
     * Removes a matching fact in memory and queues deletion of its persisted copy unless the
     * operation is temporary and the stored fact is also temporary.
     *
     * @param id        identifier of the citizen
     * @param playerKey stable case-sensitive plugin player key
     * @param key       namespaced fact key
     * @param temporary whether the operation must not persist a deletion
     * @return true when a matching unexpired fact was removed, false otherwise
     */
    synchronized boolean forget(UUID id, String playerKey, String key, boolean temporary) {
        if (!enabled || id == null || !validPlayerKey(playerKey)
                || !Citizen.validPersonalityId(key)) {
            return false;
        }
        long now = clock.getAsLong();
        purgeExpired(id, now);
        LinkedHashMap<FactKey, Fact> citizenFacts = facts.get(id);
        if (citizenFacts == null) {
            return false;
        }
        FactKey factKey = new FactKey(playerKey, key);
        Fact removed = citizenFacts.remove(factKey);
        if (removed == null) {
            return false;
        }
        if (citizenFacts.isEmpty()) {
            facts.remove(id);
        }
        if (!removed.temporary() || !temporary) {
            deletePersisted(id, factKey);
        }
        return true;
    }

    /**
     * Removes all in-memory facts of the citizen without touching persisted rows.
     *
     * @param id identifier of the citizen, ignored when null
     */
    synchronized void remove(UUID id) {
        if (id != null) {
            facts.remove(id);
        }
    }

    private void purgeExpired(UUID id, long now) {
        LinkedHashMap<FactKey, Fact> citizenFacts = facts.get(id);
        if (citizenFacts == null) {
            return;
        }
        List<FactKey> persistedExpired = new ArrayList<>();
        Iterator<Map.Entry<FactKey, Fact>> iterator = citizenFacts.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<FactKey, Fact> entry = iterator.next();
            Fact fact = entry.getValue();
            if (isExpired(fact.expiresAt(), now)) {
                if (!fact.temporary()) {
                    persistedExpired.add(entry.getKey());
                }
                iterator.remove();
            }
        }
        if (citizenFacts.isEmpty()) {
            facts.remove(id);
        }
        for (FactKey key : persistedExpired) {
            deletePersisted(id, key);
        }
    }

    private static boolean validArguments(UUID id, String playerKey, String key, String value,
            long ttlSeconds) {
        return id != null && validPlayerKey(playerKey) && Citizen.validPersonalityId(key)
                && value != null && value.length() <= MAX_VALUE_LENGTH
                && ttlSeconds >= 0L && ttlSeconds <= MAX_TTL_SECONDS;
    }

    private static boolean validPlayerKey(String playerKey) {
        return playerKey != null && !playerKey.isBlank()
                && playerKey.length() <= MAX_PLAYER_KEY_LENGTH;
    }

    private static boolean isExpired(long expiresAt, long now) {
        return expiresAt != 0L && expiresAt <= now;
    }

    private void savePersisted(UUID id, FactKey key, Fact fact) {
        CompletableFuture<Void> future = store.saveMemoryFact(
                id, key.playerKey(), key.factKey(), fact.value(), fact.expiresAt());
        future.whenComplete((ignored, failure) -> {
            if (failure != null) {
                LOGGER.warn("Failed to persist memory fact {} for citizen {} and player {}",
                        key.factKey(), id, key.playerKey(), failure);
            }
        });
    }

    private void deletePersisted(UUID id, FactKey key) {
        CompletableFuture<Void> future = store.deleteMemoryFact(
                id, key.playerKey(), key.factKey());
        future.whenComplete((ignored, failure) -> {
            if (failure != null) {
                LOGGER.warn("Failed to delete memory fact {} for citizen {} and player {}",
                        key.factKey(), id, key.playerKey(), failure);
            }
        });
    }

    private record FactKey(String playerKey, String factKey) {
    }

    private record Fact(String value, long expiresAt, boolean temporary) {
    }
}
