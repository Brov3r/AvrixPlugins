package io.github.brov3r.citizens.npc;

import org.spongepowered.configurate.ConfigurationNode;

import java.util.Objects;

/**
 * Immutable parsed settings of the autonomous wanderer survival goals.
 * <p>
 * Values are read from {@code population.survival}. Out-of-range numbers are clamped and malformed
 * values fall back to documented defaults, matching the tolerant parsing of the legacy population
 * settings. The extension is enabled by default and can be disabled with
 * {@code population.survival.enabled: false}.
 *
 * @param enabled whether autonomous survival goals are enabled
 * @param intervalMillis interval between group goal selections in milliseconds
 * @param memoryTtlMillis lifetime of visited room and danger point memories in milliseconds
 * @param memoryEntries maximum retained entries per memory map
 * @param scanRadius square scan radius around the group in tiles
 * @param scanBudget maximum loaded tile inspections per goal selection
 * @param waitDistance maximum separation in tiles before leading members wait for stragglers
 * @param nightStartHour inclusive hour when night starts, from 0 to 23
 * @param nightEndHour exclusive hour when night ends, from 0 to 23
 * @param restIntervalMillis interval between group rests in milliseconds
 * @param restDurationMillis duration of one group rest in milliseconds
 * @param needIntervalMillis interval between simulated household need activities in milliseconds
 * @param socialRadius fallback social interaction radius in tiles when no profile is supplied
 * @param socialCooldownMillis fallback social cooldown in milliseconds when no profile is supplied
 * @param socialChance fallback social interaction chance between 0 and 1 when no profile is supplied
 * @param dangerAvoidDistance tiles around a remembered danger point that goals will avoid
 */
