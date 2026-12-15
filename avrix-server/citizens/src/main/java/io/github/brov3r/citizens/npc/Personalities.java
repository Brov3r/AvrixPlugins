package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Validates and resolves citizen personality profiles configured in YAML or registered by plugins.
 * <p>
 * Profiles consist of weighted selection, dialogue, gait, wandering, social and danger settings
 * with optional combat and healing overrides and an optional personal routine schedule parsed only
 * when automatic mode is enabled. Global combat and healing rules are parsed once from the
 * configuration root and inherited by every profile. YAML profiles and bindings are immutable for
 * the lifetime of the instance, while registered profiles are owned by identities and can be
 * replaced only by the same identity. Weighted candidates are rebuilt only when the profile set
 * changes, and snapshot definitions are copied defensively.
 */
final class Personalities {

    private static final Logger LOGGER = LoggerFactory.getLogger(Personalities.class);

    private static final int MIN_WEIGHT = 0;
    private static final int MAX_WEIGHT = 10_000;
    private static final int MIN_WANDER_INTERVAL_SECONDS = 0;
    private static final int MAX_WANDER_INTERVAL_SECONDS = 3600;
    private static final int DEFAULT_SOCIAL_RADIUS = 4;
    private static final int MIN_SOCIAL_RADIUS = 1;
    private static final int MAX_SOCIAL_RADIUS = 8;
    private static final double DEFAULT_SOCIAL_CHANCE = 0.0;
    private static final double MIN_SOCIAL_CHANCE = 0.0;
    private static final double MAX_SOCIAL_CHANCE = 1.0;
    private static final int DEFAULT_SOCIAL_COOLDOWN_SECONDS = 120;
    private static final int MIN_SOCIAL_COOLDOWN_SECONDS = 1;
    private static final int MAX_SOCIAL_COOLDOWN_SECONDS = 86_400;
    private static final int DEFAULT_DANGER_RADIUS = 4;
    private static final int MIN_DANGER_RADIUS = 1;
    private static final int MAX_DANGER_RADIUS = 8;
    private static final int DEFAULT_FLEE_DISTANCE = 6;
    private static final int MIN_FLEE_DISTANCE = 3;
    private static final int MAX_FLEE_DISTANCE = 20;
    private static final int DEFAULT_DANGER_COOLDOWN_SECONDS = 5;
    private static final int MIN_DANGER_COOLDOWN_SECONDS = 1;
    private static final int MAX_DANGER_COOLDOWN_SECONDS = 3600;
    private static final long MILLIS_PER_SECOND = 1000L;

    private static final Set<String> SECTION_FIELDS = Set.of("bindings", "profiles");
    private static final Set<String> PROFILE_FIELDS = Set.of("weight", "dialogue", "gait",
            "wanderIntervalSeconds", "social", "danger", "schedule", "combat", "healing");
    private static final Set<String> SOCIAL_FIELDS = Set.of("radius", "chance", "cooldownSeconds");
    private static final Set<String> DANGER_FIELDS = Set.of("reaction", "radius", "distance",
            "cooldownSeconds");

    private final boolean automatic;
    private final SurvivalRules rules;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<UUID, String> bindingsById = new HashMap<>();
    private final Map<String, String> bindingsByName = new HashMap<>();
    private List<Profile> weightedPool = List.of();
    private long weightedTotal;

    /**
     * Parses global combat and healing rules and personality profiles and bindings from the given
     * configuration root.
     * <p>
     * A null root or a root without a section is treated as empty or default configuration:
     * absent {@code combat} and {@code healing} sections use disabled legacy defaults, and an
     * absent {@code personalities} key yields no profiles. Other top-level sections such as
     * dialogue, autonomy or population are not interpreted by this class. When {@code automatic}
     * is false, profile schedules are not parsed even when present, while profiles and manual
     * dialogue bindings remain available.
     *
     * @param root configuration root containing optional {@code combat}, {@code healing} and
     *             {@code personalities} sections, may be null
     * @param automatic whether automatic behavior, including personal schedules, is enabled
     * @throws IllegalArgumentException if a section, profile or binding is invalid
     */
    Personalities(ConfigurationNode root, boolean automatic) {
        this.automatic = automatic;
        this.rules = SurvivalRules.parse(root);
        if (root != null && root.hasChild("personalities")) {
            ConfigurationNode section = root.node("personalities");
            if (section != null && !section.virtual()) {
                parse(section);
            }
        }
        rebuildWeightedPool();
    }

    /**
     * Returns the global combat and healing rules parsed once from the configuration root.
     *
     * @return immutable global survival rules inherited by personality profiles
     */
    SurvivalRules rules() {
        return rules;
    }

