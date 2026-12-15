package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.api.ActivityTarget;
import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.npc.Routines.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivitiesTest {

    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void defaultsAndRealOptInFlagsFollowCategories() throws Exception {
        Activities defaults = new Activities(null);
        for (CitizenActivity activity : CitizenActivity.values()) {
            assertFalse(defaults.real(activity), activity.name());
            long duration = defaults.duration(activity);
            assertTrue(duration >= 250L && duration <= 600_000L, activity.name());
        }
        assertFalse(defaults.real(null));
        assertEquals(0L, defaults.duration(null));
        assertEquals(1000L, defaults.duration(CitizenActivity.WAVE));
        assertEquals(500L, defaults.duration(CitizenActivity.NOD));
        assertEquals(4000L, defaults.duration(CitizenActivity.BANDAGE));
        assertEquals(1000L, defaults.duration(CitizenActivity.STOP_GESTURE));
        assertEquals(1000L, defaults.duration(CitizenActivity.SHOUT));

        Activities legacy = new Activities(yaml("""
                dialogue: {}
                survival:
                  zombieDamage: 10
                """));
        assertFalse(legacy.real(CitizenActivity.LOOT));

        Activities consumption = new Activities(yaml("""
                activities:
                  allowConsumption: true
                """));
        assertTrue(consumption.real(CitizenActivity.EAT));
        assertTrue(consumption.real(CitizenActivity.DRINK));
        assertTrue(consumption.real(CitizenActivity.WASH));
        assertFalse(consumption.real(CitizenActivity.LOOT));
        assertFalse(consumption.real(CitizenActivity.OPEN_DOOR));
        assertFalse(consumption.real(CitizenActivity.BANDAGE));

        Activities loot = new Activities(yaml("""
                activities:
                  allowLoot: true
                """));
        assertTrue(loot.real(CitizenActivity.LOOT));
        assertFalse(loot.real(CitizenActivity.EAT));
        assertFalse(loot.real(CitizenActivity.CLOSE_DOOR));

        Activities doors = new Activities(yaml("""
                activities:
                  allowDoors: true
                """));
        assertTrue(doors.real(CitizenActivity.OPEN_DOOR));
        assertTrue(doors.real(CitizenActivity.CLOSE_DOOR));
        assertFalse(doors.real(CitizenActivity.DRINK));
        assertFalse(doors.real(CitizenActivity.SHOUT));

        Activities configured = new Activities(yaml("""
                activities:
                  allowConsumption: true
                  allowLoot: true
                  allowDoors: true
                  durationsMillis:
                    wave: 400
                    loot: 600000
                    bandage: 250
                  lootTypes:
                    - "Base.Apple"
                    - "Base.Banana"
                  actions:
                    "ext:loot_crate":
                      activity: loot
                      durationMillis: 1000
                      real: true
                      target: [10, 20, 0, 3, 2, -5]
                    "ext:wave_fast":
                      activity: wave
                      durationMillis: 250
                """));
        assertEquals(400L, configured.duration(CitizenActivity.WAVE));
        assertEquals(600_000L, configured.duration(CitizenActivity.LOOT));
        assertEquals(250L, configured.duration(CitizenActivity.BANDAGE));
        assertEquals(500L, configured.duration(CitizenActivity.NOD));
    }

    @Test
    void invalidActivityConfigurationIsRejected() throws Exception {
        List<String> invalid = List.of(
                "activities: broken",
                "activities:\n  unknown: true",
                "activities:\n  allowLoot: \"true\"",
                "activities:\n  allowDoors: 1",
                "activities:\n  durationsMillis: []",
                "activities:\n  durationsMillis:\n    WAVE: 1000",
                "activities:\n  durationsMillis:\n    dance: 1000",
                "activities:\n  durationsMillis:\n    wave: 249",
                "activities:\n  durationsMillis:\n    wave: 600001",
                "activities:\n  durationsMillis:\n    wave: 1000.5",
                "activities:\n  durationsMillis:\n    wave: \"1000\"",
                "activities:\n  lootTypes: Base.Apple",
                "activities:\n  lootTypes:\n    - 5",
                "activities:\n  actions: []",
                "activities:\n  actions:\n    bad:\n      activity: wave",
                "activities:\n  actions:\n    \"ext:bad\": []",
                "activities:\n  actions:\n    \"ext:bad\":\n      unknown: 1",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: dance",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: 5",
                "activities:\n  actions:\n    \"ext:bad\":\n      durationMillis: 1000",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: wave\n"
                        + "      durationMillis: 249",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: wave\n"
                        + "      durationMillis: 600001",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: wave\n"
                        + "      real: \"true\"",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      real: true",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      target: 5",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      target: [1, 2]",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      target: [1, 2, 3, 4, 5, 6, 7]",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      target: [1, 2, 3, 1.5]",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      target: [1, 2, 3, -2]",
                "activities:\n  actions:\n    \"ext:bad\":\n      activity: loot\n"
                        + "      target: [1, 2, 3, -1, -2]");
        for (String text : invalid) {
            ConfigurationNode root = yaml(text);
            assertThrows(IllegalArgumentException.class, () -> new Activities(root), text);
        }

        ActivityTarget target = new ActivityTarget(1, 2, 3, -1, -1, -42);
        assertEquals(-42, target.itemId());
        assertThrows(IllegalArgumentException.class,
                () -> new ActivityTarget(1, 2, 3, -2, -1, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new ActivityTarget(1, 2, 3, -1, -2, -1));
    }

    @Test
    void registryOwnershipAndFailureCleanupWork() throws Exception {
        Path file = directory.resolve("activities.db");
        Citizen alice = citizen(uuid(1), "Alice");
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ActivitiesWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            try {
                RoutineRegistry registry = new RoutineRegistry();
                Activities activities = new Activities(yaml("""
                        activities:
                          allowConsumption: true
                          actions:
                            "ext:wave":
                              activity: wave
                              durationMillis: 500
                            "ext:bandage_emote":
                              activity: bandage
                        """));
                activities.register(registry, service);
                Object other = new Object();
                for (String id : List.of("citizens:wave", "citizens:bandage",
                        "citizens:stop_gesture", "citizens:shout", "ext:wave",
                        "ext:bandage_emote")) {
                    assertThrows(IllegalStateException.class,
                            () -> registry.registerAction(other, id, npc -> true), id);
                }
                assertFalse(registry.execute("citizens:wave", alice));
                registry.registerAction(other, "citizens:open_door", npc -> true);
                registry.unregisterAll(other);
                registry.unregisterAll(activities);
                registry.registerAction(other, "citizens:wave", npc -> true);
                registry.registerAction(other, "ext:wave", npc -> true);
                registry.unregisterAll(other);

                RoutineRegistry failingRegistry = new RoutineRegistry();
                Object existingOwner = new Object();
                failingRegistry.registerAction(existingOwner, "citizens:clap", npc -> true);
                Activities failing = new Activities(yaml("""
                        activities:
                          allowLoot: true
                          actions:
                            "ext:loot":
                              activity: loot
                        """));
                assertThrows(IllegalStateException.class,
                        () -> failing.register(failingRegistry, service));
                assertThrows(IllegalStateException.class,
                        () -> failingRegistry.registerAction(other, "citizens:clap",
                                npc -> true));
                failingRegistry.registerAction(other, "citizens:wave", npc -> true);
                failingRegistry.registerAction(other, "citizens:nod", npc -> true);
                failingRegistry.unregisterAll(other);
                assertTrue(failingRegistry.execute("citizens:clap", alice));
            } finally {
                service.close();
            }
        }
    }

    @Test
    void approachStepParsesAndEmitsApproachTarget() throws Exception {
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - approach: [4, 5, 0]
                          - move: [6, 7, 0]
                          - approach: [8, 9, 0]
                """), new RoutineRegistry());
        Citizen alice = citizen(uuid(1), "Alice");
        long now = 60_000L;
        Target first = routines.decide(alice, 12 * 60, now);
        assertNotNull(first);
        assertEquals(new Target(4, 5, true), first);
        assertTrue(first.approach());
        routines.finished(alice.id(), true, now + 500L);
        Target second = routines.decide(alice, 12 * 60, now + 500L);
        assertNotNull(second);
        assertEquals(new Target(6, 7, false), second);
        assertFalse(second.approach());
        assertEquals(new Target(6, 7), second);
        routines.finished(alice.id(), true, now + 1_000L);
        Target third = routines.decide(alice, 12 * 60, now + 1_000L);
        assertEquals(new Target(8, 9, true), third);
    }

    @Test
    void invalidApproachStepsAreRejected() throws Exception {
        List<String> invalid = List.of(
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: [1, 2]",
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: [1, 2, 3, 4]",
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: [1.5, 2, 3]",
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: [1, 2, 3]\n"
                        + "            move: [1, 2, 3]",
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: [1, 2, 3]\n"
                        + "            wait: 1",
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: \"bad\"",
                "autonomy:\n  schedules:\n    Alice:\n      - steps:\n"
                        + "          - approach: [1, 2, 3]\n"
                        + "            extra: true");
        for (String text : invalid) {
            ConfigurationNode root = yaml(text);
            assertThrows(IllegalArgumentException.class,
                    () -> new Routines(root, new RoutineRegistry()), text);
        }
    }

    @Test
    void bundledConfigDocumentsActivitiesMemoryFollowAndSurvival() throws Exception {
        URL resource = ActivitiesTest.class.getResource("/config.yml");
        assertNotNull(resource);
        ConfigurationNode root = YamlConfigurationLoader.builder().url(resource).build().load();
        Activities activities = new Activities(root);
        assertFalse(activities.real(CitizenActivity.EAT));
        assertFalse(activities.real(CitizenActivity.LOOT));
        assertFalse(activities.real(CitizenActivity.OPEN_DOOR));
        assertFalse(activities.real(CitizenActivity.BANDAGE));
        assertEquals(1000L, activities.duration(CitizenActivity.WAVE));
        assertEquals(4000L, activities.duration(CitizenActivity.BANDAGE));
        assertEquals(1000L, activities.duration(CitizenActivity.STOP_GESTURE));
        assertEquals(1000L, activities.duration(CitizenActivity.SHOUT));
        List<String> lootTypes = new ArrayList<>();
        for (ConfigurationNode entry : root.node("activities", "lootTypes").childrenList()) {
            lootTypes.add(entry.getString());
        }
        assertEquals(List.of("Base.Apple", "Base.Banana", "Base.Bandage", "Base.Soap2"),
                lootTypes);
        assertTrue(root.node("memory", "enabled").getBoolean());
        assertEquals(128, root.node("memory", "maxFactsPerCitizen").getInt());
        assertTrue(root.node("follow", "enabled").getBoolean());
        assertEquals(35, root.node("follow", "maxDistance").getInt());
        assertEquals(500, root.node("follow", "intervalMillis").getInt());
        assertEquals(16, root.node("follow", "maxFollowers").getInt());
        assertEquals(2, root.node("follow", "distance").getInt());
        assertEquals(10, root.node("survival", "zombieDamage").getInt());
        assertEquals(13, root.node("survival", "playerDamage").getInt());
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

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
