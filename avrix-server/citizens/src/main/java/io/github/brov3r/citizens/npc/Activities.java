package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.ActivityResult;
import io.github.brov3r.citizens.api.ActivityTarget;
import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.api.RoutineRegistry;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Parses activity settings and registers simulated or real citizen activity routine actions.
 * <p>
 * Built-in actions always simulate non-door activities. Custom YAML actions can request real
 * consumption, looting or door interactions only when the matching opt-in flag is enabled and an
 * explicit target is configured. Registered actions are owned by this instance, conflicts never
 * override other registrations, partial registrations are cleaned up on failure, and the service
 * unregisters this instance when it closes.
 */
final class Activities {

    private static final int MIN_DURATION_MILLIS = 250;
    private static final int MAX_DURATION_MILLIS = 600_000;
    private static final int MIN_TARGET_VALUES = 3;
    private static final int MAX_TARGET_VALUES = 6;
    private static final int UNSPECIFIED = -1;
    private static final Pattern ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]*:[a-z0-9][a-z0-9._-]*");
    private static final Set<String> SECTION_FIELDS = Set.of("allowConsumption", "allowLoot",
            "allowDoors", "durationsMillis", "lootTypes", "actions");
    private static final Set<String> ACTION_FIELDS = Set.of("activity", "durationMillis", "real",
            "target");
    private static final Map<CitizenActivity, Long> DEFAULT_DURATIONS = defaults();

    private final boolean allowConsumption;
    private final boolean allowLoot;
    private final boolean allowDoors;
    private final Map<CitizenActivity, Long> durations;
    private final Map<String, Action> actions;

    /**
     * Parses activity settings from the {@code activities} section of the given configuration root.
     * <p>
     * A null root or a root without an {@code activities} key uses disabled real-effect flags,
     * default durations and no custom actions. Other top-level sections are ignored.
     *
     * @param root configuration root containing an optional {@code activities} section, may be null
     * @throws IllegalArgumentException if the section or any activity setting is invalid
     */
    Activities(ConfigurationNode root) {
        boolean consumption = false;
        boolean loot = false;
        boolean doors = false;
        Map<CitizenActivity, Long> parsedDurations = new EnumMap<>(CitizenActivity.class);
        parsedDurations.putAll(DEFAULT_DURATIONS);
        Map<String, Action> parsedActions = new LinkedHashMap<>();
        if (root != null && root.hasChild("activities")) {
            ConfigurationNode section = root.node("activities");
            if (section != null && !section.virtual()) {
                Map<String, ConfigurationNode> fields = Routines.mapping(section, "activities");
                Routines.rejectUnknown(fields, SECTION_FIELDS, "activities");
                if (fields.containsKey("allowConsumption")) {
                    consumption = Routines.requireBoolean(fields.get("allowConsumption"),
                            "activities.allowConsumption");
                }
                if (fields.containsKey("allowLoot")) {
                    loot = Routines.requireBoolean(fields.get("allowLoot"),
                            "activities.allowLoot");
                }
                if (fields.containsKey("allowDoors")) {
                    doors = Routines.requireBoolean(fields.get("allowDoors"),
                            "activities.allowDoors");
                }
                if (fields.containsKey("durationsMillis")) {
                    parseDurations(fields.get("durationsMillis"), parsedDurations);
                }
                if (fields.containsKey("lootTypes")) {
                    parseLootTypes(fields.get("lootTypes"));
                }
                if (fields.containsKey("actions")) {
                    parseActions(fields.get("actions"), parsedDurations, parsedActions);
                }
            }
        }
        this.allowConsumption = consumption;
        this.allowLoot = loot;
        this.allowDoors = doors;
        this.durations = parsedDurations;
        this.actions = parsedActions;
    }

    /**
     * Checks whether real effects are enabled for the given activity category.
     *
     * @param activity activity to check, may be null
     * @return true only when the matching category opt-in flag is enabled, false otherwise
     */
    boolean real(CitizenActivity activity) {
        if (activity == null) {
            return false;
        }
        return switch (activity) {
            case EAT, DRINK, WASH -> allowConsumption;
            case LOOT -> allowLoot;
            case OPEN_DOOR, CLOSE_DOOR -> allowDoors;
            default -> false;
        };
    }

    /**
     * Returns the configured or default duration of the given activity.
     *
     * @param activity activity whose duration is requested, may be null
     * @return duration in milliseconds between 250 and 600000, or zero when activity is null
     */
    long duration(CitizenActivity activity) {
        if (activity == null) {
            return 0L;
        }
        Long value = durations.get(activity);
        return value == null ? 0L : value;
    }

    /**
     * Registers built-in and custom configured activity actions in the routine registry.
     * <p>
     * Built-in actions use identifiers {@code citizens:<lower_case activity>} for non-door
     * activities and always simulate. Custom actions use their namespaced configuration keys and
     * pass their target, effective real flag and duration to {@link CitizenService}. Actions are
     * owned by this instance; existing registrations are never overridden. If any registration
     * fails, all actions registered by this call are removed via
     * {@link RoutineRegistry#unregisterAll(Object)} before the failure is rethrown.
     *
     * @param registry routine registry to register actions in
     * @param service citizen service that performs requested activities
     * @throws NullPointerException if registry or service is null
     * @throws RuntimeException if a registration fails, after cleaning up this instance's actions
     */
    void register(RoutineRegistry registry, CitizenService service) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(service, "service");
        boolean registered = false;
        try {
            for (CitizenActivity activity : CitizenActivity.values()) {
                if (activity == CitizenActivity.OPEN_DOOR
                        || activity == CitizenActivity.CLOSE_DOOR) {
                    continue;
                }
                String id = "citizens:" + activity.name().toLowerCase(Locale.ROOT);
                long durationMillis = duration(activity);
                registry.registerAction(this, id, npc -> service.perform(npc.id(), activity,
                        null, false, durationMillis) != ActivityResult.REFUSED);
            }
            for (Action action : actions.values()) {
                boolean effectiveReal = action.real() && real(action.activity());
                ActivityTarget target = action.target();
                CitizenActivity activity = action.activity();
                long durationMillis = action.durationMillis();
                registry.registerAction(this, action.id(), npc -> service.perform(npc.id(),
                        activity, target, effectiveReal, durationMillis)
                        != ActivityResult.REFUSED);
            }
            registered = true;
        } finally {
            if (!registered) {
                registry.unregisterAll(this);
            }
        }
    }

    private static void parseDurations(ConfigurationNode node,
                                       Map<CitizenActivity, Long> target) {
        Map<String, ConfigurationNode> entries = Routines.mapping(node,
                "activities.durationsMillis");
        for (Map.Entry<String, ConfigurationNode> entry : entries.entrySet()) {
            String key = entry.getKey();
            String path = "activities.durationsMillis." + key;
            CitizenActivity activity = parseDurationKey(key, path);
            int value = Routines.requireBoundedInt(entry.getValue(), path,
                    MIN_DURATION_MILLIS, MAX_DURATION_MILLIS);
            target.put(activity, (long) value);
        }
    }

    private static CitizenActivity parseDurationKey(String key, String path) {
        for (CitizenActivity activity : CitizenActivity.values()) {
            if (activity.name().toLowerCase(Locale.ROOT).equals(key)) {
                return activity;
            }
        }
        throw new IllegalArgumentException(
                path + " is not a known lower-case activity name: " + key);
    }

    private static void parseLootTypes(ConfigurationNode node) {
        String path = "activities.lootTypes";
        if (node == null || !node.isList()) {
            throw new IllegalArgumentException(path + " must be a list of item type names");
        }
        List<? extends ConfigurationNode> entries = node.childrenList();
        for (int index = 0; index < entries.size(); index++) {
            Routines.requireString(entries.get(index), path + "[" + index + "]");
        }
    }

    private static void parseActions(ConfigurationNode node,
                                     Map<CitizenActivity, Long> durations,
                                     Map<String, Action> target) {
        Map<String, ConfigurationNode> entries = Routines.mapping(node, "activities.actions");
        for (Map.Entry<String, ConfigurationNode> entry : entries.entrySet()) {
            String id = entry.getKey();
            String path = "activities.actions." + id;
            if (!ID_PATTERN.matcher(id).matches()) {
                throw new IllegalArgumentException(
                        "Activity action identifier must be namespaced and lower-case: " + id);
            }
            Map<String, ConfigurationNode> fields = Routines.mapping(entry.getValue(), path);
            Routines.rejectUnknown(fields, ACTION_FIELDS, path);
            if (!fields.containsKey("activity")) {
                throw new IllegalArgumentException(path + ".activity is required");
            }
            CitizenActivity activity = parseActivity(fields.get("activity"),
                    path + ".activity");
            boolean real = false;
            if (fields.containsKey("real")) {
                real = Routines.requireBoolean(fields.get("real"), path + ".real");
            }
            long durationMillis = durations.getOrDefault(activity, 0L);
            if (fields.containsKey("durationMillis")) {
                durationMillis = Routines.requireBoundedInt(fields.get("durationMillis"),
                        path + ".durationMillis", MIN_DURATION_MILLIS, MAX_DURATION_MILLIS);
            }
            ActivityTarget activityTarget = null;
            if (fields.containsKey("target")) {
                activityTarget = parseTarget(fields.get("target"), path + ".target");
            }
            if (real && activityTarget == null) {
                throw new IllegalArgumentException(
                        path + ": real activity requires an explicit target");
            }
            target.put(id, new Action(id, activity, durationMillis, real, activityTarget));
        }
    }

    private static CitizenActivity parseActivity(ConfigurationNode node, String path) {
        String value = Routines.requireString(node, path);
        try {
            return CitizenActivity.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    path + " must be a valid citizen activity: " + value);
        }
    }

    private static ActivityTarget parseTarget(ConfigurationNode node, String path) {
        if (node == null || !node.isList()) {
            throw new IllegalArgumentException(
                    path + " must be a list of 3 to 6 integers");
        }
        List<? extends ConfigurationNode> values = node.childrenList();
        if (values.size() < MIN_TARGET_VALUES || values.size() > MAX_TARGET_VALUES) {
            throw new IllegalArgumentException(
                    path + " must contain between 3 and 6 integers");
        }
        int[] parsed = {0, 0, 0, UNSPECIFIED, UNSPECIFIED, UNSPECIFIED};
        for (int index = 0; index < values.size(); index++) {
            parsed[index] = Routines.requireInt(values.get(index), path + "[" + index + "]");
        }
        return new ActivityTarget(parsed[0], parsed[1], parsed[2], parsed[3], parsed[4],
                parsed[5]);
    }

    private static Map<CitizenActivity, Long> defaults() {
        Map<CitizenActivity, Long> values = new EnumMap<>(CitizenActivity.class);
        values.put(CitizenActivity.WAVE, 1000L);
        values.put(CitizenActivity.WAVE_BYE, 1000L);
        values.put(CitizenActivity.NOD, 500L);
        values.put(CitizenActivity.CLAP, 1500L);
        values.put(CitizenActivity.THANK, 1500L);
        values.put(CitizenActivity.THUMBS_UP, 1000L);
        values.put(CitizenActivity.SIT, 5000L);
        values.put(CitizenActivity.EAT, 4000L);
        values.put(CitizenActivity.DRINK, 3000L);
        values.put(CitizenActivity.WASH, 5000L);
        values.put(CitizenActivity.LOOT, 3000L);
        values.put(CitizenActivity.OPEN_DOOR, 1000L);
        values.put(CitizenActivity.CLOSE_DOOR, 1000L);
        values.put(CitizenActivity.BANDAGE, 4000L);
        values.put(CitizenActivity.STOP_GESTURE, 1000L);
        values.put(CitizenActivity.SHOUT, 1000L);
        return values;
    }

    private record Action(String id, CitizenActivity activity, long durationMillis, boolean real,
                          ActivityTarget target) {
    }
}
