package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Personalities.Profile;
import io.github.brov3r.citizens.npc.Personalities.Reaction;
import io.github.brov3r.citizens.npc.Routines.Settings;
import io.github.brov3r.citizens.npc.Routines.Target;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonalitiesTest {

    @Test
    void parsesDefaultsAndFullProfile() throws Exception {
        Personalities empty = new Personalities(null, true);
        assertFalse(empty.contains("citizens:friendly"));
        assertNull(empty.resolve(citizen(uuid(1), "Alice"), true));
        assertTrue(empty.definitions().isEmpty());
        assertThrows(NullPointerException.class, () -> empty.unregisterAll(null));

        Personalities personalities = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:defaults": {}
                    "citizens:friendly":
                      weight: 7
                      dialogue: "citizens:friendly"
                      gait: sneak
                      wanderIntervalSeconds: 12
                      social:
                        radius: 6
                        chance: 0.25
                        cooldownSeconds: 90
                      danger:
                        reaction: flee
                        radius: 5
                        distance: 9
                        cooldownSeconds: 7
                      schedule:
                        - from: "08:00"
                          until: "18:00"
                          steps:
                            - move: [1, 2, 0]
                """), true);
        Profile defaults = personalities.resolve(
                citizen(uuid(1), "Alice").withPersonalityId("citizens:defaults"), true);
        assertEquals(new Profile("citizens:defaults", 0, null, null, 0L, 4, 0.0, 120_000L,
                Reaction.IGNORE, 4, 6, 5_000L, null), defaults);
        Profile friendly = personalities.resolve(
                citizen(uuid(2), "Bob").withPersonalityId("citizens:friendly"), false);
        assertEquals("citizens:friendly", friendly.id());
        assertEquals(7, friendly.weight());
        assertEquals("citizens:friendly", friendly.dialogue());
        assertEquals(Gait.SNEAK, friendly.gait());
        assertEquals(12_000L, friendly.wanderIntervalMillis());
        assertEquals(6, friendly.socialRadius());
        assertEquals(0.25, friendly.socialChance());
        assertEquals(90_000L, friendly.socialCooldownMillis());
        assertEquals(Reaction.FLEE, friendly.reaction());
        assertEquals(5, friendly.dangerRadius());
        assertEquals(9, friendly.fleeDistance());
        assertEquals(7_000L, friendly.dangerCooldownMillis());
        assertNotNull(friendly.schedule());
        assertTrue(personalities.contains("citizens:friendly"));
        assertFalse(personalities.contains("citizens:missing"));
        assertFalse(personalities.contains(null));
    }

    @Test
    void legacyMixedRootWithoutPersonalitiesSectionIsIgnored() throws Exception {
        ConfigurationNode legacy = yaml("""
                dialogue:
                  trees: {}
                autonomy:
                  enabled: false
                  schedules: {}
                population:
                  enabled: false
                  namePrefix: "Wanderer"
                appearance:
                  namePrefix: "NPC_"
                unexpected:
                  value: true
                """);
        Personalities personalities = new Personalities(legacy, true);
        assertTrue(personalities.definitions().isEmpty());
        assertFalse(personalities.contains("citizens:friendly"));
        assertNull(personalities.resolve(citizen(uuid(1), "Alice"), true));

        Personalities direct = new Personalities(yaml("""
                profiles:
                  "citizens:direct": {}
                """), true);
        assertTrue(direct.definitions().isEmpty());

        Personalities mixed = new Personalities(yaml("""
                autonomy:
                  enabled: false
                personalities:
                  profiles:
                    "citizens:friendly": {}
                """), true);
        assertTrue(mixed.contains("citizens:friendly"));
        assertEquals(1, mixed.definitions().size());
    }

    @Test
    void bundledConfigLoadsSixProfilesWithValidBindingsAndDialogues() throws Exception {
        URL resource = PersonalitiesTest.class.getResource("/config.yml");
        assertNotNull(resource);
        ConfigurationNode root = YamlConfigurationLoader.builder().url(resource).build().load();
        Personalities personalities = new Personalities(root, true);
        List<String> expected = List.of("citizens:friendly", "citizens:cautious",
                "citizens:quiet", "citizens:talkative", "citizens:gloomy",
                "citizens:suspicious");
        assertEquals(expected.size(), personalities.definitions().size());
        for (String id : expected) {
            assertTrue(personalities.contains(id), id);
            assertTrue(personalities.definitions().containsKey(id), id);
            Profile profile = personalities.resolve(
                    citizen(uuid(1), "Unassigned").withPersonalityId(id), false);
            assertNotNull(profile, id);
            assertEquals(id, profile.id());
            assertNotNull(profile.dialogue(), id);
            assertEquals(id, profile.dialogue());
            assertNotNull(profile.gait(), id);
            ConfigurationNode tree = root.node("dialogue", "trees", profile.dialogue());
            assertFalse(tree.virtual() || tree.isNull(), id);
            assertTrue(tree.isMap(), id);
            assertTrue(tree.node("start").isMap(), id);
        }
        ConfigurationNode bindings = root.node("personalities", "bindings");
        assertTrue(bindings.isMap());
        for (Map.Entry<Object, ? extends ConfigurationNode> entry
                : bindings.childrenMap().entrySet()) {
            String target = entry.getValue().getString();
            assertNotNull(target);
            assertTrue(Citizen.validPersonalityId(target), String.valueOf(entry.getKey()));
            assertTrue(personalities.contains(target), String.valueOf(entry.getKey()));
        }
    }

    @Test
    void yamlAndJavaRegistrationProduceEqualProfiles() throws Exception {
        Personalities fromYaml = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:quiet":
                      weight: 4
                      dialogue: "citizens:quiet"
                      gait: auto
                      wanderIntervalSeconds: 9
                      social:
                        radius: 2
                        chance: 0.5
                        cooldownSeconds: 1
                      danger:
                        reaction: pause
                        radius: 8
                        distance: 3
                        cooldownSeconds: 3600
                      schedule:
                        - from: "10:00"
                          until: "10:00"
                          priority: 2
                          loop: false
                          steps:
                            - wait: 5
                """), true);
        ConfigurationNode definition = yaml("""
                weight: 4
                dialogue: "citizens:quiet"
                gait: auto
                wanderIntervalSeconds: 9
                social:
                  radius: 2
                  chance: 0.5
                  cooldownSeconds: 1
                danger:
                  reaction: pause
                  radius: 8
                  distance: 3
                  cooldownSeconds: 3600
                schedule:
                  - from: "10:00"
                    until: "10:00"
                    priority: 2
                    loop: false
                    steps:
                      - wait: 5
                """);
        Personalities fromJava = new Personalities(null, true);
        assertTrue(fromJava.register(new Object(), "citizens:quiet", definition));

        Citizen npc = citizen(uuid(1), "Alice").withPersonalityId("citizens:quiet");
        Profile yamlProfile = fromYaml.resolve(npc, false);
        Profile javaProfile = fromJava.resolve(npc, false);
        assertNotNull(yamlProfile);
        assertNotNull(javaProfile);
        assertNotNull(yamlProfile.schedule());
        assertEquals(yamlProfile, javaProfile);
    }

    @Test
    void bindingsAndExplicitSelectionTakePrecedence() throws Exception {
        ConfigurationNode root = yaml("""
                personalities:
                  bindings:
                    "ALICE": "citizens:quiet"
                    "00000000-0000-0000-0000-0000000000aa": "citizens:talkative"
                    "Missing": "citizens:absent"
                  profiles:
                    "citizens:friendly":
                      weight: 1
                      dialogue: "citizens:friendly"
                    "citizens:quiet":
                      weight: 1
                      dialogue: "citizens:quiet"
                    "citizens:talkative":
                      weight: 1
                      dialogue: "citizens:talkative"
                """);
        Personalities personalities = new Personalities(root, false);
        Citizen alice = citizen(uuid(1), "Alice");
        Profile byName = personalities.resolve(alice, false);
        assertNotNull(byName);
        assertEquals("citizens:quiet", byName.id());
        assertEquals("citizens:quiet", personalities.resolve(alice, true).id());

        UUID boundId = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
        Citizen boundByUuid = citizen(boundId, "Alice");
        assertEquals("citizens:talkative", personalities.resolve(boundByUuid, false).id());
        Citizen explicit = boundByUuid.withPersonalityId("citizens:friendly");
        assertEquals("citizens:friendly", personalities.resolve(explicit, false).id());

        assertNull(personalities.resolve(
                alice.withPersonalityId("citizens:absent"), true));
        assertNull(personalities.resolve(citizen(uuid(3), "Missing"), true));
        assertNull(personalities.resolve(null, false));
        assertNull(personalities.resolve(null, true));

        Citizen carol = citizen(uuid(2), "Carol");
        assertNull(personalities.resolve(carol, false));
        Profile weighted = personalities.resolve(carol, true);
        assertNotNull(weighted);
        assertEquals(weighted, personalities.resolve(carol, true));
    }

    @Test
    void weightedSelectionSkipsZeroWeightsAndUsesCanonicalOrder() throws Exception {
        Personalities forward = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:a":
                      weight: 0
                    "citizens:b":
                      weight: 1
                    "citizens:c":
                      weight: 3
                """), true);
        Personalities reversed = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:c":
                      weight: 3
                    "citizens:b":
                      weight: 1
                    "citizens:a":
                      weight: 0
                """), true);
        boolean sawB = false;
        boolean sawC = false;
        for (long index = 1; index <= 200; index++) {
            Citizen npc = citizen(new UUID(0L, index), "Npc");
            Profile first = forward.resolve(npc, true);
            Profile second = reversed.resolve(npc, true);
            assertNotNull(first);
            assertEquals(first, second);
            assertNotEquals("citizens:a", first.id());
            assertEquals(first, forward.resolve(npc, true));
            sawB |= "citizens:b".equals(first.id());
            sawC |= "citizens:c".equals(first.id());
        }
        assertTrue(sawB);
        assertTrue(sawC);

        Personalities zero = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:a":
                      weight: 0
                    "citizens:b": {}
                """), true);
        assertNull(zero.resolve(citizen(uuid(9), "Dana"), true));
    }

    @Test
    void malformedConfigurationIsRejected() throws Exception {
        List<String> invalid = List.of(
                "personalities: broken",
                "personalities:\n  extra: 1",
                "personalities:\n  profiles: []",
                "personalities:\n  profiles:\n    \"Invalid\": {}",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      unknown: 1",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      weight: -1",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      weight: 10001",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      weight: \"1\"",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      weight: 1.5",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      dialogue: 5",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      dialogue: friendly",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      gait: jump",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      gait: true",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      wanderIntervalSeconds: -1",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      wanderIntervalSeconds: 3601",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social: []",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        extra: 1",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        radius: 0",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        radius: 9",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        chance: \"0.5\"",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        chance: 1.1",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        chance: .nan",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        cooldownSeconds: 0",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      social:\n        cooldownSeconds: 86401",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger: broken",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        extra: 1",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        reaction: run",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        radius: 0",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        distance: 2",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        distance: 21",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        cooldownSeconds: 0",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      danger:\n        cooldownSeconds: 3601",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      schedule: broken",
                "personalities:\n  profiles:\n    \"citizens:bad\":\n      schedule: []",
                "personalities:\n  bindings: []",
                "personalities:\n  bindings:\n    \"bad name!\": \"citizens:bad\"",
                "personalities:\n  bindings:\n    Alice: friendly",
                "personalities:\n  bindings:\n    Alice: 5",
                "personalities:\n  bindings:\n    Alice: \"citizens:bad\"\n"
                        + "    alice: \"citizens:other\"",
                "personalities:\n  bindings:\n"
                        + "    \"00000000-0000-0000-0000-0000000000aa\": \"citizens:bad\"\n"
                        + "    \"00000000-0000-0000-0000-0000000000AA\": \"citizens:other\"");
        for (String text : invalid) {
            ConfigurationNode root = yaml(text);
            assertThrows(IllegalArgumentException.class,
                    () -> new Personalities(root, true), text);
        }

        ConfigurationNode ignored = yaml("""
                personalities:
                  bindings:
                    Alice: "citizens:quiet"
                  profiles:
                    "citizens:quiet":
                      dialogue: "citizens:quiet"
                      schedule: broken
                """);
        Personalities manual = new Personalities(ignored, false);
        Profile quiet = manual.resolve(citizen(uuid(1), "Alice"), false);
        assertNotNull(quiet);
        assertEquals("citizens:quiet", quiet.dialogue());
        assertNull(quiet.schedule());
        assertThrows(IllegalArgumentException.class,
                () -> new Personalities(ignored, true));
    }

    @Test
    void registrationLifecycleEnforcesOwnershipAndCopyIsolation() throws Exception {
        ConfigurationNode root = yaml("""
                personalities:
                  profiles:
                    "citizens:yaml":
                      weight: 2
                      dialogue: "citizens:yaml"
                """);
        Personalities personalities = new Personalities(root, true);
        root.node("personalities", "profiles", "citizens:yaml", "weight").raw(77);
        Citizen yamlNpc = citizen(uuid(1), "Alice")
                .withPersonalityId("citizens:yaml");
        assertEquals(2, personalities.resolve(yamlNpc, false).weight());
        assertEquals(2, personalities.definitions().get("citizens:yaml")
                .node("weight").getInt());

        ConfigurationNode definition = yaml("""
                weight: 5
                dialogue: "citizens:friendly"
                social:
                  radius: 6
                """);
        Object owner = new Object();
        Object other = new Object();
        assertTrue(personalities.register(owner, "citizens:java", definition));
        assertTrue(personalities.contains("citizens:java"));
        Citizen javaNpc = citizen(uuid(2), "Bob")
                .withPersonalityId("citizens:java");
        Profile registered = personalities.resolve(javaNpc, false);
        assertEquals(5, registered.weight());
        assertEquals("citizens:friendly", registered.dialogue());
        assertEquals(6, registered.socialRadius());

        definition.node("weight").raw(99);
        definition.node("dialogue").raw("citizens:changed");
        assertEquals(5, personalities.resolve(javaNpc, false).weight());
        assertEquals("citizens:friendly",
                personalities.resolve(javaNpc, false).dialogue());

        Map<String, ConfigurationNode> definitions = personalities.definitions();
        assertEquals(5, definitions.get("citizens:java").node("weight").getInt());
        ConfigurationNode detached = definitions.get("citizens:java");
        detached.node("weight").raw(42);
        detached.node("social", "radius").raw(1);
        assertEquals(5, personalities.definitions().get("citizens:java")
                .node("weight").getInt());
        assertEquals(6, personalities.definitions().get("citizens:java")
                .node("social", "radius").getInt());
        assertThrows(UnsupportedOperationException.class,
                () -> definitions.put("citizens:x", definition));

        assertTrue(personalities.register(owner, "citizens:java", yaml("weight: 8\n")));
        assertEquals(8, personalities.resolve(javaNpc, false).weight());
        assertFalse(personalities.register(other, "citizens:java", yaml("weight: 3\n")));
        assertEquals(8, personalities.resolve(javaNpc, false).weight());
        assertFalse(personalities.register(other, "citizens:yaml", yaml("weight: 4\n")));
        assertEquals(2, personalities.resolve(yamlNpc, false).weight());
        assertFalse(personalities.register(owner, "citizens:java", yaml("weight: -1\n")));
        assertEquals(8, personalities.resolve(javaNpc, false).weight());
        assertFalse(personalities.register(owner, "Bad", yaml("weight: 1\n")));
        assertFalse(personalities.register(owner, "citizens:null", null));
        assertFalse(personalities.contains("citizens:null"));
        assertFalse(personalities.register(null, "citizens:null", yaml("weight: 1\n")));

        assertEquals(0, personalities.unregisterAll(other));
        assertEquals(2, personalities.definitions().size());
        assertEquals(1, personalities.unregisterAll(owner));
        assertFalse(personalities.contains("citizens:java"));
        assertTrue(personalities.contains("citizens:yaml"));
        assertNull(personalities.resolve(javaNpc, true));
        assertEquals(0, personalities.unregisterAll(owner));
        assertTrue(personalities.register(owner, "citizens:java", yaml("weight: 1\n")));
        assertTrue(personalities.contains("citizens:java"));
    }

    @Test
    void fallbackScheduleNeverOverridesPersonalScheduleOrWait() throws Exception {
        Personalities personalities = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:walker":
                      schedule:
                        - steps:
                            - move: [3, 4, 0]
                """), true);
        Profile walker = personalities.resolve(
                citizen(uuid(9), "Fallback").withPersonalityId("citizens:walker"), false);
        assertNotNull(walker);
        Routines.Schedule fallback = walker.schedule();
        assertNotNull(fallback);

        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 10
                  schedules:
                    Alice:
                      - from: "08:00"
                        until: "10:00"
                        loop: false
                        steps:
                          - wait: 30
                          - move: [1, 1, 0]
                    Bob:
                      - from: "08:00"
                        until: "10:00"
                        steps:
                          - move: [2, 2, 0]
                """), new RoutineRegistry());
        Citizen alice = citizen(uuid(1), "Alice");
        Citizen bob = citizen(uuid(2), "Bob");
        Citizen carol = citizen(uuid(3), "Carol");
        Citizen dave = citizen(uuid(4), "Dave");
        assertTrue(routines.hasSchedule(alice));
        assertTrue(routines.hasSchedule(bob));
        assertFalse(routines.hasSchedule(carol));
        assertFalse(routines.hasSchedule(null));

        long now = 60_000L;
        assertNull(routines.decide(alice, 9 * 60, now, true, fallback));
        assertNull(routines.decide(alice, 12 * 60, now + 500L, true, fallback));
        assertEquals(new Target(2, 2), routines.decide(bob, 9 * 60, now, true, fallback));

        assertNull(routines.decide(carol, 12 * 60, now));
        assertEquals(new Target(3, 4), routines.decide(carol, 12 * 60, now, true, fallback));
        assertNull(routines.decide(dave, 12 * 60, now, true, null));
    }

    @Test
    void populationOnlyRoutinesShareLimitsWithoutPersonalSchedules() throws Exception {
        Personalities personalities = new Personalities(yaml("""
                personalities:
                  profiles:
                    "citizens:roam":
                      schedule:
                        - steps:
                            - move: [4, 5, 0]
                """), true);
        Profile roam = personalities.resolve(
                citizen(uuid(9), "Roam").withPersonalityId("citizens:roam"), false);
        assertNotNull(roam);
        Routines.Schedule schedule = roam.schedule();
        assertNotNull(schedule);

        Settings settings = new Settings(false, 5, 3, 1, 250L, 7);
        Routines routines = new Routines(new RoutineRegistry(), settings);
        assertTrue(routines.enabled());
        assertEquals(5, routines.radius());
        assertEquals(3, routines.decisions());
        assertEquals(1, routines.maxPaths());
        assertEquals(250L, routines.intervalMillis());
        assertEquals(7, routines.pauseSeconds());

        Citizen alice = citizen(uuid(1), "Alice");
        Citizen bob = citizen(uuid(2), "Bob");
        assertFalse(routines.hasSchedule(alice));
        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertNull(routines.decide(alice, 12 * 60, 60_000L, true, null));
        assertEquals(new Target(4, 5),
                routines.decide(alice, 12 * 60, 60_000L, true, schedule));
        assertNull(routines.decide(bob, 12 * 60, 60_000L, true, schedule));
        routines.finished(alice.id(), true, 60_500L);
        assertEquals(new Target(4, 5),
                routines.decide(bob, 12 * 60, 60_500L, true, schedule));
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
