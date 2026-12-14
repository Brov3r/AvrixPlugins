package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceZombieTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void dormantZombieVisibilityTogglesPersistsAndRejectsInvalidState() throws Exception {
        Path file = directory.resolve("zombies.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000301");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt"), "Primary",
                10.5f, 20.25f, 0, 0.5f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ZombieWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertTrue(service.zombies("Missing", true).contains("not found"));

            assertTrue(service.zombies("alice", true).contains("Alice"));
            Citizen enabled = service.find("Alice");
            assertNotNull(enabled);
            assertTrue(enabled.zombieVisible());
            assertTrue(service.info("Alice").contains("zombies=true"));

            assertTrue(service.zombies("alice", false).contains("Alice"));
            Citizen disabled = service.find("Alice");
            assertNotNull(disabled);
            assertFalse(disabled.zombieVisible());
            assertTrue(service.info("Alice").contains("zombies=false"));

            assertTrue(service.zombies("alice", true).contains("Alice"));
            service.close();
            assertTrue(service.zombies("Alice", false).contains("closed"));

            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            assertTrue(saved.get(0).zombieVisible());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ZombieWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertTrue(reopened.get(0).zombieVisible());
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
