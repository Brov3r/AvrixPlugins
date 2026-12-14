package io.github.brov3r.citizens.api;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Thread-safe registry of dialogue providers, availability conditions, actions, and per-NPC
 * bindings.
 * <p>
 * Dialogue identifiers must be namespaced and lower-case, for example {@code example:dialogue}.
 * Ownership is tracked by object identity, and an identifier, condition, or action cannot be
 * replaced while it is registered. Owner callbacks are never invoked while the registry lock is
 * held.
 */
public final class DialogueRegistry {

    private static final Pattern ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]*:[a-z0-9][a-z0-9._-]*");

    private final Object lock = new Object();
    private final Map<String, Entry> entries = new HashMap<>();
    private final Map<UUID, Binding> bindings = new HashMap<>();

    /**
     * Creates an empty dialogue registry.
     */
    public DialogueRegistry() {
    }

    /**
     * Registers a dialogue provider under a namespaced lower-case identifier.
     *
     * @param owner object that owns the registration, compared by identity
     * @param id namespaced lower-case dialogue identifier, for example {@code example:dialogue}
     * @param provider provider that produces dialogue pages for the identifier
     * @throws NullPointerException if owner, id, or provider is null
     * @throws IllegalArgumentException if the identifier is not namespaced lower-case
     * @throws IllegalStateException if the identifier is owned by another object or already has a
     *                               registered provider
     */
    public void register(Object owner, String id, DialogueProvider provider) {
        Objects.requireNonNull(owner, "owner");
        String validId = requireValidId(id);
        Objects.requireNonNull(provider, "provider");
        synchronized (lock) {
            Entry entry = entries.get(validId);
            if (entry == null) {
                Entry created = new Entry(owner);
                created.provider = provider;
                entries.put(validId, created);
                return;
            }
            requireOwned(entry, owner, validId);
            if (entry.provider != null) {
                throw new IllegalStateException("Dialogue provider already registered: " + validId);
            }
            entry.provider = provider;
        }
    }

    /**
     * Registers an availability condition for a namespaced lower-case dialogue identifier.
     *
     * @param owner object that owns the registration, compared by identity
     * @param id namespaced lower-case dialogue identifier, for example {@code example:dialogue}
     * @param condition predicate deciding whether the dialogue is available for a context
     * @throws NullPointerException if owner, id, or condition is null
     * @throws IllegalArgumentException if the identifier is not namespaced lower-case
     * @throws IllegalStateException if the identifier is owned by another object or already has a
     *                               registered condition
     */
    public void registerCondition(Object owner, String id, Predicate<DialogueContext> condition) {
        Objects.requireNonNull(owner, "owner");
        String validId = requireValidId(id);
        Objects.requireNonNull(condition, "condition");
        synchronized (lock) {
            Entry entry = entries.get(validId);
            if (entry == null) {
                Entry created = new Entry(owner);
                created.condition = condition;
                entries.put(validId, created);
                return;
            }
            requireOwned(entry, owner, validId);
            if (entry.condition != null) {
                throw new IllegalStateException("Dialogue condition already registered: " + validId);
            }
            entry.condition = condition;
        }
    }

    /**
     * Registers a dialogue action under a namespaced lower-case identifier.
     *
     * @param owner object that owns the registration, compared by identity
     * @param id namespaced lower-case dialogue identifier, for example {@code example:dialogue}
     * @param action action executed for player dialogue input
     * @throws NullPointerException if owner, id, or action is null
     * @throws IllegalArgumentException if the identifier is not namespaced lower-case
     * @throws IllegalStateException if the identifier is owned by another object or already has a
     *                               registered action
     */
    public void registerAction(Object owner, String id, DialogueAction action) {
        Objects.requireNonNull(owner, "owner");
        String validId = requireValidId(id);
        Objects.requireNonNull(action, "action");
        synchronized (lock) {
            Entry entry = entries.get(validId);
            if (entry == null) {
                Entry created = new Entry(owner);
                created.action = action;
                entries.put(validId, created);
                return;
            }
            requireOwned(entry, owner, validId);
            if (entry.action != null) {
                throw new IllegalStateException("Dialogue action already registered: " + validId);
            }
            entry.action = action;
        }
    }

    /**
     * Finds the provider registered for a dialogue identifier.
     *
     * @param id dialogue identifier to look up, may be null or invalid
     * @return registered provider, or an empty optional when absent or the identifier is invalid
     */
    public Optional<DialogueProvider> find(String id) {
        if (!isValidId(id)) {
            return Optional.empty();
        }
        synchronized (lock) {
            Entry entry = entries.get(id);
            return entry == null ? Optional.empty() : Optional.ofNullable(entry.provider);
        }
    }

    /**
     * Finds the availability condition registered for a dialogue identifier.
     *
     * @param id dialogue identifier to look up, may be null or invalid
     * @return registered condition, or an empty optional when absent or the identifier is invalid
     */
    public Optional<Predicate<DialogueContext>> condition(String id) {
        if (!isValidId(id)) {
            return Optional.empty();
        }
        synchronized (lock) {
            Entry entry = entries.get(id);
            return entry == null ? Optional.empty() : Optional.ofNullable(entry.condition);
        }
    }

    /**
     * Finds the action registered for a dialogue identifier.
     *
     * @param id dialogue identifier to look up, may be null or invalid
     * @return registered action, or an empty optional when absent or the identifier is invalid
     */
    public Optional<DialogueAction> action(String id) {
        if (!isValidId(id)) {
            return Optional.empty();
        }
        synchronized (lock) {
            Entry entry = entries.get(id);
            return entry == null ? Optional.empty() : Optional.ofNullable(entry.action);
        }
    }

    /**
     * Removes every dialogue registration and NPC binding owned by the given object.
     *
     * @param owner object whose registrations and bindings are removed, compared by identity
     * @throws NullPointerException if owner is null
     */
    public void unregisterAll(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (lock) {
            entries.values().removeIf(entry -> entry.owner == owner);
            bindings.values().removeIf(binding -> binding.owner == owner);
        }
    }

    /**
     * Removes all dialogue registrations, conditions, actions, and NPC bindings.
     */
    public void clear() {
        synchronized (lock) {
            entries.clear();
            bindings.clear();
        }
    }

    /**
     * Binds a citizen NPC identifier directly to a dialogue identifier owned by the given object.
     * <p>
     * The bound identifier must have a registered provider. The same owner may rebind an NPC to
     * another of its registered dialogue identifiers. An NPC bound by another owner cannot be
     * rebound.
     *
     * @param owner object that owns the registration and binding, compared by identity
     * @param npcId unique identifier of the citizen NPC to bind
     * @param id namespaced lower-case dialogue identifier registered by the same owner
     * @throws NullPointerException if owner, npcId, or id is null
     * @throws IllegalArgumentException if the identifier is not namespaced lower-case
     * @throws IllegalStateException if the identifier is not registered with a provider by the
     *                               owner or the NPC is bound by another owner
     */
    public void bind(Object owner, UUID npcId, String id) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(npcId, "npcId");
        String validId = requireValidId(id);
        synchronized (lock) {
            Entry entry = entries.get(validId);
            if (entry == null || entry.owner != owner || entry.provider == null) {
                throw new IllegalStateException(
                        "Dialogue identifier is not registered with a provider by this owner: "
                                + validId);
            }
            Binding binding = bindings.get(npcId);
            if (binding != null) {
                if (binding.owner != owner) {
                    throw new IllegalStateException(
                            "Citizen NPC is already bound by another owner: " + npcId);
                }
                binding.id = validId;
                return;
            }
            bindings.put(npcId, new Binding(owner, validId));
        }
    }

    /**
     * Finds the dialogue identifier bound directly to a citizen NPC.
     *
     * @param npcId unique identifier of the citizen NPC, may be null
     * @return bound dialogue identifier, or an empty optional when unbound or npcId is null
     */
    public Optional<String> bound(UUID npcId) {
        if (npcId == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            Binding binding = bindings.get(npcId);
            return binding == null ? Optional.empty() : Optional.of(binding.id);
        }
    }

    private static void requireOwned(Entry entry, Object owner, String id) {
        if (entry.owner != owner) {
            throw new IllegalStateException("Dialogue identifier is owned by another owner: " + id);
        }
    }

    private static boolean isValidId(String id) {
        return id != null && ID_PATTERN.matcher(id).matches();
    }

    private static String requireValidId(String id) {
        Objects.requireNonNull(id, "id");
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "Dialogue identifier must be namespaced and lower-case: " + id);
        }
        return id;
    }

    private static final class Entry {
        private final Object owner;
        private DialogueProvider provider;
        private Predicate<DialogueContext> condition;
        private DialogueAction action;

        private Entry(Object owner) {
            this.owner = owner;
        }
    }

    private static final class Binding {
        private final Object owner;
        private String id;

        private Binding(Object owner, String id) {
            this.owner = owner;
            this.id = id;
        }
    }
}