    /**
     * Resolves the personality profile for the given citizen.
     * <p>
     * A nonempty explicit personality identifier assigned to the citizen takes precedence over
     * YAML bindings. When it is set but does not name a profile, null is returned instead of
     * falling back to weighted selection. UUID bindings take precedence over case-insensitive
     * display-name bindings, and an unknown bound profile also yields null. Weighted selection is
     * performed only when allowed, no explicit identifier or binding matched, and positive-weight
     * profiles exist.
     *
     * @param npc citizen whose profile should be resolved, may be null
     * @param allowWeighted whether deterministic weighted selection is allowed as a fallback
     * @return the resolved profile, or null when no profile applies
     */
    synchronized Profile resolve(Citizen npc, boolean allowWeighted) {
        if (npc == null) {
            return null;
        }
        String explicit = npc.personalityId();
        if (explicit != null && !explicit.isEmpty()) {
            return profileOrNull(explicit);
        }
        String bound = bindingsById.get(npc.id());
        if (bound == null) {
            bound = bindingsByName.get(npc.name().toLowerCase(Locale.ROOT));
        }
        if (bound != null) {
            return profileOrNull(bound);
        }
        if (!allowWeighted || weightedPool.isEmpty() || weightedTotal <= 0L) {
            return null;
        }
        long mixed = mix64(npc.id().getMostSignificantBits()
                ^ mix64(npc.id().getLeastSignificantBits()));
        long target = Long.remainderUnsigned(mixed, weightedTotal);
        long cumulative = 0L;
        for (Profile profile : weightedPool) {
            cumulative += profile.weight();
            if (target < cumulative) {
                return profile;
            }
        }
        return weightedPool.get(weightedPool.size() - 1);
    }

    /**
     * Checks whether a profile with the given identifier exists.
     *
     * @param id personality identifier to check, may be null or invalid
     * @return true if a YAML or registered profile with the identifier exists, false otherwise
     */
    synchronized boolean contains(String id) {
        return id != null && entries.containsKey(id);
    }

    /**
     * Registers or replaces a profile owned by the given identity.
     * <p>
     * The definition node is snapshotted and validated before any existing profile is replaced.
     * Profiles defined in YAML cannot be overridden, and a profile owned by another identity
     * cannot be claimed or replaced. Invalid definitions and ownership conflicts are logged and
     * reported as false without changing the registry.
     *
     * @param owner object that owns the registration, compared by identity
     * @param id namespaced lower-case personality identifier
     * @param definition configuration node containing the profile definition
     * @return true when the profile was registered or replaced, false on invalid input or conflict
     */
    boolean register(Object owner, String id, ConfigurationNode definition) {
        if (owner == null) {
            LOGGER.warn("Rejected personality profile '{}': owner must not be null", id);
            return false;
        }
        if (id == null || !Citizen.validPersonalityId(id)) {
            LOGGER.warn("Rejected personality profile '{}' from owner {}: invalid identifier",
                    id, owner);
            return false;
        }
        if (definition == null) {
            LOGGER.warn("Rejected personality profile '{}' from owner {}: definition is null",
                    id, owner);
            return false;
        }
        ConfigurationNode snapshot;
        Profile profile;
        try {
            snapshot = definition.copy();
            profile = parseProfile(id, snapshot, "personalities.profiles." + id);
        } catch (RuntimeException e) {
            LOGGER.warn("Rejected personality profile '{}' from owner {}: {}",
                    id, owner, e.getMessage(), e);
            return false;
        }
        synchronized (this) {
            Entry existing = entries.get(id);
            if (existing != null) {
                if (existing.owner == null) {
                    LOGGER.warn("Rejected personality profile '{}' from owner {}: "
                            + "profile is defined in configuration", id, owner);
                    return false;
                }
                if (existing.owner != owner) {
                    LOGGER.warn("Rejected personality profile '{}' from owner {}: "
                            + "profile is owned by another owner", id, owner);
                    return false;
                }
            }
            entries.put(id, new Entry(owner, profile, snapshot));
            rebuildWeightedPool();
            return true;
        }
    }

    /**
     * Removes all registered profiles owned by the given identity.
     * <p>
     * YAML profiles are never removed, and profiles owned by other identities remain unchanged.
     *
     * @param owner object whose profiles should be removed, compared by identity
     * @return number of removed profiles
     * @throws NullPointerException if owner is null
     */
    int unregisterAll(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (this) {
            int before = entries.size();
            entries.values().removeIf(entry -> entry.owner == owner);
            int removed = before - entries.size();
            if (removed > 0) {
                rebuildWeightedPool();
            }
            return removed;
        }
    }

