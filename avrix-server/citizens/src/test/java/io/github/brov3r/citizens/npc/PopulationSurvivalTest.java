package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PopulationSurvivalTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void legacyDefaultsAndMalformedFlagsRemainImmortalAndZombieHidden() {
        CommentedConfigurationNode empty = CommentedConfigurationNode.root();
        Wanderers.Settings defaults = Wanderers.loadSettings(empty);
        assertFalse(defaults.mortal());
        assertFalse(defaults.zombieVisible());

        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("population").node("mortal").raw("true");
        root.node("population").node("zombieVisible").raw(1);
        Wanderers.Settings malformed = Wanderers.loadSettings(root);
        assertFalse(malformed.mortal());
        assertFalse(malformed.zombieVisible());

        root.node("population").node("mortal").raw(true);
        root.node("population").node("zombieVisible").raw(true);
        Wanderers.Settings optIn = Wanderers.loadSettings(root);
        assertTrue(optIn.mortal());
        assertTrue(optIn.zombieVisible());
    }

    @Test
    void temporaryMortalityOptInRequiresEnabledPopulationAndStrictBoolean() throws Exception {
        Autonomy legacy = Autonomy.create(yaml("""
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(legacy);
        assertFalse(legacy.temporaryMortalityAllowed());

        Autonomy malformed = Autonomy.create(yaml("""
                population:
                  enabled: true
                  mortal: "true"
                  zombieVisible: 1
                """), new RoutineRegistry());
        assertNotNull(malformed);
        assertFalse(malformed.temporaryMortalityAllowed());

        Autonomy disabled = Autonomy.create(yaml("""
                population:
                  enabled: false
                  mortal: true
                """), new RoutineRegistry());
        assertNull(disabled);

        Autonomy optIn = Autonomy.create(yaml("""
                population:
                  enabled: true
                  mortal: true
                  zombieVisible: true
                """), new RoutineRegistry());
        assertNotNull(optIn);
        assertTrue(optIn.populationEnabled());
        assertTrue(optIn.temporaryMortalityAllowed());
    }

    @Test
    void legacyTemporaryGroupStaysImmortalAndRejectsMortalityApi() throws Exception {
        Path file = directory.resolve("legacy-population.db");
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                """);
        UUID mortalId = UUID.fromString("00000000-0000-0000-0000-000000000601");
        Citizen mortal = new Citizen(mortalId, "WandererMortal", false, List.of(), "",
                5.5f, 6.5f, 0, 0f, Gait.WALK, false, true, 100, List.of());
        UUID legacyId = UUID.fromString("00000000-0000-0000-0000-000000000602");
        Citizen legacy = new Citizen(legacyId, "Wanderer1", false, List.of(), "",
                5.5f, 6.5f, 0, 0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "LegacyPopulationWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), id -> false);

            service.insertTemporaryGroup(List.of(mortal), 1_000L);
            assertNull(service.find("WandererMortal"));

            service.insertTemporaryGroup(List.of(legacy), 1_000L);
            Citizen inserted = service.find("Wanderer1");
            assertNotNull(inserted);
            assertEquals(legacyId, inserted.id());
            assertFalse(inserted.mortal());
            assertFalse(inserted.zombieVisible());
            assertFalse(service.setMortal(legacyId, true));
            assertFalse(service.find("Wanderer1").mortal());
            assertTrue(service.info("Wanderer1").contains("mortal=false"));
            assertTrue(service.info("Wanderer1").contains("zombies=false"));

            long now = System.nanoTime() / 1_000_000L;
            service.damage(legacyId, CombatMemory.Source.PLAYER, (short) 3, 5.5f, 6.5f, 0,
                    now, false);
            service.damage(legacyId, CombatMemory.Source.ZOMBIE, (short) 4, 5.5f, 6.5f, 0,
                    now + 300, false);
            Citizen stillAlive = service.find("Wanderer1");
            assertNotNull(stillAlive);
            assertEquals(100, stillAlive.health());

            service.close();
            assertTrue(await(store.load()).isEmpty());
        }
    }

    @Test
    void optInTemporaryGroupAllowsMortalVisibilityAndApiEnableWithoutPersistence()
            throws Exception {
        Path file = directory.resolve("opt-in-population.db");
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                  mortal: true
                  zombieVisible: true
                """);
        UUID mortalId = UUID.fromString("00000000-0000-0000-0000-000000000603");
        Citizen mortal = new Citizen(mortalId, "Wanderer1", false, List.of(), "",
                5.5f, 6.5f, 0, 0f, Gait.WALK, true, true, 100, List.of());
        UUID apiId = UUID.fromString("00000000-0000-0000-0000-000000000604");
        Citizen api = new Citizen(apiId, "Wanderer2", false, List.of(), "",
                7.5f, 8.5f, 0, 0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "OptInPopulationWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), id -> false);

            service.insertTemporaryGroup(List.of(mortal, api), 1_000L);
            Citizen inserted = service.find("Wanderer1");
            assertNotNull(inserted);
            assertEquals(mortalId, inserted.id());
            assertTrue(inserted.mortal());
            assertTrue(inserted.zombieVisible());
            assertTrue(service.info("Wanderer1").contains("mortal=true"));
            assertTrue(service.info("Wanderer1").contains("zombies=true"));

            Citizen apiInserted = service.find("Wanderer2");
            assertNotNull(apiInserted);
            assertFalse(apiInserted.mortal());
            assertTrue(service.setMortal(apiId, true));
            assertTrue(service.find("Wanderer2").mortal());
            assertTrue(service.info("Wanderer2").contains("mortal=true"));

            service.close();
            assertTrue(await(store.load()).isEmpty());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "OptInPopulationWorld", 1);
            assertTrue(await(store.load()).isEmpty());
        }
    }

    @Test
    void mortalTemporaryNpcTakesDamageAndDiesOnceWithoutPersistenceOrCorpse() throws Exception {
        Path file = directory.resolve("temporary-death.db");
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                  mortal: true
                """);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000605");
        Citizen mortal = new Citizen(id, "Wanderer1", false, List.of(), "",
                5.5f, 6.5f, 0, 0f, Gait.WALK, false, true, 100, List.of());
        EventRecorder recorder = new EventRecorder();
        EventManager.register(recorder);
        try {
            try (SqliteDatabase database = SqliteDatabase.open(file)) {
                CitizenStore store = new CitizenStore(database, "TemporaryDeathWorld", 1);
                assertTrue(await(store.load()).isEmpty());
                CitizenService service = new CitizenService(store, await(store.load()), root,
                        new RoutineRegistry(), citizenId -> false);
                List<Citizen> corpses = new ArrayList<>();
                service.setCorpseSink(corpses::add);
                service.insertTemporaryGroup(List.of(mortal), 1_000L);
                assertNotNull(service.find("Wanderer1"));

                long now = System.nanoTime() / 1_000_000L;
                service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 5.5f, 6.5f, 0,
                        now, false);
                assertEquals(75, service.find("Wanderer1").health());
                assertEquals(1, recorder.damaged.size());
                assertEquals(75, recorder.damaged.get(0).health());
                assertTrue(recorder.died.isEmpty());
                assertTrue(recorder.removed.isEmpty());

                service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 5.5f, 6.5f, 0,
                        now + 10, false);
                assertEquals(75, service.find("Wanderer1").health());
                assertEquals(1, recorder.damaged.size());
                assertTrue(recorder.died.isEmpty());

                service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 5.5f, 6.5f, 0,
                        now + 300, false);
                service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 5.5f, 6.5f, 0,
                        now + 600, false);
                assertEquals(25, service.find("Wanderer1").health());
                assertEquals(3, recorder.damaged.size());
                assertTrue(recorder.died.isEmpty());

                service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 5.5f, 6.5f, 0,
                        now + 900, false);
                assertNull(service.find("Wanderer1"));
                assertNull(service.get(id));
                assertEquals(3, recorder.damaged.size());
                assertEquals(1, recorder.died.size());
                Citizen died = recorder.died.get(0);
                assertEquals(id, died.id());
                assertEquals("Wanderer1", died.name());
                assertEquals(25, died.health());
                assertTrue(recorder.removed.isEmpty());
                assertTrue(corpses.isEmpty());
                assertEquals(0, service.pollCorpses(now + 1_000));
                assertTrue(corpses.isEmpty());

                service.damage(id, CombatMemory.Source.PLAYER, (short) 8, 5.5f, 6.5f, 0,
                        now + 1_200, false);
                assertEquals(1, recorder.died.size());
                assertTrue(recorder.removed.isEmpty());
                assertTrue(await(store.load()).isEmpty());
                service.close();
                assertTrue(await(store.load()).isEmpty());
            }

            try (SqliteDatabase database = SqliteDatabase.open(file)) {
                CitizenStore store = new CitizenStore(database, "TemporaryDeathWorld", 1);
                assertTrue(await(store.load()).isEmpty());
            }
        } finally {
            EventManager.unregister(recorder);
        }
    }

    @Test
    void gearUsesCombatGatesAndOnlyFirearmsGetABackup() throws Exception {
        ConfigurationNode root = yaml("combat: {enabled: true}");
        CombatGear gear = CombatGear.load(root);
        assertEquals(5, gear.deathConditionPercent());
        assertEquals("Base.Pistol", gear.weapon(29));
        assertEquals(List.of("Base.Hammer"), CombatGear.backup(gear.weapon(29)));
        assertEquals("Base.BaseballBat", gear.weapon(30));
        assertTrue(CombatGear.backup(gear.weapon(30)).isEmpty());
        root.node("combat", "ranged").raw(false);
        root.node("combatGear", "firearmPercent").raw(100);
        root.node("combatGear", "deathConditionPercent").raw(0);
        assertEquals("Base.Hammer", CombatGear.load(root).weapon(1));
        assertEquals(0, CombatGear.load(root).deathConditionPercent());
        root.node("combat", "enabled").raw(false);
        assertEquals("", CombatGear.load(root).weapon(0));
    }

    @Test
    void armedTemporaryDeathDropsOneLoadoutWithoutWritingACitizenRow() throws Exception {
        ConfigurationNode root = yaml("population: {enabled: true, mortal: true}");
        UUID id = UUID.randomUUID();
        Citizen npc = new Citizen(id, "Scout", false, List.of(), "Base.Pistol",
                5.5f, 6.5f, 0, 0f, Gait.WALK, true, true, 10, List.of("Base.Hammer"));
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("armed.db"))) {
            CitizenStore store = new CitizenStore(database, "Armed", 1);
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), citizenId -> false);
            List<Citizen> dropped = new ArrayList<>();
            service.setCorpseSink(dropped::add);
            service.insertTemporaryGroup(List.of(npc), 1_000L);
            long now = System.nanoTime() / 1_000_000L;
            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 5.5f, 6.5f, 0, now, false);
            assertNull(service.get(id));
            assertEquals(1, service.pollCorpses(now + 2_000L));
            assertEquals(0, service.pollCorpses(now + 3_000L));
            assertEquals(List.of(npc), dropped);
            service.close();
            assertTrue(await(store.load()).isEmpty());
        }
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static final class EventRecorder {
        private final List<Citizen> removed = new ArrayList<>();
        private final List<Citizen> damaged = new ArrayList<>();
        private final List<Citizen> died = new ArrayList<>();

        @SubscribeEvent(CitizensEvents.REMOVED)
        private void onRemoved(Citizen citizen) {
            removed.add(citizen);
        }

        @SubscribeEvent(CitizensEvents.DAMAGED)
        private void onDamaged(Citizen citizen) {
            damaged.add(citizen);
        }

        @SubscribeEvent(CitizensEvents.DIED)
        private void onDied(Citizen citizen) {
            died.add(citizen);
        }
    }
}
