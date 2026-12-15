package io.github.brov3r.citizens.npc;

import org.spongepowered.configurate.ConfigurationNode;

import java.util.Map;
import java.util.Set;

/**
 * Immutable survival combat and healing rules resolved from configuration.
 * <p>
 * Global settings are parsed once from the top-level {@code combat} and {@code healing} sections.
 * Every personality profile inherits these settings and may override individual fields through its
 * own optional {@code combat} and {@code healing} blocks. A profile can never turn on combat,
 * healing, leader protection, player targeting or citizen targeting when the corresponding global
 * gate is disabled. Global gates also apply to one-shot API commands. Legacy configurations
 * without these sections keep both behaviors disabled.
 *
 * @param combat effective combat settings
 * @param healing effective healing settings
 */
record SurvivalRules(Combat combat, Healing healing) {

    private static final Set<String> COMBAT_FIELDS = Set.of("enabled", "selfDefense",
            "protectLeader", "allowPlayers", "allowCitizens", "ranged", "guardRadius", "range",
            "meleeDamage", "rangedDamage", "cooldownMillis", "retreatHealth");
    private static final Set<String> HEALING_FIELDS = Set.of("enabled", "threshold", "amount",
            "safeRadius", "shelterRadius", "delayMillis", "durationMillis", "cooldownMillis");

    /**
     * Returns the legacy default rules with combat and healing disabled.
     *
     * @return immutable default rules used when no combat or healing section is configured
     */
    static SurvivalRules defaults() {
        return new SurvivalRules(Combat.defaults(), Healing.defaults());
    }

    /**
     * Parses the top-level {@code combat} and {@code healing} sections of the given root.
     * <p>
     * A null root or an absent section uses legacy defaults with the corresponding behavior
     * disabled. Present sections are validated strictly: unknown fields, wrong scalar types and
     * out-of-range values are rejected.
     *
     * @param root configuration root containing optional top-level sections, may be null
     * @return immutable global rules
     * @throws IllegalArgumentException if a present section or any field is invalid
     */
    static SurvivalRules parse(ConfigurationNode root) {
        Combat combatDefaults = Combat.defaults();
        Healing healingDefaults = Healing.defaults();
        ConfigurationNode combatNode = section(root, "combat");
        Combat combat = combatNode == null
                ? combatDefaults
                : parseCombat(combatNode, "combat", combatDefaults);
        ConfigurationNode healingNode = section(root, "healing");
        Healing healing = healingNode == null
                ? healingDefaults
                : parseHealing(healingNode, "healing", healingDefaults);
        return new SurvivalRules(combat, healing);
    }

    /**
     * Parses a profile combat override on top of the given global combat rules.
     * <p>
     * Omitted fields inherit from the global rules. A profile cannot turn on combat, leader
     * protection, player targeting or citizen targeting when the global setting is disabled.
     *
     * @param node profile {@code combat} block
     * @param path configuration path used in validation error messages
     * @param global global combat settings inherited by the profile
     * @return effective profile combat settings
     * @throws IllegalArgumentException if the override block or any field is invalid
     */
    static Combat combatOverride(ConfigurationNode node, String path, Combat global) {
        Combat parsed = parseCombat(node, path, global);
        return new Combat(parsed.enabled() && global.enabled(),
                parsed.selfDefense(),
                parsed.protectLeader() && global.protectLeader(),
                parsed.allowPlayers() && global.allowPlayers(),
                parsed.allowCitizens() && global.allowCitizens(),
                parsed.ranged(),
                parsed.guardRadius(),
                parsed.range(),
                parsed.meleeDamage(),
                parsed.rangedDamage(),
                parsed.cooldownMillis(),
                parsed.retreatHealth());
    }

    /**
     * Parses a profile healing override on top of the given global healing rules.
     * <p>
     * Omitted fields inherit from the global rules. A profile cannot turn on healing when it is
     * disabled globally.
     *
     * @param node profile {@code healing} block
     * @param path configuration path used in validation error messages
     * @param global global healing settings inherited by the profile
     * @return effective profile healing settings
     * @throws IllegalArgumentException if the override block or any field is invalid
     */
    static Healing healingOverride(ConfigurationNode node, String path, Healing global) {
        Healing parsed = parseHealing(node, path, global);
        return new Healing(parsed.enabled() && global.enabled(),
                parsed.threshold(),
                parsed.amount(),
                parsed.safeRadius(),
                parsed.shelterRadius(),
                parsed.delayMillis(),
                parsed.durationMillis(),
                parsed.cooldownMillis());
    }

    private static ConfigurationNode section(ConfigurationNode root, String key) {
        if (root == null || !root.hasChild(key)) {
            return null;
        }
        ConfigurationNode node = root.node(key);
        return node == null || node.virtual() ? null : node;
    }

