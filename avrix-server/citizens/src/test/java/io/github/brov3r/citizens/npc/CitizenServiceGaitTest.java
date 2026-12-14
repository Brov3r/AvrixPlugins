package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceGaitTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void dormantGaitChangeSurvivesFaceCloseAndReopen() throws Exception {
        Path file = directory.resolve("gait.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000201");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt"), "Primary",
                10.5f, 20.25f, 0, 0.5f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "GaitWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertTrue(service.move("alice", Gait.SNEAK).contains("Alice"));
            Citizen updated = service.find("Alice");
            assertNotNull(updated);
            assertEquals(Gait.SNEAK, updated.gait());

            assertTrue(service.face("alice", 1.25f).contains("Alice"));
            Citizen faced = service.find("Alice");
            assertNotNull(faced);
            assertEquals(Gait.SNEAK, faced.gait());
            assertEquals(1.25f, faced.angle(), 0.0f);

            service.close();
            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            assertEquals(Gait.SNEAK, saved.get(0).gait());
            assertEquals(1.25f, saved.get(0).angle(), 0.0f);
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "GaitWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertEquals(Gait.SNEAK, reopened.get(0).gait());
            assertEquals(1.25f, reopened.get(0).angle(), 0.0f);
        }
    }

    @Test
    void stopCancelsNavigationWithoutDeletingCitizen() throws Exception {
        Path file = directory.resolve("stop.db");
        Citizen bob = new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000202"),
                "Bob", false, List.of(), "", -3.0f, 4.5f, 1, 0.25f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "StopWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(bob)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertTrue(service.move("Missing", Gait.WALK).contains("not found"));
            assertTrue(service.stop("Missing").contains("not found"));
            assertTrue(service.move("Bob", Gait.SNEAK).contains("Bob"));
            assertTrue(service.stop("Bob").contains("stopped"));
            Citizen stopped = service.find("Bob");
            assertNotNull(stopped);
            assertEquals(Gait.SNEAK, stopped.gait());

            service.close();
            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            assertEquals("Bob", saved.get(0).name());
            assertEquals(Gait.SNEAK, saved.get(0).gait());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "StopWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertEquals("Bob", reopened.get(0).name());
            assertEquals(Gait.SNEAK, reopened.get(0).gait());
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