record SurvivalOptions(boolean enabled, long intervalMillis, long memoryTtlMillis,
                       int memoryEntries, int scanRadius, int scanBudget, int waitDistance,
                       int nightStartHour, int nightEndHour, long restIntervalMillis,
                       long restDurationMillis, long needIntervalMillis, int socialRadius,
                       long socialCooldownMillis, double socialChance, int dangerAvoidDistance) {

    private static final int DEFAULT_INTERVAL_SECONDS = 8;
    private static final int DEFAULT_MEMORY_TTL_SECONDS = 180;
    private static final int DEFAULT_MEMORY_ENTRIES = 64;
    private static final int DEFAULT_SCAN_RADIUS = 8;
    private static final int DEFAULT_SCAN_BUDGET = 96;
    private static final int DEFAULT_WAIT_DISTANCE = 6;
    private static final int DEFAULT_NIGHT_START_HOUR = 20;
    private static final int DEFAULT_NIGHT_END_HOUR = 6;
    private static final int DEFAULT_REST_INTERVAL_SECONDS = 60;
    private static final int DEFAULT_REST_DURATION_SECONDS = 8;
    private static final int DEFAULT_NEED_INTERVAL_SECONDS = 180;
    private static final int DEFAULT_SOCIAL_RADIUS = 4;
    private static final int DEFAULT_SOCIAL_COOLDOWN_SECONDS = 30;
    private static final double DEFAULT_SOCIAL_CHANCE = 0.2;
    private static final int DEFAULT_DANGER_AVOID_DISTANCE = 6;
    private static final int MIN_INTERVAL_SECONDS = 1;
    private static final int MAX_INTERVAL_SECONDS = 3600;
    private static final int MIN_MEMORY_TTL_SECONDS = 1;
    private static final int MAX_MEMORY_TTL_SECONDS = 86400;
    private static final int MIN_MEMORY_ENTRIES = 4;
    private static final int MAX_MEMORY_ENTRIES = 512;
    private static final int MIN_SCAN_RADIUS = 2;
    private static final int MAX_SCAN_RADIUS = 8;
    private static final int MIN_SCAN_BUDGET = 8;
    private static final int MAX_SCAN_BUDGET = 512;
    private static final int MIN_WAIT_DISTANCE = 2;
    private static final int MAX_WAIT_DISTANCE = 16;
    private static final int MIN_HOUR = 0;
    private static final int MAX_HOUR = 23;
    private static final int MIN_REST_INTERVAL_SECONDS = 1;
    private static final int MAX_REST_INTERVAL_SECONDS = 3600;
    private static final int MIN_REST_DURATION_SECONDS = 1;
    private static final int MAX_REST_DURATION_SECONDS = 600;
    private static final int MIN_NEED_INTERVAL_SECONDS = 1;
    private static final int MAX_NEED_INTERVAL_SECONDS = 86400;
    private static final int MIN_SOCIAL_RADIUS = 1;
    private static final int MAX_SOCIAL_RADIUS = 8;
    private static final int MIN_SOCIAL_COOLDOWN_SECONDS = 1;
    private static final int MAX_SOCIAL_COOLDOWN_SECONDS = 86400;
    private static final int MIN_DANGER_AVOID_DISTANCE = 1;
    private static final int MAX_DANGER_AVOID_DISTANCE = 16;

    /**
     * Returns the documented defaults used when the survival section is absent or malformed.
     *
     * @return immutable default survival goal options
     */
    static SurvivalOptions defaults() {
        return new SurvivalOptions(true,
                DEFAULT_INTERVAL_SECONDS * 1000L,
                DEFAULT_MEMORY_TTL_SECONDS * 1000L,
                DEFAULT_MEMORY_ENTRIES,
                DEFAULT_SCAN_RADIUS,
                DEFAULT_SCAN_BUDGET,
                DEFAULT_WAIT_DISTANCE,
                DEFAULT_NIGHT_START_HOUR,
                DEFAULT_NIGHT_END_HOUR,
                DEFAULT_REST_INTERVAL_SECONDS * 1000L,
                DEFAULT_REST_DURATION_SECONDS * 1000L,
                DEFAULT_NEED_INTERVAL_SECONDS * 1000L,
                DEFAULT_SOCIAL_RADIUS,
                DEFAULT_SOCIAL_COOLDOWN_SECONDS * 1000L,
                DEFAULT_SOCIAL_CHANCE,
                DEFAULT_DANGER_AVOID_DISTANCE);
    }

    /**
     * Parses survival goal options from the {@code population.survival} section of a root.
     *
     * @param root configuration root containing the {@code population} section
     * @return immutable parsed and bounded survival goal options
     * @throws NullPointerException if root is null
     */
    static SurvivalOptions parse(ConfigurationNode root) {
        Objects.requireNonNull(root, "root");
        ConfigurationNode section = root.node("population").node("survival");
        if (section == null || section.virtual() || section.isNull() || !section.isMap()) {
            return defaults();
        }
        boolean enabled = Routines.readBoolean(section.node("enabled"), true);
        int intervalSeconds = Routines.readClampedInt(section.node("intervalSeconds"),
                DEFAULT_INTERVAL_SECONDS, MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS);
        int memoryTtlSeconds = Routines.readClampedInt(section.node("memoryTtlSeconds"),
                DEFAULT_MEMORY_TTL_SECONDS, MIN_MEMORY_TTL_SECONDS, MAX_MEMORY_TTL_SECONDS);
        int memoryEntries = Routines.readClampedInt(section.node("memoryEntries"),
                DEFAULT_MEMORY_ENTRIES, MIN_MEMORY_ENTRIES, MAX_MEMORY_ENTRIES);
        int scanRadius = Routines.readClampedInt(section.node("scanRadius"),
                DEFAULT_SCAN_RADIUS, MIN_SCAN_RADIUS, MAX_SCAN_RADIUS);
        int scanBudget = Routines.readClampedInt(section.node("scanBudget"),
                DEFAULT_SCAN_BUDGET, MIN_SCAN_BUDGET, MAX_SCAN_BUDGET);
        int waitDistance = Routines.readClampedInt(section.node("waitDistance"),
                DEFAULT_WAIT_DISTANCE, MIN_WAIT_DISTANCE, MAX_WAIT_DISTANCE);
        int nightStartHour = Routines.readClampedInt(section.node("nightStartHour"),
                DEFAULT_NIGHT_START_HOUR, MIN_HOUR, MAX_HOUR);
        int nightEndHour = Routines.readClampedInt(section.node("nightEndHour"),
                DEFAULT_NIGHT_END_HOUR, MIN_HOUR, MAX_HOUR);
        int restIntervalSeconds = Routines.readClampedInt(section.node("restIntervalSeconds"),
                DEFAULT_REST_INTERVAL_SECONDS, MIN_REST_INTERVAL_SECONDS,
                MAX_REST_INTERVAL_SECONDS);
        int restDurationSeconds = Routines.readClampedInt(section.node("restDurationSeconds"),
                DEFAULT_REST_DURATION_SECONDS, MIN_REST_DURATION_SECONDS,
                MAX_REST_DURATION_SECONDS);
        int needIntervalSeconds = Routines.readClampedInt(section.node("needIntervalSeconds"),
                DEFAULT_NEED_INTERVAL_SECONDS, MIN_NEED_INTERVAL_SECONDS,
                MAX_NEED_INTERVAL_SECONDS);
        int socialRadius = Routines.readClampedInt(section.node("socialRadius"),
                DEFAULT_SOCIAL_RADIUS, MIN_SOCIAL_RADIUS, MAX_SOCIAL_RADIUS);
        int socialCooldownSeconds = Routines.readClampedInt(section.node("socialCooldownSeconds"),
                DEFAULT_SOCIAL_COOLDOWN_SECONDS, MIN_SOCIAL_COOLDOWN_SECONDS,
                MAX_SOCIAL_COOLDOWN_SECONDS);
        double socialChance = readChance(section.node("socialChance"), DEFAULT_SOCIAL_CHANCE);
        int dangerAvoidDistance = Routines.readClampedInt(section.node("dangerAvoidDistance"),
                DEFAULT_DANGER_AVOID_DISTANCE, MIN_DANGER_AVOID_DISTANCE,
                MAX_DANGER_AVOID_DISTANCE);
        return new SurvivalOptions(enabled,
                intervalSeconds * 1000L,
                memoryTtlSeconds * 1000L,
                memoryEntries,
                scanRadius,
                scanBudget,
                waitDistance,
                nightStartHour,
                nightEndHour,
                restIntervalSeconds * 1000L,
                restDurationSeconds * 1000L,
                needIntervalSeconds * 1000L,
                socialRadius,
                socialCooldownSeconds * 1000L,
                socialChance,
                dangerAvoidDistance);
    }

    private static double readChance(ConfigurationNode node, double fallback) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            return fallback;
        }
        Object raw = node.raw();
        if (!(raw instanceof Number number)) {
            return fallback;
        }
        double value = number.doubleValue();
        if (!Double.isFinite(value)) {
            return fallback;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
