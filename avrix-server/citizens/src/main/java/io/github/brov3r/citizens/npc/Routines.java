package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schedules daily NPC routines parsed from the {@code autonomy} configuration section.
 * <p>
 * A schedule is bound to a citizen UUID or, case-insensitively, to a display name. Each schedule
 * contains timed intervals with steps that move the citizen, pause it or invoke external actions
 * registered with {@link RoutineRegistry}. Every {@link #decide(Citizen, int, long)} call performs
 * at most one effective step, movement targets are never repeated until {@link #finished} reports
 * their outcome, steps examined per call are bounded by the decision budget, and simultaneous
 * movement paths are bounded by the path budget. Failed movement, failed conditions and failed
 * actions stop the routine for a pause with exponential backoff. Deactivating a citizen resets its
 * routine and pauses it so missed steps are never replayed.
 */
final class Routines {

    private static final Logger LOGGER = LoggerFactory.getLogger(Routines.class);

    private static final int DEFAULT_RADIUS = 36;
    private static final int MIN_RADIUS = 1;
    private static final int MAX_RADIUS = 40;
    private static final int DEFAULT_DECISIONS = 8;
    private static final int MIN_DECISIONS = 1;
    private static final int MAX_DECISIONS = 64;
    private static final int DEFAULT_MAX_PATHS = 4;
    private static final int MIN_MAX_PATHS = 1;
    private static final int MAX_MAX_PATHS = 32;
    private static final long DEFAULT_INTERVAL_MILLIS = 500L;
    private static final long MIN_INTERVAL_MILLIS = 100L;
    private static final long MAX_INTERVAL_MILLIS = 60_000L;
    private static final int DEFAULT_PAUSE_SECONDS = 60;
    private static final int MIN_PAUSE_SECONDS = 1;
    private static final int MAX_PAUSE_SECONDS = 3600;
    private static final int MAX_BACKOFF_SECONDS = 3600;
    private static final int MAX_BACKOFF_SHIFT = 3;
    private static final int MAX_FAILURES = 30;
    private static final int MAX_WAIT_SECONDS = 3600;
    private static final int MIN_PRIORITY = -100;
    private static final int MAX_PRIORITY = 100;
    private static final long MILLIS_PER_SECOND = 1000L;
    private static final int MINUTES_PER_DAY = 24 * 60;
    private static final Pattern TIME_PATTERN =
            Pattern.compile("^([01]\\d|2[0-3]):([0-5]\\d)$");

    private final RoutineRegistry registry;
    private final boolean enabled;
    private final int radius;
    private final int decisions;
    private final int maxPaths;
    private final long intervalMillis;
    private final int pauseSeconds;
    private final Map<UUID, Schedule> schedulesById;
    private final Map<String, Schedule> schedulesByName;
    private final Map<UUID, State> states = new HashMap<>();
    private final Set<UUID> moving = new HashSet<>();

    /**
     * Parses the autonomy settings and routine schedules from the given configuration root.
     * <p>
     * Numeric settings outside their supported ranges are clamped to the nearest bound; malformed
     * values fall back to their defaults. Schedules are validated strictly and an invalid schedule
     * is rejected with an exception.
     *
     * @param root configuration root containing an {@code autonomy} section or the autonomy
     *             section itself
     * @param registry external registry used to test routine conditions and execute routine actions
     * @throws NullPointerException if root or registry is null
     * @throws IllegalArgumentException if an autonomy schedule is structurally invalid
     */
    Routines(ConfigurationNode root, RoutineRegistry registry) {
        this(Objects.requireNonNull(root, "root"),
                Objects.requireNonNull(registry, "registry"), loadSettings(root));
    }

    /**
     * Creates routines from pre-parsed settings and the schedules under the given root.
     * <p>
     * Settings are reused without reading them from the configuration again; schedules are still
     * parsed and validated strictly.
     *
     * @param root configuration root containing the routine schedules
     * @param registry external registry used to test routine conditions and execute routine actions
     * @param settings previously loaded autonomy settings
     * @throws NullPointerException if root, registry or settings is null
     * @throws IllegalArgumentException if an autonomy schedule is structurally invalid
     */
    Routines(ConfigurationNode root, RoutineRegistry registry, Settings settings) {
        Objects.requireNonNull(root, "root");
        this.registry = Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(settings, "settings");
        this.enabled = settings.enabled();
        this.radius = settings.radius();
        this.decisions = settings.decisions();
        this.maxPaths = settings.maxPaths();
        this.intervalMillis = settings.intervalMillis();
        this.pauseSeconds = settings.pauseSeconds();
        Map<UUID, Schedule> byId = new HashMap<>();
        Map<String, Schedule> byName = new HashMap<>();
        parseSchedules(resolveAutonomy(root), byId, byName);
        this.schedulesById = byId;
        this.schedulesByName = byName;
    }

    /**
     * Creates enabled routines without personal schedules for fallback personality schedules.
     * <p>
     * The supplied settings still govern activation radius, decision budget, path budget,
     * interval and pause duration, while the enabled flag is always treated as true and no
     * citizen UUID or name schedule is installed.
     *
     * @param registry external registry used to test routine conditions and execute routine actions
     * @param settings previously loaded autonomy settings whose limits are shared
     * @throws NullPointerException if registry or settings is null
     */
    Routines(RoutineRegistry registry, Settings settings) {
        this.registry = Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(settings, "settings");
        this.enabled = true;
        this.radius = settings.radius();
        this.decisions = settings.decisions();
        this.maxPaths = settings.maxPaths();
        this.intervalMillis = settings.intervalMillis();
        this.pauseSeconds = settings.pauseSeconds();
        this.schedulesById = new HashMap<>();
        this.schedulesByName = new HashMap<>();
    }

    /**
     * Loads autonomy settings from the given configuration root without reading schedules.
     *
     * @param root configuration root containing an {@code autonomy} section or the section itself
     * @return parsed and normalized autonomy settings
     * @throws NullPointerException if root is null
     * @throws IllegalArgumentException if the autonomy section is not a mapping
     */
    static Settings loadSettings(ConfigurationNode root) {
        ConfigurationNode autonomy = resolveAutonomy(root);
        boolean loadedEnabled = readBoolean(autonomy.node("enabled"), false);
        int loadedRadius = readClampedInt(autonomy.node("radius"),
                DEFAULT_RADIUS, MIN_RADIUS, MAX_RADIUS);
        int loadedDecisions = readClampedInt(autonomy.node("decisions"),
                DEFAULT_DECISIONS, MIN_DECISIONS, MAX_DECISIONS);
        int loadedMaxPaths = readClampedInt(autonomy.node("maxPaths"),
                DEFAULT_MAX_PATHS, MIN_MAX_PATHS, MAX_MAX_PATHS);
        long loadedIntervalMillis = readClampedLong(autonomy.node("intervalMillis"),
                DEFAULT_INTERVAL_MILLIS, MIN_INTERVAL_MILLIS, MAX_INTERVAL_MILLIS);
        int loadedPauseSeconds = readClampedInt(autonomy.node("pauseSeconds"),
                DEFAULT_PAUSE_SECONDS, MIN_PAUSE_SECONDS, MAX_PAUSE_SECONDS);
        return new Settings(loadedEnabled, loadedRadius, loadedDecisions, loadedMaxPaths,
                loadedIntervalMillis, loadedPauseSeconds);
    }

    /**
     * Reads only whether autonomy is enabled in the given configuration root.
     *
     * @param root configuration root containing an {@code autonomy} section or the section itself
     * @return true if autonomy is explicitly enabled, false otherwise
     * @throws NullPointerException if root is null
     * @throws IllegalArgumentException if the autonomy section is not a mapping
     */
    static boolean configured(ConfigurationNode root) {
        return readBoolean(resolveAutonomy(root).node("enabled"), false);
    }

    private static ConfigurationNode resolveAutonomy(ConfigurationNode root) {
        Objects.requireNonNull(root, "root");
        boolean nested = root.hasChild("autonomy");
        ConfigurationNode autonomy = nested ? root.node("autonomy") : root;
        if (nested && !autonomy.isMap() && !autonomy.virtual() && !autonomy.isNull()) {
            throw new IllegalArgumentException("autonomy must be a mapping");
        }
        return autonomy;
    }

    /**
     * Returns whether the autonomy scheduler is enabled.
     *
     * @return true if routines should be scheduled, false otherwise
     */
    boolean enabled() {
        return enabled;
    }

    /**
     * Returns the activation radius around real players in tiles.
     *
     * @return activation radius between 1 and 40
     */
    int radius() {
        return radius;
    }

    /**
     * Returns the maximum number of routine step inspections performed per decision call.
     *
     * @return per-call decision budget between 1 and 64
     */
    int decisions() {
        return decisions;
    }

    /**
     * Returns the maximum number of simultaneous movement paths across citizens.
     *
     * @return simultaneous path budget between 1 and 32
     */
    int maxPaths() {
        return maxPaths;
    }

    /**
     * Returns the recommended delay between scheduler decisions.
     *
     * @return interval in milliseconds between 100 and 60000
     */
    long intervalMillis() {
        return intervalMillis;
    }

    /**
     * Returns the base pause in seconds applied after a stop or failed step.
     *
     * @return base pause in seconds between 1 and 3600
     */
    int pauseSeconds() {
        return pauseSeconds;
    }

    /**
     * Returns whether the given citizen currently has a reserved movement path.
     *
     * @param id identifier of the citizen
     * @return true if the citizen is currently moving, false otherwise
     * @throws NullPointerException if id is null
     */
    boolean moving(UUID id) {
        Objects.requireNonNull(id, "id");
        return moving.contains(id);
    }

    /**
     * Advances the routine of the given citizen as if a movement path is available.
     *
     * @param npc citizen whose routine should be advanced
     * @param minuteOfDay local time of day in minutes, normalized to a 24-hour clock
     * @param nowMillis current wall-clock time in milliseconds
     * @return the next movement destination, or null when no movement should start right now
     * @throws NullPointerException if npc is null and autonomy is enabled
     */
    Target decide(Citizen npc, int minuteOfDay, long nowMillis) {
        return decide(npc, minuteOfDay, nowMillis, true);
    }

    /**
     * Advances the routine of the given citizen by at most one effective step.
     * <p>
     * The method returns null immediately when autonomy is disabled, the citizen has no schedule,
     * no interval is active at the given minute, the citizen is paused or the routine is already
     * moving. At most {@link #decisions()} steps are inspected per call and at most one pass over
     * the interval steps is performed, so a looping interval with only skipped steps stops after
     * that pass. Conditions that evaluate to false and movement targets on another floor are
     * skipped without producing a target, and a move step is not started while
     * {@link #maxPaths()} movement paths are already active or {@code pathAvailable} is false; a
     * blocked move remains pending without backoff. A move step returns its target once and marks
     * the routine as moving; further calls return null until
     * {@link #finished(UUID, boolean, long)} reports the movement outcome. Wait and action steps
     * return null. If a condition or action fails, the routine stops and is paused with backoff.
     *
     * @param npc citizen whose routine should be advanced
     * @param minuteOfDay local time of day in minutes, normalized to a 24-hour clock
     * @param nowMillis current wall-clock time in milliseconds
     * @param pathAvailable whether a movement path slot is currently available
     * @return the next movement destination, or null when no movement should start right now
     * @throws NullPointerException if npc is null and autonomy is enabled
     */
    Target decide(Citizen npc, int minuteOfDay, long nowMillis, boolean pathAvailable) {
        return decide(npc, minuteOfDay, nowMillis, pathAvailable, null);
    }

    /**
     * Advances the routine of the given citizen using a fallback schedule when no personal
     * schedule is configured for the citizen.
     * <p>
     * A UUID or name schedule bound in the autonomy configuration always takes precedence over
     * the fallback, including when none of its intervals is active at the given minute. The
     * fallback is used only when no personal schedule exists and is otherwise handled with the
     * same rules as {@link #decide(Citizen, int, long, boolean)}.
     *
     * @param npc citizen whose routine should be advanced
     * @param minuteOfDay local time of day in minutes, normalized to a 24-hour clock
     * @param nowMillis current wall-clock time in milliseconds
     * @param pathAvailable whether a movement path slot is currently available
     * @param fallback fallback schedule to use when the citizen has no personal schedule, may be
     *                 null
     * @return the next movement destination, or null when no movement should start right now
     * @throws NullPointerException if npc is null and autonomy is enabled
     */
    Target decide(Citizen npc, int minuteOfDay, long nowMillis, boolean pathAvailable,
                  Schedule fallback) {
        if (!enabled) {
            return null;
        }
        Objects.requireNonNull(npc, "npc");
        Schedule schedule = findSchedule(npc);
        if (schedule == null) {
            schedule = fallback;
        }
        if (schedule == null) {
            return null;
        }
        int minute = Math.floorMod(minuteOfDay, MINUTES_PER_DAY);
        Interval interval = selectInterval(schedule, minute);
        if (interval == null) {
            states.remove(npc.id());
            moving.remove(npc.id());
            return null;
        }
        State state = states.get(npc.id());
        if (state == null) {
            state = new State();
            states.put(npc.id(), state);
        }
        if (state.interval != interval) {
            if (state.interval != null) {
                state.stepIndex = 0;
                state.failures = 0;
                state.pausedUntil = 0L;
            }
            state.interval = interval;
            moving.remove(npc.id());
        }
        if (moving.contains(npc.id()) || nowMillis < state.pausedUntil) {
            return null;
        }
        List<Step> steps = interval.steps();
        int budget = Math.min(decisions, steps.size());
        int inspected = 0;
        while (true) {
            if (state.stepIndex >= steps.size()) {
                if (!interval.loop()) {
                    return null;
                }
                state.stepIndex = 0;
            }
            if (inspected >= budget) {
                return null;
            }
            Step step = steps.get(state.stepIndex);
            inspected++;
            if (step.condition() != null) {
                Boolean holds = conditionHolds(step.condition(), npc, state, nowMillis);
                if (states.get(npc.id()) != state) {
                    return null;
                }
                if (holds == null) {
                    return null;
                }
                if (!holds) {
                    state.stepIndex++;
                    continue;
                }
            }
            switch (step.kind()) {
                case WAIT -> {
                    state.stepIndex++;
                    long waitMillis = step.seconds() * MILLIS_PER_SECOND;
                    if (waitMillis > 0) {
                        state.pausedUntil = Math.max(state.pausedUntil, nowMillis + waitMillis);
                    }
                    return null;
                }
                case ACTION -> {
                    boolean executed = executeAction(step.action(), npc, state, nowMillis);
                    if (states.get(npc.id()) != state || !executed) {
                        return null;
                    }
                    state.stepIndex++;
                    return null;
                }
                case MOVE, APPROACH -> {
                    if (!moveAllowed(npc, step)) {
                        state.stepIndex++;
                        continue;
                    }
                    if (!pathAvailable || moving.size() >= maxPaths) {
                        return null;
                    }
                    moving.add(npc.id());
                    return new Target(step.x(), step.y(), step.kind() == Kind.APPROACH);
                }
                default -> throw new IllegalStateException(
                        "Unknown routine step kind: " + step.kind());
            }
        }
    }

    /**
     * Reports the outcome of the current movement of the given citizen.
     * <p>
     * An arrived movement advances the routine to the next step and clears previous failures.
     * A failed movement is not treated as arrival: the same step remains pending and the routine
     * is paused with exponential backoff based on {@link #pauseSeconds()}. Calls for citizens
     * that are not currently moving are ignored.
     *
     * @param id identifier of the citizen whose movement finished
     * @param arrived true if the citizen reached the target, false otherwise
     * @param nowMillis current wall-clock time in milliseconds
     * @throws NullPointerException if id is null
     */
    void finished(UUID id, boolean arrived, long nowMillis) {
        Objects.requireNonNull(id, "id");
        if (!moving.remove(id)) {
            return;
        }
        State state = states.get(id);
        if (state == null) {
            return;
        }
        if (arrived) {
            state.failures = 0;
            state.stepIndex++;
            return;
        }
        stopWithBackoff(state, nowMillis);
    }

    /**
     * Removes all runtime routine state of the given citizen.
     *
     * @param id identifier of the citizen whose state should be discarded
     * @throws NullPointerException if id is null
     */
    void forget(UUID id) {
        Objects.requireNonNull(id, "id");
        states.remove(id);
        moving.remove(id);
    }

    /**
     * Stops the routine of the given citizen and pauses it for {@link #pauseSeconds()}.
     * <p>
     * The routine cursor is reset to the first step and any pending movement is cancelled, so a
     * citizen that returns after being offline starts the active schedule from the beginning
     * without replaying elapsed steps.
     *
     * @param id identifier of the citizen being deactivated
     * @param nowMillis current wall-clock time in milliseconds
     * @throws NullPointerException if id is null
     */
    void deactivate(UUID id, long nowMillis) {
        Objects.requireNonNull(id, "id");
        states.put(id, freshPausedState(nowMillis));
        moving.remove(id);
    }

    /**
     * Resets routines of citizens that are no longer active to a fresh paused state.
     * <p>
     * Moving citizens are skipped because climbs are handled elsewhere. Already deactivated
     * states are not paused again and are removed once their pause has elapsed. Remaining
     * inactive states are replaced with a fresh paused state whose pause expires once.
     *
     * @param active predicate returning true for citizens that are currently active
     * @param nowMillis current wall-clock time in milliseconds
     * @throws NullPointerException if active is null
     */
    void deactivateInactive(Predicate<UUID> active, long nowMillis) {
        Objects.requireNonNull(active, "active");
        Iterator<Map.Entry<UUID, State>> iterator = states.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, State> entry = iterator.next();
            UUID id = entry.getKey();
            if (moving.contains(id)) {
                continue;
            }
            State state = entry.getValue();
            if (state.interval == null) {
                if (nowMillis >= state.pausedUntil) {
                    iterator.remove();
                }
                continue;
            }
            if (active.test(id)) {
                continue;
            }
            entry.setValue(freshPausedState(nowMillis));
        }
    }

    private State freshPausedState(long nowMillis) {
        State state = new State();
        state.pausedUntil = nowMillis + pauseSeconds * MILLIS_PER_SECOND;
        return state;
    }

    /**
     * Checks whether the citizen has a UUID or name schedule bound in the autonomy configuration.
     *
     * @param npc citizen to check, may be null
     * @return true when a personal schedule is configured for the citizen, false otherwise
     */
    boolean hasSchedule(Citizen npc) {
        if (npc == null) {
            return false;
        }
        return findSchedule(npc) != null;
    }

    private Schedule findSchedule(Citizen npc) {
        Schedule byId = schedulesById.get(npc.id());
        if (byId != null) {
            return byId;
        }
        return schedulesByName.get(npc.name().toLowerCase(Locale.ROOT));
    }

    private static Interval selectInterval(Schedule schedule, int minute) {
        Interval best = null;
        int bestPriority = Integer.MIN_VALUE;
        for (Interval interval : schedule.intervals()) {
            if (!interval.active(minute)) {
                continue;
            }
            if (best == null || interval.priority() > bestPriority) {
                best = interval;
                bestPriority = interval.priority();
            }
        }
        return best;
    }

    private Boolean conditionHolds(String conditionId, Citizen npc, State state, long nowMillis) {
        try {
            return registry.test(conditionId, npc);
        } catch (RuntimeException e) {
            LOGGER.error("Routine condition failed for citizen {}: {}", npc.id(), conditionId, e);
            stopWithBackoff(state, nowMillis);
            return null;
        }
    }

    private boolean executeAction(String actionId, Citizen npc, State state, long nowMillis) {
        boolean executed;
        try {
            executed = registry.execute(actionId, npc);
        } catch (RuntimeException e) {
            LOGGER.error("Routine action failed for citizen {}: {}", npc.id(), actionId, e);
            stopWithBackoff(state, nowMillis);
            return false;
        }
        if (!executed) {
            LOGGER.warn("Routine action declined for citizen {}: {}", npc.id(), actionId);
            stopWithBackoff(state, nowMillis);
            return false;
        }
        state.failures = 0;
        return true;
    }

    private boolean moveAllowed(Citizen npc, Step step) {
        if (step.z() != npc.z()) {
            LOGGER.debug("Skipping routine move to z={} for citizen at z={}",
                    step.z(), npc.z());
            return false;
        }
        return true;
    }

    private void stopWithBackoff(State state, long nowMillis) {
        if (state.failures < MAX_FAILURES) {
            state.failures++;
        }
        int shift = Math.min(state.failures - 1, MAX_BACKOFF_SHIFT);
        long seconds = Math.min(MAX_BACKOFF_SECONDS, (long) pauseSeconds << shift);
        state.pausedUntil = Math.max(state.pausedUntil, nowMillis + seconds * MILLIS_PER_SECOND);
    }

    private static void parseSchedules(ConfigurationNode autonomyNode,
                                       Map<UUID, Schedule> byId, Map<String, Schedule> byName) {
        ConfigurationNode schedulesNode = autonomyNode.node("schedules");
        if (schedulesNode == null || schedulesNode.virtual() || schedulesNode.isNull()) {
            return;
        }
        Map<String, ConfigurationNode> entries = mapping(schedulesNode, "autonomy.schedules");
        for (Map.Entry<String, ConfigurationNode> entry : entries.entrySet()) {
            String key = entry.getKey();
            if (key.isBlank()) {
                throw new IllegalArgumentException("Routine schedule key must not be blank");
            }
            Schedule schedule = parseSchedule(entry.getValue(), "autonomy.schedules." + key);
            UUID uuid = parseUuid(key);
            if (uuid != null) {
                if (byId.putIfAbsent(uuid, schedule) != null) {
                    throw new IllegalArgumentException(
                            "Duplicate routine schedule for UUID: " + uuid);
                }
                continue;
            }
            if (!Citizen.validName(key)) {
                throw new IllegalArgumentException(
                        "Routine schedule key must be a citizen name or UUID: " + key);
            }
            String normalized = key.toLowerCase(Locale.ROOT);
            if (byName.putIfAbsent(normalized, schedule) != null) {
                throw new IllegalArgumentException(
                        "Duplicate routine schedule for citizen name: " + key);
            }
        }
    }

    static Schedule parseSchedule(ConfigurationNode node, String path) {
        if (node == null || !node.isList()) {
            throw new IllegalArgumentException(path + " must be a list of intervals");
        }
        List<? extends ConfigurationNode> entries = node.childrenList();
        if (entries.isEmpty()) {
            throw new IllegalArgumentException(path + " must contain at least one interval");
        }
        List<Interval> intervals = new ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            intervals.add(parseInterval(entries.get(index), path + "[" + index + "]"));
        }
        return new Schedule(List.copyOf(intervals));
    }

    private static Interval parseInterval(ConfigurationNode node, String path) {
        Map<String, ConfigurationNode> fields = mapping(node, path);
        rejectUnknown(fields, Set.of("from", "until", "priority", "loop", "steps"), path);
        Integer from = parseTime(fields.get("from"), path + ".from");
        Integer until = parseTime(fields.get("until"), path + ".until");
        int priority = 0;
        if (fields.containsKey("priority")) {
            priority = requireBoundedInt(fields.get("priority"), path + ".priority",
                    MIN_PRIORITY, MAX_PRIORITY);
        }
        boolean loop = true;
        if (fields.containsKey("loop")) {
            loop = requireBoolean(fields.get("loop"), path + ".loop");
        }
        List<Step> steps = parseSteps(fields.get("steps"), path + ".steps");
        return new Interval(from, until, priority, loop, steps);
    }

    private static Integer parseTime(ConfigurationNode node, String path) {
        if (node == null) {
            return null;
        }
        String value = requireString(node, path);
        Matcher matcher = TIME_PATTERN.matcher(value);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(path + " must use HH:MM format: " + value);
        }
        int hours = Integer.parseInt(matcher.group(1));
        int minutes = Integer.parseInt(matcher.group(2));
        return hours * 60 + minutes;
    }

    private static List<Step> parseSteps(ConfigurationNode node, String path) {
        if (node == null || !node.isList()) {
            throw new IllegalArgumentException(path + " must be a list of steps");
        }
        List<? extends ConfigurationNode> entries = node.childrenList();
        if (entries.isEmpty()) {
            throw new IllegalArgumentException(path + " must contain at least one step");
        }
        List<Step> steps = new ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            steps.add(parseStep(entries.get(index), path + "[" + index + "]"));
        }
        return List.copyOf(steps);
    }

    private static Step parseStep(ConfigurationNode node, String path) {
        Map<String, ConfigurationNode> fields = mapping(node, path);
        rejectUnknown(fields, Set.of("move", "approach", "wait", "action", "condition"), path);
        boolean hasMove = fields.containsKey("move");
        boolean hasApproach = fields.containsKey("approach");
        boolean hasWait = fields.containsKey("wait");
        boolean hasAction = fields.containsKey("action");
        int kinds = (hasMove ? 1 : 0) + (hasApproach ? 1 : 0) + (hasWait ? 1 : 0)
                + (hasAction ? 1 : 0);
        if (kinds != 1) {
            throw new IllegalArgumentException(
                    path + " must define exactly one of move, approach, wait or action");
        }
        String condition = null;
        if (fields.containsKey("condition")) {
            condition = requireString(fields.get("condition"), path + ".condition");
        }
        if (hasMove) {
            int[] coordinates = parseMove(fields.get("move"), path + ".move");
            return new Step(Kind.MOVE, coordinates[0], coordinates[1], coordinates[2], 0, null,
                    condition);
        }
        if (hasApproach) {
            int[] coordinates = parseMove(fields.get("approach"), path + ".approach");
            return new Step(Kind.APPROACH, coordinates[0], coordinates[1], coordinates[2], 0,
                    null, condition);
        }
        if (hasWait) {
            int seconds = requireBoundedInt(fields.get("wait"), path + ".wait",
                    0, MAX_WAIT_SECONDS);
            return new Step(Kind.WAIT, 0, 0, 0, seconds, null, condition);
        }
        String action = requireString(fields.get("action"), path + ".action");
        return new Step(Kind.ACTION, 0, 0, 0, 0, action, condition);
    }

    private static int[] parseMove(ConfigurationNode node, String path) {
        if (node == null || !node.isList()) {
            throw new IllegalArgumentException(path + " must be a list [x, y, z]");
        }
        List<? extends ConfigurationNode> coordinates = node.childrenList();
        if (coordinates.size() != 3) {
            throw new IllegalArgumentException(path + " must contain exactly three coordinates");
        }
        int x = requireInt(coordinates.get(0), path + "[0]");
        int y = requireInt(coordinates.get(1), path + "[1]");
        int z = requireInt(coordinates.get(2), path + "[2]");
        return new int[]{x, y, z};
    }

    static boolean readBoolean(ConfigurationNode node, boolean fallback) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            return fallback;
        }
        Object raw = node.raw();
        return raw instanceof Boolean value ? value : fallback;
    }

    static int readClampedInt(ConfigurationNode node, int fallback,
                              int minimum, int maximum) {
        Long value = integralValue(node);
        if (value == null) {
            return fallback;
        }
        long clamped = Math.max(minimum, Math.min(maximum, value));
        return (int) clamped;
    }

    static long readClampedLong(ConfigurationNode node, long fallback,
                                long minimum, long maximum) {
        Long value = integralValue(node);
        if (value == null) {
            return fallback;
        }
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static Long integralValue(ConfigurationNode node) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            return null;
        }
        Object raw = node.raw();
        if (!(raw instanceof Number number)) {
            return null;
        }
        double numeric = number.doubleValue();
        if (!Double.isFinite(numeric) || numeric != Math.floor(numeric)) {
            return null;
        }
        return number.longValue();
    }

    static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Map<String, ConfigurationNode> mapping(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || !node.isMap()) {
            throw new IllegalArgumentException(path + " must be a mapping");
        }
        Map<String, ConfigurationNode> result = new LinkedHashMap<>();
        for (Map.Entry<Object, ? extends ConfigurationNode> entry
                : node.childrenMap().entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException(path + " keys must be strings");
            }
            result.put(key, entry.getValue());
        }
        return result;
    }

    static void rejectUnknown(Map<String, ConfigurationNode> fields, Set<String> allowed,
                              String path) {
        for (String key : fields.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown field '" + key + "' at " + path);
            }
        }
    }

    static String requireString(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a non-blank string");
        }
        Object raw = node.raw();
        if (!(raw instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException(path + " must be a non-blank string");
        }
        return value;
    }

    static boolean requireBoolean(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        Object raw = node.raw();
        if (!(raw instanceof Boolean value)) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        return value;
    }

    static int requireBoundedInt(ConfigurationNode node, String path,
                                 int minimum, int maximum) {
        int value = requireInt(node, path);
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    path + " must be between " + minimum + " and " + maximum + ": " + value);
        }
        return value;
    }

    static int requireInt(ConfigurationNode node, String path) {
        Long value = integralValue(node);
        if (value == null || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(path + " must be an integer");
        }
        return (int) (long) value;
    }

    /**
     * Immutable autonomy settings shared with callers that schedule routine decisions.
     *
     * @param enabled whether routine decisions are enabled
     * @param radius activation radius around real players in tiles
     * @param decisions maximum step inspections performed per decision call
     * @param maxPaths maximum simultaneous movement paths across citizens
     * @param intervalMillis recommended delay between scheduler decisions
     * @param pauseSeconds base pause in seconds applied after a stop or failed step
     */
    record Settings(boolean enabled, int radius, int decisions, int maxPaths,
                    long intervalMillis, int pauseSeconds) {
    }

    /**
     * Movement destination on a single floor returned by {@link #decide(Citizen, int, long)}.
     *
     * @param x target world x coordinate
     * @param y target world y coordinate
     * @param approach true when the target came from an {@code approach} step for furniture
     */
    record Target(int x, int y, boolean approach) {

        /**
         * Creates a non-approach movement destination.
         *
         * @param x target world x coordinate
         * @param y target world y coordinate
         */
        Target(int x, int y) {
            this(x, y, false);
        }
    }

    private enum Kind {
        /** Moves the citizen toward a target tile. */
        MOVE,
        /** Moves the citizen toward an approach tile for furniture interaction. */
        APPROACH,
        /** Pauses the routine for a configured duration. */
        WAIT,
        /** Invokes a registered routine action. */
        ACTION
    }

    private record Step(Kind kind, int x, int y, int z, int seconds, String action,
                        String condition) {
    }

    private record Interval(Integer from, Integer until, int priority, boolean loop,
                            List<Step> steps) {

        private boolean active(int minute) {
            if (from == null && until == null) {
                return true;
            }
            if (from != null && until != null) {
                if (from.equals(until)) {
                    return true;
                }
                if (from < until) {
                    return minute >= from && minute < until;
                }
                return minute >= from || minute < until;
            }
            if (from != null) {
                return minute >= from;
            }
            return minute < until;
        }
    }

    record Schedule(List<Interval> intervals) {
    }

    private static final class State {
        private Interval interval;
        private int stepIndex;
        private int failures;
        private long pausedUntil;
    }
}
