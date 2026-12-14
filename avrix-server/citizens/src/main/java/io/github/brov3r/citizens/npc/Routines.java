package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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
        Objects.requireNonNull(root, "root");
        this.registry = Objects.requireNonNull(registry, "registry");
        boolean nested = root.hasChild("autonomy");
        ConfigurationNode autonomyNode = nested ? root.node("autonomy") : root;
        if (nested && !autonomyNode.isMap() && !autonomyNode.virtual() && !autonomyNode.isNull()) {
            throw new IllegalArgumentException("autonomy must be a mapping");
        }
        this.enabled = readBoolean(autonomyNode.node("enabled"), false);
        this.radius = readClampedInt(autonomyNode.node("radius"),
                DEFAULT_RADIUS, MIN_RADIUS, MAX_RADIUS);
        this.decisions = readClampedInt(autonomyNode.node("decisions"),
                DEFAULT_DECISIONS, MIN_DECISIONS, MAX_DECISIONS);
        this.maxPaths = readClampedInt(autonomyNode.node("maxPaths"),
                DEFAULT_MAX_PATHS, MIN_MAX_PATHS, MAX_MAX_PATHS);
        this.intervalMillis = readClampedLong(autonomyNode.node("intervalMillis"),
                DEFAULT_INTERVAL_MILLIS, MIN_INTERVAL_MILLIS, MAX_INTERVAL_MILLIS);
        this.pauseSeconds = readClampedInt(autonomyNode.node("pauseSeconds"),
                DEFAULT_PAUSE_SECONDS, MIN_PAUSE_SECONDS, MAX_PAUSE_SECONDS);
        Map<UUID, Schedule> byId = new HashMap<>();
        Map<String, Schedule> byName = new HashMap<>();
        parseSchedules(autonomyNode, byId, byName);
        this.schedulesById = byId;
        this.schedulesByName = byName;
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
     * Advances the routine of the given citizen by at most one effective step.
     * <p>
     * The method returns null immediately when autonomy is disabled, the citizen has no schedule,
     * no interval is active at the given minute, the citizen is paused or the routine is already
     * moving. At most {@link #decisions()} steps are inspected per call, conditions that evaluate
     * to false and movement targets on another floor are skipped without producing a target, and
     * a move step is not started while {@link #maxPaths()} movement paths are already active. A
     * move step returns its target once and marks the routine as moving; further calls return null
     * until {@link #finished(UUID, boolean, long)} reports the movement outcome. Wait and action
     * steps return null. If a condition or action fails, the routine stops and is paused with
     * backoff.
     *
     * @param npc citizen whose routine should be advanced
     * @param minuteOfDay local time of day in minutes, normalized to a 24-hour clock
     * @param nowMillis current wall-clock time in milliseconds
     * @return the next movement destination, or null when no movement should start right now
     * @throws NullPointerException if npc is null and autonomy is enabled
     */
    Target decide(Citizen npc, int minuteOfDay, long nowMillis) {
        if (!enabled) {
            return null;
        }
        Objects.requireNonNull(npc, "npc");
        Schedule schedule = findSchedule(npc);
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
        int inspected = 0;
        while (true) {
            if (state.stepIndex >= steps.size()) {
                if (!interval.loop()) {
                    return null;
                }
                state.stepIndex = 0;
            }
            Step step = steps.get(state.stepIndex);
            if (inspected >= decisions) {
                return null;
            }
            inspected++;
            if (step.condition() != null) {
                Boolean holds = conditionHolds(step.condition(), npc, state, nowMillis);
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
                    if (!executeAction(step.action(), npc, state, nowMillis)) {
                        return null;
                    }
                    state.stepIndex++;
                    return null;
                }
                case MOVE -> {
                    if (!moveAllowed(npc, step)) {
                        state.stepIndex++;
                        continue;
                    }
                    if (moving.size() >= maxPaths) {
                        return null;
                    }
                    moving.add(npc.id());
                    return new Target(step.x(), step.y());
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
        State state = states.get(id);
        if (state == null || !moving.remove(id)) {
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
        State state = states.computeIfAbsent(id, key -> new State());
        state.interval = null;
        state.stepIndex = 0;
        state.failures = 0;
        state.pausedUntil = nowMillis + pauseSeconds * MILLIS_PER_SECOND;
        moving.remove(id);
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

    private static Schedule parseSchedule(ConfigurationNode node, String path) {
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
        rejectUnknown(fields, Set.of("move", "wait", "action", "condition"), path);
        boolean hasMove = fields.containsKey("move");
        boolean hasWait = fields.containsKey("wait");
        boolean hasAction = fields.containsKey("action");
        int kinds = (hasMove ? 1 : 0) + (hasWait ? 1 : 0) + (hasAction ? 1 : 0);
        if (kinds != 1) {
            throw new IllegalArgumentException(
                    path + " must define exactly one of move, wait or action");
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

    private static boolean readBoolean(ConfigurationNode node, boolean fallback) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            return fallback;
        }
        Object raw = node.raw();
        return raw instanceof Boolean value ? value : fallback;
    }

    private static int readClampedInt(ConfigurationNode node, int fallback,
                                      int minimum, int maximum) {
        Long value = integralValue(node);
        if (value == null) {
            return fallback;
        }
        long clamped = Math.max(minimum, Math.min(maximum, value));
        return (int) clamped;
    }

    private static long readClampedLong(ConfigurationNode node, long fallback,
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

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, ConfigurationNode> mapping(ConfigurationNode node, String path) {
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

    private static void rejectUnknown(Map<String, ConfigurationNode> fields, Set<String> allowed,
                                      String path) {
        for (String key : fields.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown field '" + key + "' at " + path);
            }
        }
    }

    private static String requireString(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a non-blank string");
        }
        Object raw = node.raw();
        if (!(raw instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException(path + " must be a non-blank string");
        }
        return value;
    }

    private static boolean requireBoolean(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        Object raw = node.raw();
        if (!(raw instanceof Boolean value)) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        return value;
    }

    private static int requireBoundedInt(ConfigurationNode node, String path,
                                         int minimum, int maximum) {
        int value = requireInt(node, path);
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    path + " must be between " + minimum + " and " + maximum + ": " + value);
        }
        return value;
    }

    private static int requireInt(ConfigurationNode node, String path) {
        Long value = integralValue(node);
        if (value == null || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(path + " must be an integer");
        }
        return (int) (long) value;
    }

    /**
     * Movement destination on a single floor returned by {@link #decide(Citizen, int, long)}.
     *
     * @param x target world x coordinate
     * @param y target world y coordinate
     */
    record Target(int x, int y) {
    }

    private enum Kind {
        /** Moves the citizen toward a target tile. */
        MOVE,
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

    private record Schedule(List<Interval> intervals) {
    }

    private static final class State {
        private Interval interval;
        private int stepIndex;
        private int failures;
        private long pausedUntil;
    }
}
