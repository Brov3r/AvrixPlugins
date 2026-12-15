package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceAutonomyTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void disabledFastPathSkipsInvalidDormantScheduleAndDialogueProbe() throws Exception {
        Path file = directory.resolve("disabled.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000301");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt"), "Primary",
                10.5f, 20.25f, 0, 0.5f);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                  schedules:
                    Alice:
                      - from: "24:00"
                        steps:
                          - move: [1, 0, 0]
                population:
                  enabled: false
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DisabledWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), citizenId -> {
                        throw new AssertionError("Dialogue probe must not run");
                    });

            service.tick();
            assertTrue(service.move("Alice", Gait.SNEAK).contains("Alice"));
            assertTrue(service.stop("Alice").contains("stopped"));
            service.tick();
            Citizen stopped = service.find("Alice");
            assertNotNull(stopped);
            assertEquals(Gait.SNEAK, stopped.gait());

            service.close();
            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            assertEquals("Alice", saved.get(0).name());
            assertEquals(Gait.SNEAK, saved.get(0).gait());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DisabledWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertEquals("Alice", reopened.get(0).name());
            assertEquals(Gait.SNEAK, reopened.get(0).gait());
        }
    }

    @Test
    void temporaryCitizensAreNotPersistedAcrossGaitStopRemoveAndClose() throws Exception {
        Path file = directory.resolve("temporary.db");
        UUID keeperId = UUID.fromString("00000000-0000-0000-0000-000000000302");
        Citizen keeper = new Citizen(keeperId, "Keeper", true, List.of("Base.Shirt"), "",
                1.0f, 2.0f, 0, 0.0f);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "TemporaryWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(keeper)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), id -> false);
            UUID firstId = UUID.fromString("00000000-0000-0000-0000-000000000303");
            UUID secondId = UUID.fromString("00000000-0000-0000-0000-000000000304");
            Citizen first = new Citizen(firstId, "Wanderer1", false, List.of(), "",
                    5.5f, 6.5f, 0, 0f);
            Citizen second = new Citizen(secondId, "Wanderer2", false, List.of(), "",
                    6.5f, 6.5f, 0, 0f);

            service.insertTemporaryGroup(List.of(first, second), 1_000L);
            assertNotNull(service.find("Wanderer1"));
            assertNotNull(service.find("Wanderer2"));
            assertTrue(service.move("Wanderer1", Gait.SNEAK).contains("Wanderer1"));
            assertTrue(service.stop("Wanderer1").contains("stopped"));
            assertTrue(service.remove("Wanderer2").contains("Wanderer2"));
            assertNull(service.find("Wanderer2"));
            assertNotNull(service.find("Wanderer1"));
            assertTrue(service.move("Keeper", Gait.SNEAK).contains("Keeper"));
            service.close();

            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            assertEquals("Keeper", saved.get(0).name());
            assertEquals(Gait.SNEAK, saved.get(0).gait());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "TemporaryWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertEquals("Keeper", reopened.get(0).name());
            assertEquals(Gait.SNEAK, reopened.get(0).gait());
        }
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
