package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.network.ServerMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Coordinates routine decisions, temporary population groups, budgets and pauses for the service.
 */
final class Autonomy {

    private static final Logger LOGGER = LoggerFactory.getLogger(Autonomy.class);
    private static final int MAX_ITERATIONS = 128;
    private static final int MINUTES_PER_DAY = 24 * 60;
    private static final int MAX_BACKOFF_SHIFT = 3;
    private static final long MAX_BACKOFF_SECONDS = 3600L;
    private static final long MILLIS_PER_SECOND = 1000L;

    private final Routines routines;
    private final Wanderers wanderers;
    private final Map<UUID, Long> pausedUntil = new HashMap<>();
    private final Map<UUID, Long> backoffUntil = new HashMap<>();
    private final Map<UUID, Integer> failures = new HashMap<>();

    private boolean cycleStarted;
    private long lastCycleMillis;
    private int rotation;

    /**
     * Creates autonomy coordination around the configured routines and wanderers components.
     *
     * @param root     configuration root containing autonomy and population sections
     * @param registry shared routine registry used to resolve routine actions and conditions
     * @throws NullPointerException if root or registry is null
     */
    Autonomy(ConfigurationNode root, RoutineRegistry registry) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(registry, "registry");
        this.routines = new Routines(root, registry);
        this.wanderers = new Wanderers(root);
    }

    boolean routinesEnabled() {
        return routines.enabled();
    }

    boolean populationEnabled() {
        return wanderers.enabled();
    }

    boolean enabled() {
        return routinesEnabled() || populationEnabled();
    }

    int radius() {
        return routines.radius();
    }

    int decisions() {
        return routines.decisions();
    }

    int maxPaths() {
        return routines.maxPaths();
    }

    long intervalMillis() {
        return routines.intervalMillis();
    }

    int pauseSeconds() {
        return routines.pauseSeconds();
    }

    boolean hidden(Citizen citizen) {
        if (citizen == null) {
            return false;
        }
        try {
            return wanderers.hidden(citizen);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to evaluate temporary citizen visibility for {} ({})",
                    citizen.name(), citizen.id(), e);
            return false;
        }
    }

    boolean firstShowAllowed(Citizen citizen) {
        if (citizen == null || !temporary(citizen.id())) {
            return true;
        }
        return hidden(citizen);
    }

    boolean temporary(UUID id) {
        if (id == null) {
            return false;
        }
        try {
            return wanderers.contains(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to check temporary citizenship for {}", id, e);
            return false;
        }
    }

    Routines.Target routineTarget(Citizen citizen, int minuteOfDay, long now) {
        if (citizen == null || !routines.enabled()) {
            return null;
        }
        try {
            return routines.decide(citizen, minuteOfDay, now);
        } catch (RuntimeException e) {
            LOGGER.error("Routine decision failed for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return null;
        }
    }

    Routines.Target populationTarget(Citizen citizen, long now) {
        if (citizen == null || !wanderers.enabled()) {
            return null;
        }
        try {
            return wanderers.target(citizen, now);
        } catch (RuntimeException e) {
            LOGGER.error("Population target failed for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return null;
        }
    }

    List<Citizen> propose(long now, CitizenIndex index) {
        if (!wanderers.enabled()) {
            return List.of();
        }
        try {
            List<Citizen> proposed = wanderers.propose(now, index);
            return proposed == null ? List.of() : List.copyOf(proposed);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to propose a temporary population group", e);
            return List.of();
        }
    }

    void accepted(List<Citizen> group, long now) {
        if (group == null || group.isEmpty()) {
            return;
        }
        wanderers.accepted(List.copyOf(group), now);
        for (Citizen citizen : group) {
            if (citizen == null || citizen.id() == null) {
                continue;
            }
            failures.remove(citizen.id());
            backoffUntil.remove(citizen.id());
        }
    }

    List<UUID> expired(long now, CitizenIndex index) {
        if (!wanderers.enabled()) {
            return List.of();
        }
        try {
            List<UUID> expired = wanderers.expired(now, index);
            return expired == null ? List.of() : List.copyOf(expired);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to collect expired temporary citizens", e);
            return List.of();
        }
    }

    boolean due(long now) {
        if (!enabled()) {
            return false;
        }
        long interval = Math.max(1L, routines.intervalMillis());
        if (!cycleStarted) {
            return true;
        }
        return now - lastCycleMillis >= interval;
    }

    Plan planCycle(List<UUID> activeIds, long now, int activeAutoCount) {
        List<UUID> source = activeIds == null ? List.of() : activeIds;
        int size = source.size();
        int budget = Math.max(0, decisions());
        int pathSlots = Math.max(0, maxPaths() - Math.max(0, activeAutoCount));
        int limit = pathSlots <= 0 || size == 0
                ? 0
                : Math.min(Math.min(budget, size), MAX_ITERATIONS);
        List<UUID> candidates = new ArrayList<>(limit);
        int start = size == 0 ? 0 : Math.floorMod(rotation, size);
        for (int index = 0; index < limit; index++) {
            UUID id = source.get((start + index) % size);
            if (id != null) {
                candidates.add(id);
            }
        }
        int nextRotation = size == 0 ? 0 : (start + limit) % size;
        return new Plan(now, List.copyOf(candidates), nextRotation);
    }

    boolean claim(Plan plan) {
        if (plan == null || !due(plan.now())) {
            return false;
        }
        cycleStarted = true;
        lastCycleMillis = plan.now();
        rotation = plan.nextRotation();
        return true;
    }

    void pause(UUID id, long now) {
        if (id == null) {
            return;
        }
        long seconds = Math.max(0, pauseSeconds());
        long duration = seconds * MILLIS_PER_SECOND;
        if (duration <= 0L) {
            pausedUntil.remove(id);
            return;
        }
        pausedUntil.put(id, now + duration);
    }

    boolean paused(UUID id, long now) {
        if (id == null) {
            return false;
        }
        Long until = pausedUntil.get(id);
        if (until == null) {
            return false;
        }
        if (now >= until) {
            pausedUntil.remove(id);
            return false;
        }
        return true;
    }

    boolean backedOff(UUID id, long now) {
        if (id == null) {
            return false;
        }
        Long until = backoffUntil.get(id);
        if (until == null) {
            return false;
        }
        if (now >= until) {
            backoffUntil.remove(id);
            return false;
        }
        return true;
    }

    void finished(UUID id, boolean arrived, long now) {
        if (id == null) {
            return;
        }
        if (routines.enabled() && !temporary(id)) {
            try {
                routines.finished(id, arrived, now);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to finish routine movement for citizen {}", id, e);
            }
        }
        if (arrived) {
            failures.remove(id);
            backoffUntil.remove(id);
        } else {
            applyBackoff(id, now);
        }
    }

    void deactivate(UUID id, long now) {
        if (id == null) {
            return;
        }
        if (routines.enabled() && !temporary(id)) {
            try {
                routines.deactivate(id, now);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to deactivate routine for citizen {}", id, e);
            }
        }
        pause(id, now);
        failures.remove(id);
        backoffUntil.remove(id);
    }

    void forget(UUID id) {
        if (id == null) {
            return;
        }
        try {
            routines.forget(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to forget routine state for citizen {}", id, e);
        }
        try {
            wanderers.forget(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to forget population state for citizen {}", id, e);
        }
        pausedUntil.remove(id);
        backoffUntil.remove(id);
        failures.remove(id);
    }

    boolean eligible(Citizen citizen) {
        if (citizen == null) {
            return false;
        }
        return loaded(citizen) && nearby(citizen, radius());
    }

    private boolean nearby(Citizen citizen, int radius) {
        try {
            return Wanderers.nearby(citizen, radius);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to evaluate nearby players for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return false;
        }
    }

    private static boolean loaded(Citizen citizen) {
        return loadedAt((int) Math.floor((double) citizen.x()),
                (int) Math.floor((double) citizen.y()), citizen.z());
    }

    static boolean loadedAt(int x, int y, int z) {
        ServerMap map = ServerMap.instance;
        return map != null && map.getGridSquare(x, y, z) != null;
    }

    static int minuteOfDay(float timeOfDay) {
        if (!Float.isFinite(timeOfDay)) {
            return 0;
        }
        int minutes = (int) Math.floor(timeOfDay * 60f);
        minutes %= MINUTES_PER_DAY;
        if (minutes < 0) {
            minutes += MINUTES_PER_DAY;
        }
        return minutes;
    }

    private void applyBackoff(UUID id, long now) {
        int count = failures.merge(id, 1, Integer::sum);
        int shift = Math.min(Math.max(0, count - 1), MAX_BACKOFF_SHIFT);
        long seconds = Math.min(MAX_BACKOFF_SECONDS,
                (long) Math.max(1, pauseSeconds()) << shift);
        long delay = seconds * MILLIS_PER_SECOND;
        backoffUntil.put(id, now + delay);
    }

    record Plan(long now, List<UUID> candidates, int nextRotation) {
    }
}