    /**
     * Returns detached deep-copy definitions of all configured and registered profiles, sorted by
     * canonical identifier.
     *
     * @return unmodifiable map from profile identifier to a detached copy of its definition
     */
    synchronized Map<String, ConfigurationNode> definitions() {
        List<String> ids = new ArrayList<>(entries.keySet());
        Collections.sort(ids);
        Map<String, ConfigurationNode> result = new LinkedHashMap<>();
        for (String id : ids) {
            result.put(id, entries.get(id).snapshot.copy());
        }
        return Collections.unmodifiableMap(result);
    }

    private Profile profileOrNull(String id) {
        Entry entry = entries.get(id);
        return entry == null ? null : entry.profile;
    }

    private void rebuildWeightedPool() {
        List<Profile> pool = new ArrayList<>();
        long total = 0L;
        for (Entry entry : entries.values()) {
            Profile profile = entry.profile;
            if (profile.weight() > 0) {
                pool.add(profile);
                total += profile.weight();
            }
        }
        pool.sort(Comparator.comparing(Profile::id));
        weightedPool = List.copyOf(pool);
        weightedTotal = total;
    }

    private void parse(ConfigurationNode section) {
        Map<String, ConfigurationNode> fields = Routines.mapping(section, "personalities");
        Routines.rejectUnknown(fields, SECTION_FIELDS, "personalities");
        if (fields.containsKey("profiles")) {
            parseProfiles(fields.get("profiles"));
        }
        if (fields.containsKey("bindings")) {
            parseBindings(fields.get("bindings"));
        }
    }

    private void parseProfiles(ConfigurationNode profilesNode) {
        Map<String, ConfigurationNode> nodes =
                Routines.mapping(profilesNode, "personalities.profiles");
        for (Map.Entry<String, ConfigurationNode> entry : nodes.entrySet()) {
            String id = entry.getKey();
            String path = "personalities.profiles." + id;
            if (!Citizen.validPersonalityId(id)) {
                throw new IllegalArgumentException(
                        "Personality profile identifier must be lowercase and namespaced: " + id);
            }
            ConfigurationNode snapshot = entry.getValue().copy();
            Profile profile = parseProfile(id, snapshot, path);
            entries.put(id, new Entry(null, profile, snapshot));
        }
    }

    private void parseBindings(ConfigurationNode bindingsNode) {
        Map<String, ConfigurationNode> bindings =
                Routines.mapping(bindingsNode, "personalities.bindings");
        for (Map.Entry<String, ConfigurationNode> entry : bindings.entrySet()) {
            String key = entry.getKey();
            if (key.isBlank()) {
                throw new IllegalArgumentException("Personality binding key must not be blank");
            }
            String target = Routines.requireString(entry.getValue(),
                    "personalities.bindings." + key);
            if (!Citizen.validPersonalityId(target)) {
                throw new IllegalArgumentException(
                        "Personality binding target must be lowercase and namespaced: " + target);
            }
            UUID uuid = Routines.parseUuid(key);
            if (uuid != null) {
                if (bindingsById.putIfAbsent(uuid, target) != null) {
                    throw new IllegalArgumentException(
                            "Duplicate personality binding for UUID: " + uuid);
                }
                continue;
            }
            if (!Citizen.validName(key)) {
                throw new IllegalArgumentException(
                        "Personality binding key must be a citizen name or UUID: " + key);
            }
            String normalized = key.toLowerCase(Locale.ROOT);
            if (bindingsByName.putIfAbsent(normalized, target) != null) {
                throw new IllegalArgumentException(
                        "Duplicate personality binding for citizen name: " + key);
            }
        }
    }

