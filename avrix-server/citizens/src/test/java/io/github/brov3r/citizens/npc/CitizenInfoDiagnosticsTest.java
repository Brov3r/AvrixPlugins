package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenInfoDiagnosticsTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void legacyConfigReportsDisabledHealingAndNonePersonality() throws Exception {
        Path file = directory.resolve("legacy-info.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000701");
        Citizen alice = new Citizen(id, "Alice", false, List.of(), "",
                1.0f, 2.0f, 0, 0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "LegacyInfoWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            String info = service.info("Alice");
            assertTrue(info.contains("status=dormant"));
            assertTrue(info.contains("reaction=IDLE"));
            assertTrue(info.contains("source=none"));
            assertTrue(info.contains("personality=none"));
            assertTrue(info.contains("healing=disabled"));
            assertTrue(info.contains("fleeing=false"));
            assertTrue(info.contains("temporary=false"));
            service.close();
        }
    }

    @Test
    void infoReportsEffectiveProfileHealingTemporaryAndFleeState() throws Exception {
        Path file = directory.resolve("diagnostics.db");
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: true
                survival:
                  playerDamage: 13
                combat:
                  enabled: true
                  retreatHealth: 25
                healing:
                  enabled: true
                  threshold: 90
                personalities:
                  bindings:
                    Alice: "citizens:brave"
                    Bob: "citizens:pacifist"
                  profiles:
                    "citizens:brave":
                      combat:
                        retreatHealth: 40
                    "citizens:pacifist":
                      combat:
                        enabled: false
                """);
        UUID aliceId = UUID.fromString("00000000-0000-0000-0000-000000000702");
        Citizen alice = new Citizen(aliceId, "Alice", false, List.of(), "",
                1.0f, 2.0f, 0, 0f, Gait.WALK, false, true, 45, List.of());
        UUID bobId = UUID.fromString("00000000-0000-0000-0000-000000000703");
        Citizen bob = new Citizen(bobId, "Bob", false, List.of(), "",
                3.0f, 4.0f, 0, 0f, Gait.WALK, false, true, 45, List.of());
        UUID idleId = UUID.fromString("00000000-0000-0000-0000-000000000704");
        Citizen idle = new Citizen(idleId, "Idle", false, List.of(), "",
                5.0f, 6.0f, 0, 0f, Gait.WALK, false, true, 100, List.of());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DiagnosticsWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice, bob, idle)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), id -> false);
            UUID wandererId = UUID.fromString("00000000-0000-0000-0000-000000000705");
            Citizen wanderer = new Citizen(wandererId, "Wanderer1", false, List.of(), "",
                    7.0f, 8.0f, 0, 0f);
            service.insertTemporaryGroup(List.of(wanderer), 1_000L);

            String aliceInfo = service.info("Alice");
            assertTrue(aliceInfo.contains("personality=citizens:brave"));
            assertTrue(aliceInfo.contains("healing=wounded"));
            assertTrue(aliceInfo.contains("fleeing=false"));
            assertTrue(aliceInfo.contains("temporary=false"));

            String idleInfo = service.info("Idle");
            assertTrue(idleInfo.contains("personality=none"));
            assertTrue(idleInfo.contains("healing=idle"));

            String wandererInfo = service.info("Wanderer1");
            assertTrue(wandererInfo.contains("temporary=true"));
            assertTrue(wandererInfo.contains("mortal=false"));
            assertTrue(wandererInfo.contains("healing=disabled"));

            long now = System.nanoTime() / 1_000_000L;
            service.damage(aliceId, CombatMemory.Source.PLAYER, (short) 7,
                    1.0f, 2.0f, 0, now, false);
            service.damage(bobId, CombatMemory.Source.PLAYER, (short) 7,
                    3.0f, 4.0f, 0, now, false);

            String aliceThreat = service.info("Alice");
            assertTrue(aliceThreat.contains("health=32"));
            assertTrue(aliceThreat.contains("reaction=RETREAT"));
            assertTrue(aliceThreat.contains("fleeing=false"));
            assertTrue(aliceThreat.contains("source=PLAYER"));
            assertTrue(aliceThreat.contains("targetId=7"));

            String bobThreat = service.info("Bob");
            assertTrue(bobThreat.contains("health=32"));
            assertTrue(bobThreat.contains("personality=citizens:pacifist"));
            assertFalse(bobThreat.contains("reaction=RETREAT"));
            assertTrue(bobThreat.contains("reaction=MELEE"));
            service.close();
        }
    }

    @Test
    void storedCitizenHealingIsDisabledWhenAutonomyIsDisabled() throws Exception {
        Path file = directory.resolve("autonomy-disabled-info.db");
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                healing:
                  enabled: true
                  threshold: 90
                """);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000706");
        Citizen alice = new Citizen(id, "Alice", false, List.of(), "",
                1.0f, 2.0f, 0, 0f, Gait.WALK, false, true, 45, List.of());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "AutonomyDisabledInfoWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), citizenId -> false);

            String info = service.info("Alice");
            assertTrue(info.contains("health=45"));
            assertTrue(info.contains("healing=disabled"));
            service.close();
        }
    }

    @Test
    void bundledConfigDocumentsSurvivalOptionsDefaults() throws Exception {
        URL resource = CitizenInfoDiagnosticsTest.class.getResource("/config.yml");
        assertNotNull(resource);
        ConfigurationNode root = YamlConfigurationLoader.builder().url(resource).build().load();
        ConfigurationNode survival = root.node("population").node("survival");
        for (String key : List.of("enabled", "intervalSeconds", "memoryTtlSeconds",
                "memoryEntries", "scanRadius", "scanBudget", "waitDistance", "nightStartHour",
                "nightEndHour", "restIntervalSeconds", "restDurationSeconds",
                "needIntervalSeconds", "socialRadius", "socialCooldownSeconds", "socialChance",
                "dangerAvoidDistance")) {
            assertFalse(survival.node(key).virtual(), key);
        }
        assertEquals(SurvivalOptions.defaults(), SurvivalOptions.parse(root));
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
