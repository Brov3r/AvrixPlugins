package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.npc.Personalities.Profile;
import io.github.brov3r.citizens.npc.Personalities.Reaction;
import io.github.brov3r.citizens.npc.SurvivalRules.Combat;
import io.github.brov3r.citizens.npc.SurvivalRules.Healing;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.net.URL;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurvivalRulesTest {

    @Test
    void legacySectionsDefaultToDisabledRules() throws Exception {
        SurvivalRules expected = SurvivalRules.defaults();
        assertEquals(new Combat(false, true, true, false, true, true, 0, 8, 25, 15, 1500, 25),
                expected.combat());
        assertEquals(new Healing(false, 90, 20, 4, 6, 5000, 4000, 30000), expected.healing());
        assertEquals(expected, new Personalities(null, true).rules());
        assertEquals(expected, new Personalities(yaml("""
                dialogue:
                  trees: {}
                autonomy:
                  enabled: false
                population:
                  enabled: false
                """), true).rules());
        assertEquals(expected, new Personalities(yaml("""
                combat: {}
                healing: {}
                """), true).rules());

        Personalities personalities = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:defaults": {}
                """), true);
        Profile defaults = personalities.resolve(
                citizen(uuid(1), "Alice").withPersonalityId("citizens:defaults"), false);
        assertNotNull(defaults);
        assertEquals(expected, defaults.rules());
        assertEquals(new Profile("citizens:defaults", 0, null, null, 0L, 4, 0.0, 120_000L,
                Reaction.IGNORE, 4, 6, 5_000L, null), defaults);
    }

    @Test
    void parsesGlobalRulesAndInheritsThemIntoProfiles() throws Exception {
        Personalities personalities = new Personalities(yaml("""
                combat:
                  enabled: true
                  selfDefense: false
                  protectLeader: false
                  allowPlayers: true
                  allowCitizens: false
                  ranged: false
                  guardRadius: 3
                  range: 5
                  meleeDamage: 40
                  rangedDamage: 30
                  cooldownMillis: 2500
                  retreatHealth: 35
                healing:
                  enabled: true
                  threshold: 75
                  amount: 25
                  safeRadius: 3
                  shelterRadius: 5
                  delayMillis: 2000
                  durationMillis: 3000
                  cooldownMillis: 45000
                personalities:
                  profiles:
                    "citizens:inherits": {}
                    "citizens:combat":
                      combat:
                        enabled: false
                        meleeDamage: 60
                    "citizens:healing":
                      healing:
                        threshold: 60
                        amount: 15
                """), true);
        Combat globalCombat = new Combat(true, false, false, true, false, false, 3, 5, 40, 30,
                2500, 35);
        Healing globalHealing = new Healing(true, 75, 25, 3, 5, 2000, 3000, 45000);
        assertEquals(globalCombat, personalities.rules().combat());
        assertEquals(globalHealing, personalities.rules().healing());

        Profile inherits = resolve(personalities, "citizens:inherits");
        assertEquals(globalCombat, inherits.rules().combat());
        assertEquals(globalHealing, inherits.rules().healing());

        Profile combat = resolve(personalities, "citizens:combat");
        assertEquals(new Combat(false, false, false, true, false, false, 3, 5, 60, 30, 2500, 35),
                combat.rules().combat());
        assertEquals(globalHealing, combat.rules().healing());

        Profile healing = resolve(personalities, "citizens:healing");
        assertEquals(globalCombat, healing.rules().combat());
        assertEquals(new Healing(true, 60, 15, 3, 5, 2000, 3000, 45000),
                healing.rules().healing());
    }

    @Test
    void acceptsBoundaryValues() throws Exception {
        Personalities minimum = new Personalities(yaml("""
                combat:
                  enabled: false
                  selfDefense: false
                  protectLeader: false
                  allowPlayers: false
                  allowCitizens: false
                  ranged: false
                  guardRadius: 0
                  range: 2
                  meleeDamage: 1
                  rangedDamage: 1
                  cooldownMillis: 500
                  retreatHealth: 0
                healing:
                  enabled: false
                  threshold: 1
                  amount: 1
                  safeRadius: 1
                  shelterRadius: 2
                  delayMillis: 0
                  durationMillis: 250
                  cooldownMillis: 1000
                """), true);
        assertEquals(new Combat(false, false, false, false, false, false, 0, 2, 1, 1, 500, 0),
                minimum.rules().combat());
        assertEquals(new Healing(false, 1, 1, 1, 2, 0, 250, 1000), minimum.rules().healing());

        Personalities maximum = new Personalities(yaml("""
                combat:
                  enabled: true
                  selfDefense: true
                  protectLeader: true
                  allowPlayers: true
                  allowCitizens: true
                  ranged: true
                  guardRadius: 8
                  range: 8
                  meleeDamage: 100
                  rangedDamage: 100
                  cooldownMillis: 60000
                  retreatHealth: 99
                healing:
                  enabled: true
                  threshold: 99
                  amount: 100
                  safeRadius: 8
                  shelterRadius: 8
                  delayMillis: 60000
                  durationMillis: 600000
                  cooldownMillis: 3600000
                personalities:
                  profiles:
                    "citizens:max":
                      combat:
                        guardRadius: 8
                        retreatHealth: 99
                      healing:
                        shelterRadius: 8
                        durationMillis: 600000
                """), true);
        Combat maxCombat = new Combat(true, true, true, true, true, true, 8, 8, 100, 100,
                60000, 99);
        Healing maxHealing = new Healing(true, 99, 100, 8, 8, 60000, 600000, 3600000);
        assertEquals(maxCombat, maximum.rules().combat());
        assertEquals(maxHealing, maximum.rules().healing());
        Profile max = resolve(maximum, "citizens:max");
        assertEquals(maxCombat, max.rules().combat());
        assertEquals(maxHealing, max.rules().healing());
    }

    @Test
    void globalGatesCannotBeEnabledByProfiles() throws Exception {
        Personalities disabled = new Personalities(yaml("""
                combat:
                  enabled: false
                  selfDefense: false
                  protectLeader: false
                  allowPlayers: false
                  allowCitizens: false
                  ranged: false
                  range: 5
                  meleeDamage: 30
                  cooldownMillis: 2000
                healing:
                  enabled: false
                  threshold: 70
                  amount: 25
                personalities:
                  profiles:
                    "citizens:override":
                      combat:
                        enabled: true
                        selfDefense: true
                        protectLeader: true
                        allowPlayers: true
                        allowCitizens: true
                        ranged: true
                        range: 4
                        meleeDamage: 50
                        cooldownMillis: 3000
                      healing:
                        enabled: true
                        threshold: 60
                        amount: 30
                """), true);
        Profile override = resolve(disabled, "citizens:override");
        assertEquals(new Combat(false, true, false, false, false, true, 0, 4, 50, 15, 3000, 25),
                override.rules().combat());
        assertEquals(new Healing(false, 60, 30, 4, 6, 5000, 4000, 30000),
                override.rules().healing());

        Object owner = new Object();
        assertTrue(disabled.register(owner, "citizens:api", yaml("""
                combat:
                  enabled: true
                  protectLeader: true
                  allowPlayers: true
                  allowCitizens: true
                healing:
                  enabled: true
                """)));
        Profile registered = resolve(disabled, "citizens:api");
        assertEquals(new Combat(false, false, false, false, false, false, 0, 5, 30, 15, 2000, 25),
                registered.rules().combat());
        assertEquals(new Healing(false, 70, 25, 4, 6, 5000, 4000, 30000),
                registered.rules().healing());

        Personalities enabled = new Personalities(yaml("""
                combat:
                  enabled: true
                  protectLeader: false
                  allowPlayers: true
                  allowCitizens: false
                healing:
                  enabled: true
                personalities:
                  profiles:
                    "citizens:gate":
                      combat:
                        enabled: true
                        protectLeader: true
                        allowPlayers: true
                        allowCitizens: true
                      healing:
                        enabled: false
                """), true);
        Profile gate = resolve(enabled, "citizens:gate");
        assertTrue(gate.rules().combat().enabled());
        assertFalse(gate.rules().combat().protectLeader());
        assertTrue(gate.rules().combat().allowPlayers());
        assertFalse(gate.rules().combat().allowCitizens());
        assertFalse(gate.rules().healing().enabled());
    }

    @Test
    void rejectsStrictInvalidGlobalAndProfileRules() throws Exception {
        List<String> invalid = List.of(
                "combat: broken",
                "healing: broken",
                "combat:\n  extra: true",
                "healing:\n  extra: true",
                "combat:\n  enabled: \"true\"",
                "combat:\n  selfDefense: 1",
                "combat:\n  protectLeader: \"null\"",
                "combat:\n  allowPlayers: 1",
                "combat:\n  allowCitizens: []",
                "combat:\n  ranged: 5",
                "combat:\n  guardRadius: -1",
                "combat:\n  guardRadius: 9",
                "combat:\n  range: 1",
                "combat:\n  range: 9",
                "combat:\n  range: \"8\"",
                "combat:\n  range: 8.5",
                "combat:\n  meleeDamage: 0",
                "combat:\n  meleeDamage: 101",
                "combat:\n  rangedDamage: 0",
                "combat:\n  rangedDamage: 101",
                "combat:\n  cooldownMillis: 499",
                "combat:\n  cooldownMillis: 60001",
                "combat:\n  retreatHealth: -1",
                "combat:\n  retreatHealth: 100",
                "healing:\n  enabled: \"true\"",
                "healing:\n  threshold: 0",
                "healing:\n  threshold: 100",
                "healing:\n  amount: 0",
                "healing:\n  amount: 101",
                "healing:\n  safeRadius: 0",
                "healing:\n  safeRadius: 9",
                "healing:\n  shelterRadius: 1",
                "healing:\n  shelterRadius: 9",
                "healing:\n  delayMillis: -1",
                "healing:\n  delayMillis: 60001",
                "healing:\n  durationMillis: 249",
                "healing:\n  durationMillis: 600001",
                "healing:\n  cooldownMillis: 999",
                "healing:\n  cooldownMillis: 3600001",
                profileRule("combat: []"),
                profileRule("combat:\n        unknown: 1"),
                profileRule("combat:\n        enabled: 1"),
                profileRule("combat:\n        guardRadius: 9"),
                profileRule("combat:\n        range: 1"),
                profileRule("combat:\n        meleeDamage: 101"),
                profileRule("healing: []"),
                profileRule("healing:\n        unknown: 1"),
                profileRule("healing:\n        enabled: \"yes\""),
                profileRule("healing:\n        threshold: 0"),
                profileRule("healing:\n        shelterRadius: 9"),
                profileRule("healing:\n        durationMillis: 249"),
                profileRule("healing:\n        cooldownMillis: 3600001"));
        for (String text : invalid) {
            ConfigurationNode root = yaml(text);
            assertThrows(IllegalArgumentException.class,
                    () -> new Personalities(root, true), text);
        }

        Personalities personalities = new Personalities(null, true);
        Object owner = new Object();
        assertFalse(personalities.register(owner, "citizens:bad",
                yaml("combat:\n  range: 9\n")));
        assertFalse(personalities.register(owner, "citizens:bad",
                yaml("healing:\n  unknown: 1\n")));
        assertFalse(personalities.register(owner, "citizens:bad",
                yaml("combat: broken\n")));
        assertFalse(personalities.contains("citizens:bad"));
        assertNull(personalities.resolve(
                citizen(uuid(1), "Alice").withPersonalityId("citizens:bad"), false));
    }

    @Test
    void dynamicRegisteredProfilesResolveInheritedRules() throws Exception {
        Personalities personalities = new Personalities(yaml("""
                combat:
                  enabled: true
                  protectLeader: true
                  allowPlayers: true
                  allowCitizens: true
                  ranged: true
                  range: 6
                  meleeDamage: 35
                  retreatHealth: 20
                healing:
                  enabled: true
                  threshold: 85
                  amount: 30
                """), true);
        Combat globalCombat = personalities.rules().combat();
        Healing globalHealing = personalities.rules().healing();
        Object owner = new Object();
        assertTrue(personalities.register(owner, "citizens:dynamic", yaml("""
                combat:
                  enabled: false
                  ranged: false
                  meleeDamage: 45
                healing:
                  threshold: 65
                  durationMillis: 6000
                """)));
        Profile dynamic = resolve(personalities, "citizens:dynamic");
        assertEquals(new Combat(false, true, true, true, true, false, 0, 6, 45, 15, 1500, 20),
                dynamic.rules().combat());
        assertEquals(new Healing(true, 65, 30, 4, 6, 5000, 6000, 30000),
                dynamic.rules().healing());

        assertTrue(personalities.register(owner, "citizens:dynamic", yaml("""
                combat:
                  selfDefense: false
                """)));
        Profile replaced = resolve(personalities, "citizens:dynamic");
        assertEquals(new Combat(true, false, true, true, true, true, 0, 6, 35, 15, 1500, 20),
                replaced.rules().combat());
        assertEquals(globalHealing, replaced.rules().healing());

        assertEquals(1, personalities.unregisterAll(owner));
        assertFalse(personalities.register(owner, "citizens:dynamic", yaml("""
                weight: 3
                combat:
                  range: 10
                """)));
        assertFalse(personalities.contains("citizens:dynamic"));
    }

    @Test
    void bundledConfigEnablesRulesAndCustomizesProfiles() throws Exception {
        URL resource = SurvivalRulesTest.class.getResource("/config.yml");
        assertNotNull(resource);
        ConfigurationNode root = YamlConfigurationLoader.builder().url(resource).build().load();
        Personalities personalities = new Personalities(root, true);
        Combat globalCombat = new Combat(true, true, true, false, true, true, 0, 8, 25, 15,
                1500, 25);
        Healing globalHealing = new Healing(true, 90, 20, 4, 6, 5000, 4000, 30000);
        assertEquals(globalCombat, personalities.rules().combat());
        assertEquals(globalHealing, personalities.rules().healing());

        Profile quiet = resolve(personalities, "citizens:quiet");
        assertEquals(new Combat(false, true, true, false, true, true, 0, 8, 25, 15, 1500, 25),
                quiet.rules().combat());
        assertEquals(new Healing(true, 80, 20, 4, 6, 5000, 4000, 30000),
                quiet.rules().healing());

        Profile suspicious = resolve(personalities, "citizens:suspicious");
        assertEquals(new Combat(true, true, true, false, true, false, 0, 8, 25, 15, 1500, 40),
                suspicious.rules().combat());
        assertEquals(globalHealing, suspicious.rules().healing());

        for (String id : List.of("citizens:friendly", "citizens:cautious",
                "citizens:talkative", "citizens:gloomy")) {
            Profile profile = resolve(personalities, id);
            assertEquals(globalCombat, profile.rules().combat(), id);
            assertEquals(globalHealing, profile.rules().healing(), id);
        }

        assertFalse(root.node("population").node("mortal").virtual());
        assertTrue(root.node("population").node("mortal").getBoolean(false));
        assertFalse(root.node("population").node("zombieVisible").virtual());
        assertTrue(root.node("population").node("zombieVisible").getBoolean(false));
        assertFalse(root.node("population").node("enabled").virtual());
        assertFalse(root.node("population").node("enabled").getBoolean(true));
        assertFalse(root.node("population").node("survival").node("enabled").virtual());
        assertTrue(root.node("population").node("survival").node("enabled").getBoolean(false));
    }

    private static String profileRule(String body) {
        return "personalities:\n  profiles:\n    \"citizens:bad\":\n      " + body;
    }

    private static Profile resolve(Personalities personalities, String id) {
        Profile profile = personalities.resolve(
                citizen(uuid(1), "Alice").withPersonalityId(id), false);
        assertNotNull(profile, id);
        return profile;
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static UUID uuid(long value) {
        return new UUID(0L, value);
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 0f, 0f, 0, 0f);
    }
}