    private Profile parseProfile(String id, ConfigurationNode node, String path) {
        Map<String, ConfigurationNode> fields = Routines.mapping(node, path);
        Routines.rejectUnknown(fields, PROFILE_FIELDS, path);
        int weight = 0;
        if (fields.containsKey("weight")) {
            weight = Routines.requireBoundedInt(fields.get("weight"), path + ".weight",
                    MIN_WEIGHT, MAX_WEIGHT);
        }
        String dialogue = null;
        if (fields.containsKey("dialogue")) {
            dialogue = Routines.requireString(fields.get("dialogue"), path + ".dialogue");
            if (!Citizen.validPersonalityId(dialogue)) {
                throw new IllegalArgumentException(
                        path + ".dialogue must be lowercase and namespaced: " + dialogue);
            }
        }
        Gait gait = null;
        if (fields.containsKey("gait")) {
            gait = parseGait(fields.get("gait"), path + ".gait");
        }
        int wanderSeconds = 0;
        if (fields.containsKey("wanderIntervalSeconds")) {
            wanderSeconds = Routines.requireBoundedInt(fields.get("wanderIntervalSeconds"),
                    path + ".wanderIntervalSeconds", MIN_WANDER_INTERVAL_SECONDS,
                    MAX_WANDER_INTERVAL_SECONDS);
        }
        int socialRadius = DEFAULT_SOCIAL_RADIUS;
        double socialChance = DEFAULT_SOCIAL_CHANCE;
        int socialCooldownSeconds = DEFAULT_SOCIAL_COOLDOWN_SECONDS;
        if (fields.containsKey("social")) {
            String socialPath = path + ".social";
            Map<String, ConfigurationNode> social = Routines.mapping(fields.get("social"),
                    socialPath);
            Routines.rejectUnknown(social, SOCIAL_FIELDS, socialPath);
            if (social.containsKey("radius")) {
                socialRadius = Routines.requireBoundedInt(social.get("radius"),
                        socialPath + ".radius", MIN_SOCIAL_RADIUS, MAX_SOCIAL_RADIUS);
            }
            if (social.containsKey("chance")) {
                socialChance = requireChance(social.get("chance"), socialPath + ".chance");
            }
            if (social.containsKey("cooldownSeconds")) {
                socialCooldownSeconds = Routines.requireBoundedInt(social.get("cooldownSeconds"),
                        socialPath + ".cooldownSeconds", MIN_SOCIAL_COOLDOWN_SECONDS,
                        MAX_SOCIAL_COOLDOWN_SECONDS);
            }
        }
        Reaction reaction = Reaction.IGNORE;
        int dangerRadius = DEFAULT_DANGER_RADIUS;
        int fleeDistance = DEFAULT_FLEE_DISTANCE;
        int dangerCooldownSeconds = DEFAULT_DANGER_COOLDOWN_SECONDS;
        if (fields.containsKey("danger")) {
            String dangerPath = path + ".danger";
            Map<String, ConfigurationNode> danger = Routines.mapping(fields.get("danger"),
                    dangerPath);
            Routines.rejectUnknown(danger, DANGER_FIELDS, dangerPath);
            if (danger.containsKey("reaction")) {
                reaction = parseReaction(danger.get("reaction"), dangerPath + ".reaction");
            }
            if (danger.containsKey("radius")) {
                dangerRadius = Routines.requireBoundedInt(danger.get("radius"),
                        dangerPath + ".radius", MIN_DANGER_RADIUS, MAX_DANGER_RADIUS);
            }
            if (danger.containsKey("distance")) {
                fleeDistance = Routines.requireBoundedInt(danger.get("distance"),
                        dangerPath + ".distance", MIN_FLEE_DISTANCE, MAX_FLEE_DISTANCE);
            }
            if (danger.containsKey("cooldownSeconds")) {
                dangerCooldownSeconds = Routines.requireBoundedInt(danger.get("cooldownSeconds"),
                        dangerPath + ".cooldownSeconds", MIN_DANGER_COOLDOWN_SECONDS,
                        MAX_DANGER_COOLDOWN_SECONDS);
            }
        }
        Routines.Schedule schedule = null;
        if (automatic && fields.containsKey("schedule")) {
            schedule = Routines.parseSchedule(fields.get("schedule"), path + ".schedule");
        }
        SurvivalRules profileRules = parseRules(fields, path);
        return new Profile(id, weight, dialogue, gait,
                wanderSeconds * MILLIS_PER_SECOND, socialRadius, socialChance,
                socialCooldownSeconds * MILLIS_PER_SECOND, reaction, dangerRadius, fleeDistance,
                dangerCooldownSeconds * MILLIS_PER_SECOND, schedule, profileRules);
    }

    private SurvivalRules parseRules(Map<String, ConfigurationNode> fields, String path) {
        SurvivalRules.Combat combat = rules.combat();
        if (fields.containsKey("combat")) {
            combat = SurvivalRules.combatOverride(fields.get("combat"), path + ".combat",
                    rules.combat());
        }
        SurvivalRules.Healing healing = rules.healing();
        if (fields.containsKey("healing")) {
            healing = SurvivalRules.healingOverride(fields.get("healing"), path + ".healing",
                    rules.healing());
        }
        return new SurvivalRules(combat, healing);
    }