    private static Combat parseCombat(ConfigurationNode node, String path, Combat base) {
        Map<String, ConfigurationNode> fields = Routines.mapping(node, path);
        Routines.rejectUnknown(fields, COMBAT_FIELDS, path);
        return new Combat(
                readBoolean(fields, "enabled", path, base.enabled()),
                readBoolean(fields, "selfDefense", path, base.selfDefense()),
                readBoolean(fields, "protectLeader", path, base.protectLeader()),
                readBoolean(fields, "allowPlayers", path, base.allowPlayers()),
                readBoolean(fields, "allowCitizens", path, base.allowCitizens()),
                readBoolean(fields, "ranged", path, base.ranged()),
                readInt(fields, "guardRadius", path, base.guardRadius(), 0, 8),
                readInt(fields, "range", path, base.range(), 2, 8),
                readInt(fields, "meleeDamage", path, base.meleeDamage(), 1, 100),
                readInt(fields, "rangedDamage", path, base.rangedDamage(), 1, 100),
                readInt(fields, "cooldownMillis", path, base.cooldownMillis(), 500, 60_000),
                readInt(fields, "retreatHealth", path, base.retreatHealth(), 0, 99));
    }

    private static Healing parseHealing(ConfigurationNode node, String path, Healing base) {
        Map<String, ConfigurationNode> fields = Routines.mapping(node, path);
        Routines.rejectUnknown(fields, HEALING_FIELDS, path);
        return new Healing(
                readBoolean(fields, "enabled", path, base.enabled()),
                readInt(fields, "threshold", path, base.threshold(), 1, 99),
                readInt(fields, "amount", path, base.amount(), 1, 100),
                readInt(fields, "safeRadius", path, base.safeRadius(), 1, 8),
                readInt(fields, "shelterRadius", path, base.shelterRadius(), 2, 8),
                readInt(fields, "delayMillis", path, base.delayMillis(), 0, 60_000),
                readInt(fields, "durationMillis", path, base.durationMillis(), 250, 600_000),
                readInt(fields, "cooldownMillis", path, base.cooldownMillis(), 1000, 3_600_000));
    }

    private static boolean readBoolean(Map<String, ConfigurationNode> fields, String key,
                                       String path, boolean fallback) {
        if (!fields.containsKey(key)) {
            return fallback;
        }
        return Routines.requireBoolean(fields.get(key), path + "." + key);
    }

    private static int readInt(Map<String, ConfigurationNode> fields, String key, String path,
                               int fallback, int minimum, int maximum) {
        if (!fields.containsKey(key)) {
            return fallback;
        }
        return Routines.requireBoundedInt(fields.get(key), path + "." + key, minimum, maximum);
    }

    /**
     * Immutable combat settings for the global scope or one personality profile.
     *
     * @param enabled whether combat behavior is enabled, gated globally for automatic and API use
     * @param selfDefense whether a hurt citizen may defend itself after confirmed aggression
     * @param protectLeader whether followers may protect their leader
     * @param allowPlayers whether players may be targeted after recent confirmed aggression and
     *                     server permission; gated globally
     * @param allowCitizens whether citizens may be targeted through the API; gated globally
     * @param ranged whether the abstract ranged game effect is allowed without a held item
     * @param guardRadius guard radius in tiles between 0 and 8, where 0 disables guarding entirely
     * @param range attack range in tiles between 2 and 8
     * @param meleeDamage melee damage between 1 and 100, abstract RPG scale around 100 HP
     * @param rangedDamage ranged damage between 1 and 100, abstract RPG scale around 100 HP
     * @param cooldownMillis attack cooldown in milliseconds between 500 and 60000
     * @param retreatHealth health threshold between 0 and 99 at or below which a citizen retreats
     */
    record Combat(boolean enabled, boolean selfDefense, boolean protectLeader,
                  boolean allowPlayers, boolean allowCitizens, boolean ranged, int guardRadius,
                  int range, int meleeDamage, int rangedDamage, int cooldownMillis,
                  int retreatHealth) {

        private static Combat defaults() {
            return new Combat(false, true, true, false, true, true, 0, 8, 25, 15, 1500, 25);
        }
    }

    /**
     * Immutable healing settings for the global scope or one personality profile.
     *
     * @param enabled whether healing behavior is enabled, gated globally for automatic and API use
     * @param threshold inclusive health threshold between 1 and 99 at or below which healing may
     *                  start
     * @param amount health restored per treatment between 1 and 100
     * @param safeRadius safe radius in tiles around the treatment spot between 1 and 8
     * @param shelterRadius indoor shelter search radius in tiles between 2 and 8
     * @param delayMillis delay before treatment starts in milliseconds between 0 and 60000
     * @param durationMillis treatment duration in milliseconds between 250 and 600000
     * @param cooldownMillis healing cooldown in milliseconds between 1000 and 3600000
     */
    record Healing(boolean enabled, int threshold, int amount, int safeRadius,
                   int shelterRadius, int delayMillis, int durationMillis, int cooldownMillis) {

        private static Healing defaults() {
            return new Healing(false, 90, 20, 4, 6, 5000, 4000, 30000);
        }
    }
}
