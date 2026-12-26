package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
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
import java.util.function.Predicate;
import java.util.function.Supplier;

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
    private static final long RETREAT_INTERVAL_MILLIS = 1000L;
    private static final long DANGER_REPORT_INTERVAL_MILLIS = 1000L;

    private final RoutineRegistry registry;
    private final Routines.Settings settings;
    private final Routines routines;
    private final Wanderers wanderers;
    private final Map<UUID, Long> pausedUntil = new HashMap<>();
    private final Map<UUID, Long> backoffUntil = new HashMap<>();
    private final Map<UUID, Integer> failures = new HashMap<>();
    private final Map<UUID, Long> wanderAttempts = new HashMap<>();
    private final Map<UUID, RouteProgress> groupRoutes = new HashMap<>();
    private final Map<UUID, Long> retreatAttempts = new HashMap<>();
    private final Map<UUID, DangerMark> dangerReports = new HashMap<>();

    private boolean cycleStarted;
    private long lastCycleMillis;
    private int rotation;
    private int fullRotation;
    private Plan currentClaim;
    private Routines temporaryRoutines;

    /**
     * Creates autonomy coordination around the configured routines and wanderers components.
     *
     * @param root     configuration root containing autonomy and population sections
     * @param registry shared routine registry used to resolve routine actions and conditions
     * @throws NullPointerException if root or registry is null
     */
    Autonomy(ConfigurationNode root, RoutineRegistry registry) {
        this(root, registry, Routines.configured(Objects.requireNonNull(root, "root")),
                Wanderers.configured(root));
    }

    private Autonomy(ConfigurationNode root, RoutineRegistry registry, boolean routinesConfigured,
                     boolean wanderersConfigured) {
        this(root, registry, routinesConfigured, wanderersConfigured
                || (routinesConfigured && !root.node("autonomy", "freeRoam").childrenList().isEmpty())
                ? new Wanderers(root) : null);
    }

    Autonomy(ConfigurationNode root, RoutineRegistry registry, boolean routinesConfigured,
             Wanderers wanderers) {
        Objects.requireNonNull(root, "root");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.settings = Routines.loadSettings(root);
        this.routines = routinesConfigured ? new Routines(root, registry, settings) : null;
        this.wanderers = wanderers;
    }

    /**
     * Creates autonomy when at least one component is configured.
     *
     * @param root     configuration root containing autonomy and population sections
     * @param registry shared routine registry used to resolve routine actions and conditions
     * @return configured autonomy coordinator, or null when an argument is null or neither
     *         component is enabled
     */
    static Autonomy create(ConfigurationNode root, RoutineRegistry registry) {
        if (root == null || registry == null) {
            return null;
        }
        boolean routinesConfigured = Routines.configured(root);
        boolean wanderersConfigured = Wanderers.configured(root);
        if (!routinesConfigured && !wanderersConfigured) {
            return null;
        }
        return new Autonomy(root, registry, routinesConfigured, wanderersConfigured);
    }

    boolean routinesEnabled() {
        return routines != null && routines.enabled();
    }

    boolean populationEnabled() {
        return wanderers != null && wanderers.enabled();
    }

    /**
     * Checks whether temporary population citizens may be mortal.
     * <p>
     * Temporary mortality is opt-in and is allowed only when population generation is enabled and
     * {@code population.mortal} is configured as true.
     *
     * @return true when temporary citizens are allowed to be mortal, false otherwise
     */
    boolean temporaryMortalityAllowed() {
        return populationEnabled() && wanderers.mortal();
    }

    boolean enabled() {
        return routinesEnabled() || populationEnabled();
    }

    int radius() {
        return settings.radius();
    }

    int decisions() {
        return settings.decisions();
    }

    int maxPaths() {
        return settings.maxPaths();
    }

    long intervalMillis() {
        return settings.intervalMillis();
    }

    int pauseSeconds() {
        return settings.pauseSeconds();
    }

    boolean hidden(Citizen citizen) {
        if (citizen == null || wanderers == null) {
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

    boolean hiddenGroup(List<Citizen> group) {
        if (group == null || group.isEmpty() || wanderers == null) {
            return false;
        }
        try {
            return wanderers.hiddenGroup(group);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to evaluate temporary citizen group visibility for {} member(s)",
                    group.size(), e);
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
        if (id == null || wanderers == null) {
            return false;
        }
        try {
            return wanderers.contains(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to check temporary citizenship for {}", id, e);
            return false;
        }
    }

    boolean scheduled(Citizen citizen, Personalities.Profile profile) {
        if (citizen == null) {
            return false;
        }
        boolean personal = profile != null && profile.schedule() != null;
        if (temporary(citizen.id())) {
            return personal;
        }
        return routinesEnabled() && (routines.hasSchedule(citizen) || personal);
    }

    Routines.Target routineTarget(Citizen citizen, int minuteOfDay, long now) {
        return routineTarget(citizen, minuteOfDay, now, true);
    }

    Routines.Target routineTarget(Citizen citizen, int minuteOfDay, long now,
                                  boolean pathAvailable) {
        if (citizen == null || routines == null || !routines.enabled()) {
            return null;
        }
        try {
            return routines.decide(citizen, minuteOfDay, now, pathAvailable);
        } catch (RuntimeException e) {
            LOGGER.error("Routine decision failed for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return null;
        }
    }

    Routines.Target routineTarget(Citizen citizen, int minuteOfDay, long now,
                                  boolean pathAvailable, Personalities.Profile profile) {
        if (citizen == null) {
            return null;
        }
        Routines.Schedule schedule = profile == null ? null : profile.schedule();
        if (temporary(citizen.id())) {
            if (schedule == null) {
                return null;
            }
            try {
                return temporaryRoutines().decide(citizen, minuteOfDay, now, pathAvailable, schedule);
            } catch (RuntimeException e) {
                LOGGER.error("Routine decision failed for citizen {} ({})",
                        citizen.name(), citizen.id(), e);
                return null;
            }
        }
        if (routines == null || !routines.enabled()) {
            return null;
        }
        try {
            return routines.decide(citizen, minuteOfDay, now, pathAvailable, schedule);
        } catch (RuntimeException e) {
            LOGGER.error("Routine decision failed for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return null;
        }
    }

    /**
     * Checks whether the configured goal selector is enabled.
     *
     * @return true when survival behavior is enabled, false otherwise
     */
    boolean survivalEnabled() {
        if (wanderers == null) {
            return false;
        }
        try {
            return wanderers.survivalEnabled();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to check temporary survival mode", e);
            return false;
        }
    }

    /**
     * Returns the tracked group members of a temporary citizen.
     *
     * @param id citizen identifier, may be null
     * @return immutable list of group member identifiers, possibly empty
     */
    List<UUID> members(UUID id) {
        if (id == null || wanderers == null) {
            return List.of();
        }
        try {
            List<UUID> members = wanderers.members(id);
            return members == null ? List.of() : List.copyOf(members);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to resolve temporary group members for {}", id, e);
            return List.of();
        }
    }

    /**
     * Requests a survival goal for a wanderer or an opted-in stored citizen.
     * <p>
     * The profile wander interval applies to new trips, not their intermediate waypoints.
     * The callback starts a simulated household activity. A null callback disables simulation.
     *
     * @param citizen citizen requesting a goal, may be null
     * @param now current time in milliseconds
     * @param profile personality profile providing wander interval and behavior settings
     * @param index citizen index used by the wanderers component for occupancy checks
     * @param perform simulation callback returning true when an activity started
     * @return movement target, or null when the citizen is busy or no target is available
     */
    Routines.Target goal(Citizen citizen, long now, Personalities.Profile profile,
                         CitizenIndex index, Predicate<CitizenActivity> perform) {
        return goal(citizen, now, profile, index, perform, true);
    }

    Routines.Target goal(Citizen citizen, long now, Personalities.Profile profile,
                         CitizenIndex index, Predicate<CitizenActivity> perform, boolean pathAvailable) {
        if (index == null || !usesSurvival(citizen)) {
            return null;
        }
        UUID id = citizen.id();
        long interval = profile == null ? 0L : profile.wanderIntervalMillis();
        Predicate<CitizenActivity> callback = perform;
        if (callback == null) {
            callback = activity -> false;
        }
        try {
            Routines.Target target = wanderers.goal(citizen, now, profile, index, callback);
            if (target == null || !pathAvailable || backedOff(id, now)) {
                return null;
            }
            if (interval > 0L && !wanderers.continuing(id)) {
                if (wanderPaused(id, now, interval)) {
                    return null;
                }
                wanderAttempts.put(id, now);
            }
            return target;
        } catch (RuntimeException e) {
            LOGGER.error("Survival goal failed for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return null;
        }
    }

    void sampleSounds(long now) {
        if (survivalEnabled()) {
            wanderers.sampleSounds(now);
        }
    }

    void running(UUID id, long now, boolean retreat) {
        if (survivalEnabled()) {
            wanderers.running(id, now, retreat);
        }
    }

    SurvivalGoals.Facing warning(Citizen citizen, long now) {
        return wanderers == null ? null : wanderers.warning(citizen, now);
    }

    SurvivalGoals.Facing facing(UUID id) {
        return wanderers == null ? null : wanderers.facing(id);
    }

    boolean usesSurvival(Citizen citizen) {
        if (citizen == null || !survivalEnabled()) {
            return false;
        }
        return temporary(citizen.id()) ? populationEnabled()
                : routinesEnabled() && wanderers.freeRoam(citizen);
    }

    /**
     * Reports a danger position for a citizen when survival mode is enabled.
     * <p>
     * Repeated reports with unchanged coordinates are throttled to one per second per citizen.
     *
     * @param id citizen identifier, may be null
     * @param x danger tile x coordinate
     * @param y danger tile y coordinate
     * @param now current time in milliseconds
     */
    void danger(UUID id, int x, int y, long now) {
        if (id == null || wanderers == null || !survivalEnabled()) {
            return;
        }
        DangerMark previous = dangerReports.get(id);
        if (previous != null && previous.x() == x && previous.y() == y
                && now >= previous.at() && now - previous.at() < DANGER_REPORT_INTERVAL_MILLIS) {
            return;
        }
        dangerReports.put(id, new DangerMark(x, y, now));
        try {
            wanderers.danger(id, x, y, now);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to report danger for temporary citizen {}", id, e);
        }
    }

    /**
     * Checks whether a critical retreat attempt was made recently for the citizen.
     *
     * @param id citizen identifier, may be null
     * @param now current time in milliseconds
     * @return true while a recent retreat attempt still throttles a new attempt
     */
    boolean retreatPaused(UUID id, long now) {
        if (id == null) {
            return false;
        }
        Long last = retreatAttempts.get(id);
        if (last == null) {
            return false;
        }
        if (now >= last && now - last < RETREAT_INTERVAL_MILLIS) {
            return true;
        }
        retreatAttempts.remove(id);
        return false;
    }

    /**
     * Records a critical retreat attempt for throttling repeated attempts.
     *
     * @param id citizen identifier, ignored when null
     * @param now current time in milliseconds
     */
    void retreatAttempted(UUID id, long now) {
        if (id != null) {
            retreatAttempts.put(id, now);
        }
    }

    Routines.Target populationTarget(Citizen citizen, long now) {
        return populationTarget(citizen, now, null);
    }

    Routines.Target populationTarget(Citizen citizen, long now, Personalities.Profile profile) {
        if (citizen == null || wanderers == null || !wanderers.enabled()) {
            return null;
        }
        UUID id = citizen.id();
        long interval = profile == null ? 0L : profile.wanderIntervalMillis();
        if (interval > 0L) {
            if (wanderPaused(id, now, interval)) {
                return null;
            }
            wanderAttempts.put(id, now);
        }
        try {
            return wanderers.target(citizen, now);
        } catch (RuntimeException e) {
            LOGGER.error("Population target failed for citizen {} ({})",
                    citizen.name(), citizen.id(), e);
            return null;
        }
    }

    boolean wanderPaused(UUID id, long now, long interval) {
        if (id == null || interval <= 0L) {
            return false;
        }
        Long lastAttempt = wanderAttempts.get(id);
        return lastAttempt != null && now >= lastAttempt && now - lastAttempt < interval;
    }

    List<Citizen> propose(long now, CitizenIndex index) {
        if (wanderers == null || !wanderers.enabled()) {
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
        if (wanderers != null) {
            wanderers.accepted(group, now);
        }
        for (Citizen citizen : group) {
            if (citizen == null || citizen.id() == null) {
                continue;
            }
            failures.remove(citizen.id());
            backoffUntil.remove(citizen.id());
            wanderAttempts.remove(citizen.id());
            retreatAttempts.remove(citizen.id());
            dangerReports.remove(citizen.id());
        }
    }

    List<UUID> expired(long now, CitizenIndex index) {
        if (wanderers == null || !wanderers.enabled()) {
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
        long interval = Math.max(1L, settings.intervalMillis());
        if (!cycleStarted) {
            return true;
        }
        return now - lastCycleMillis >= interval;
    }

    Plan planCycle(List<UUID> activeIds, long now, int activeAutoCount) {
        List<UUID> source = activeIds == null ? List.of() : activeIds;
        return buildPlan(source, now, activeAutoCount, false);
    }

    Plan planCycle(Supplier<List<UUID>> allActive, Predicate<UUID> active, long now,
                   int activeAutoCount) {
        return planCycle(allActive, active, now, activeAutoCount, false);
    }

    Plan planCycle(Supplier<List<UUID>> allActive, Predicate<UUID> active, long now,
                   int activeAutoCount, boolean processWhenFull) {
        List<UUID> source;
        if (routinesEnabled()) {
            List<UUID> supplied = allActive == null ? null : allActive.get();
            source = supplied == null ? List.of() : supplied;
        } else {
            List<UUID> tracked = wanderers == null || active == null
                    ? null
                    : wanderers.activeIds(active);
            source = tracked == null ? List.of() : tracked;
        }
        return buildPlan(source, now, activeAutoCount, processWhenFull);
    }

    boolean claim(Plan plan) {
        if (plan == null || !due(plan.now())) {
            return false;
        }
        cycleStarted = true;
        lastCycleMillis = plan.now();
        if (plan.fullPaths()) {
            fullRotation = plan.nextRotation();
        } else {
            rotation = plan.nextRotation();
        }
        currentClaim = plan;
        return true;
    }

    /**
     * Moves rotation directly after a candidate whose start filled the last path slot.
     *
     * @param plan           plan claimed for the current cycle
     * @param candidateIndex zero-based position of the started candidate in its plan
     */
    void started(Plan plan, int candidateIndex) {
        if (plan == null || plan != currentClaim || candidateIndex < 0) {
            return;
        }
        int size = plan.sourceSize();
        if (size <= 0) {
            return;
        }
        rotation = Math.floorMod(plan.start() + candidateIndex + 1, size);
    }

    void deactivateInactive(Predicate<UUID> active, long nowMillis) {
        if (active == null) {
            return;
        }
        if (routines != null && routines.enabled()) {
            try {
                routines.deactivateInactive(active, nowMillis);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to deactivate inactive routine citizens", e);
            }
        }
        if (temporaryRoutines != null) {
            try {
                temporaryRoutines.deactivateInactive(active, nowMillis);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to deactivate inactive temporary routine citizens", e);
            }
        }
    }

    void pause(UUID id, long now) {
        if (id == null || !relevant(id)) {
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

    void trackGroupRoute(UUID id, Routines.Target target) {
        groupRoutes.put(id, new RouteProgress(target));
    }

    boolean groupRouteStalled(Citizen citizen, long now, boolean climbing) {
        RouteProgress progress = groupRoutes.get(citizen.id());
        return progress != null && progress.stalled(citizen, now, climbing);
    }

    void clearGroupRoute(UUID id) {
        groupRoutes.remove(id);
    }

    boolean groupRouteFailed(UUID id, long now) {
        RouteProgress progress = groupRoutes.remove(id);
        if (progress != null && wanderers != null) {
            wanderers.routeFailed(id, progress.target, now);
            // Survival already throttles planning and excludes the failed destination.
            // The manual stop timeout would also block unrelated alternative routes.
            wanderAttempts.remove(id);
            return true;
        }
        return false;
    }

    void finished(UUID id, boolean arrived, long now) {
        if (id == null) {
            return;
        }
        boolean routineMove = false;
        if (temporary(id)) {
            if (temporaryRoutines != null) {
                try {
                    routineMove = temporaryRoutines.moving(id);
                    temporaryRoutines.finished(id, arrived, now);
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to finish temporary routine movement for citizen {}", id, e);
                }
            }
        } else if (routines != null && routines.enabled()) {
            try {
                routineMove = routines.moving(id);
                routines.finished(id, arrived, now);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to finish routine movement for citizen {}", id, e);
            }
        }
        if (arrived || routineMove) {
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
        boolean temporary = temporary(id);
        if (!routinesEnabled() && !temporary) {
            return;
        }
        if (temporary) {
            if (temporaryRoutines != null) {
                try {
                    temporaryRoutines.deactivate(id, now);
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to deactivate temporary routine for citizen {}", id, e);
                }
            }
        } else if (routines != null) {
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

    void interrupt(UUID id) {
        if (id == null) {
            return;
        }
        forgetRoutineState(id);
        failures.remove(id);
        backoffUntil.remove(id);
        wanderAttempts.remove(id);
    }

    void forget(UUID id) {
        groupRoutes.remove(id);
        if (id == null) {
            return;
        }
        forgetRoutineState(id);
        if (wanderers != null) {
            try {
                wanderers.forget(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to forget population state for citizen {}", id, e);
            }
        }
        pausedUntil.remove(id);
        backoffUntil.remove(id);
        failures.remove(id);
        wanderAttempts.remove(id);
        retreatAttempts.remove(id);
        dangerReports.remove(id);
    }

    boolean eligible(Citizen citizen) {
        if (citizen == null) {
            return false;
        }
        return loaded(citizen) && nearby(citizen, radius());
    }

    private Plan buildPlan(List<UUID> source, long now, int activeAutoCount,
                           boolean processWhenFull) {
        int size = source.size();
        if (!enabled()) {
            return new Plan(now, List.of(), 0, 0, size, false);
        }
        int budget = Math.max(0, decisions());
        int pathSlots = Math.max(0, maxPaths() - Math.max(0, activeAutoCount));
        boolean fullPaths = pathSlots <= 0;
        int requested = Math.min(Math.min(budget, size), MAX_ITERATIONS);
        int limit = !fullPaths || routinesEnabled() || processWhenFull ? requested : 0;
        int base = fullPaths ? fullRotation : rotation;
        int start = size == 0 ? 0 : Math.floorMod(base, size);
        List<UUID> candidates = new ArrayList<>(limit);
        for (int index = 0; index < limit; index++) {
            UUID id = source.get((start + index) % size);
            if (id != null) {
                candidates.add(id);
            }
        }
        int nextRotation = size == 0 ? 0 : (start + limit) % size;
        return new Plan(now, List.copyOf(candidates), nextRotation, start, size, fullPaths);
    }

    private Routines temporaryRoutines() {
        if (temporaryRoutines == null) {
            temporaryRoutines = new Routines(registry, settings);
        }
        return temporaryRoutines;
    }

    private void forgetRoutineState(UUID id) {
        if (routines != null) {
            try {
                routines.forget(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to forget routine state for citizen {}", id, e);
            }
        }
        if (temporaryRoutines != null) {
            try {
                temporaryRoutines.forget(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to forget temporary routine state for citizen {}", id, e);
            }
        }
    }

    private boolean relevant(UUID id) {
        return routinesEnabled() || temporary(id);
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

    record Plan(long now, List<UUID> candidates, int nextRotation, int start, int sourceSize,
                boolean fullPaths) {
    }

    private static final class RouteProgress {
        private final Routines.Target target;
        private long lastSample = -1;
        private long movedAt;
        private long closerAt;
        private float x;
        private float y;
        private double best;

        private RouteProgress(Routines.Target target) {
            this.target = target;
        }

        private boolean stalled(Citizen citizen, long now, boolean climbing) {
            if (lastSample >= 0 && !climbing && now >= lastSample && now - lastSample < 250L) {
                return false;
            }
            // A gap in server updates or a fence crossing is not evidence of a blocked path.
            boolean reset = lastSample < 0 || now < lastSample || now - lastSample > 1_500L || climbing;
            lastSample = now;
            if (reset || Math.hypot(citizen.x() - x, citizen.y() - y) >= 0.25) {
                x = citizen.x();
                y = citizen.y();
                movedAt = now;
            }
            double distance = Math.hypot(citizen.x() - target.x() - 0.5, citizen.y() - target.y() - 0.5);
            if (reset || distance <= best - 0.25) {
                best = distance;
                closerAt = now;
            }
            return now - movedAt >= 4_000L || now - closerAt >= 15_000L;
        }
    }

    private record DangerMark(int x, int y, long at) {
    }
}