    private static Gait parseGait(ConfigurationNode node, String path) {
        String value = Routines.requireString(node, path);
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "walk" -> Gait.WALK;
            case "run" -> Gait.RUN;
            case "sneak" -> Gait.SNEAK;
            case "auto" -> Gait.AUTO;
            default -> throw new IllegalArgumentException(
                    path + " must be walk, run, sneak or auto: " + value);
        };
    }

    private static Reaction parseReaction(ConfigurationNode node, String path) {
        String value = Routines.requireString(node, path);
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "ignore" -> Reaction.IGNORE;
            case "pause" -> Reaction.PAUSE;
            case "flee" -> Reaction.FLEE;
            default -> throw new IllegalArgumentException(
                    path + " must be ignore, pause or flee: " + value);
        };
    }

    private static double requireChance(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a finite number");
        }
        Object raw = node.raw();
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException(path + " must be a finite number");
        }
        double value = number.doubleValue();
        if (!Double.isFinite(value) || value < MIN_SOCIAL_CHANCE || value > MAX_SOCIAL_CHANCE) {
            throw new IllegalArgumentException(
                    path + " must be between " + MIN_SOCIAL_CHANCE + " and "
                            + MAX_SOCIAL_CHANCE + ": " + value);
        }
        return value;
    }

    private static long mix64(long value) {
        long mixed = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
        return mixed ^ (mixed >>> 31);
    }

    /**
     * Reaction of a citizen when danger is detected.
     */
    enum Reaction {
        /** Ignore detected danger. */
        IGNORE,
        /** Pause the routine while danger is present. */
        PAUSE,
        /** Flee away from detected danger. */
        FLEE
    }

    /**
     * Immutable behavior settings of one personality profile.
     *
     * @param id namespaced lower-case personality identifier
     * @param weight selection weight between 0 and 10000
     * @param dialogue namespaced dialogue identifier, or null when not configured
     * @param gait gait override, or null to inherit the citizen gait
     * @param wanderIntervalMillis interval between wander decisions in milliseconds
     * @param socialRadius social interaction radius in tiles between 1 and 8
     * @param socialChance chance to start a social interaction between 0 and 1
     * @param socialCooldownMillis social interaction cooldown in milliseconds
     * @param reaction reaction to danger
     * @param dangerRadius danger detection radius in tiles between 1 and 8
     * @param fleeDistance flee distance in tiles between 3 and 20
     * @param dangerCooldownMillis danger reaction cooldown in milliseconds
     * @param schedule personal routine schedule parsed when automatic mode is enabled, or null
     * @param rules effective combat and healing settings inherited from the global rules
     */
    record Profile(String id, int weight, String dialogue, Gait gait, long wanderIntervalMillis,
                   int socialRadius, double socialChance, long socialCooldownMillis,
                   Reaction reaction, int dangerRadius, int fleeDistance,
                   long dangerCooldownMillis, Routines.Schedule schedule, SurvivalRules rules) {

        /**
         * Creates a profile using the legacy default survival rules.
         *
         * @param id namespaced lower-case personality identifier
         * @param weight selection weight between 0 and 10000
         * @param dialogue namespaced dialogue identifier, or null when not configured
         * @param gait gait override, or null to inherit the citizen gait
         * @param wanderIntervalMillis interval between wander decisions in milliseconds
         * @param socialRadius social interaction radius in tiles between 1 and 8
         * @param socialChance chance to start a social interaction between 0 and 1
         * @param socialCooldownMillis social interaction cooldown in milliseconds
         * @param reaction reaction to danger
         * @param dangerRadius danger detection radius in tiles between 1 and 8
         * @param fleeDistance flee distance in tiles between 3 and 20
         * @param dangerCooldownMillis danger reaction cooldown in milliseconds
         * @param schedule personal routine schedule parsed when automatic mode is enabled, or null
         */
        Profile(String id, int weight, String dialogue, Gait gait, long wanderIntervalMillis,
                int socialRadius, double socialChance, long socialCooldownMillis,
                Reaction reaction, int dangerRadius, int fleeDistance,
                long dangerCooldownMillis, Routines.Schedule schedule) {
            this(id, weight, dialogue, gait, wanderIntervalMillis, socialRadius, socialChance,
                    socialCooldownMillis, reaction, dangerRadius, fleeDistance,
                    dangerCooldownMillis, schedule, SurvivalRules.defaults());
        }
    }

    private static final class Entry {
        private final Object owner;
        private final Profile profile;
        private final ConfigurationNode snapshot;

        private Entry(Object owner, Profile profile, ConfigurationNode snapshot) {
            this.owner = owner;
            this.profile = profile;
            this.snapshot = snapshot;
        }
    }
}
