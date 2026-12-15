package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryPreloadTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void preloadedFactsAreHandedOffOnceAndRefreshedByLoad() throws Exception {
        Path file = directory.resolve("preload-once.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000501");
        long now = System.currentTimeMillis();

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "World", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Once"))));
            new CitizenMemory(store, config(true, 8), () -> now)
                    .remember(id, "Plugin", "mod:fact", "value", 0, false);
            await(store.load());

            assertEquals(Optional.of("value"), new CitizenMemory(store, config(true, 8), () -> now)
                    .recall(id, "Plugin", "mod:fact"));
            assertTrue(new CitizenMemory(store, config(true, 8), () -> now)
                    .recall(id, "Plugin", "mod:fact").isEmpty());

            await(store.load());
            assertEquals(Optional.of("value"), new CitizenMemory(store, config(true, 8), () -> now)
                    .recall(id, "Plugin", "mod:fact"));
        }
    }

    @Test
    void disabledMemoryConsumesPreloadedFacts() throws Exception {
        Path file = directory.resolve("preload-disabled.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000502");
        long now = System.currentTimeMillis();

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "World", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Disabled"))));
            new CitizenMemory(store, config(true, 8), () -> now)
                    .remember(id, "Plugin", "mod:fact", "value", 0, false);
            await(store.load());

            CitizenMemory disabled = new CitizenMemory(store, config(false, 8), () -> now);
            assertTrue(disabled.recall(id, "Plugin", "mod:fact").isEmpty());
            assertTrue(new CitizenMemory(store, config(true, 8), () -> now)
                    .recall(id, "Plugin", "mod:fact").isEmpty());

            await(store.load());
            assertEquals(Optional.of("value"), new CitizenMemory(store, config(true, 8), () -> now)
                    .recall(id, "Plugin", "mod:fact"));
        }
    }

    private static CommentedConfigurationNode config(boolean enabled, int maxFactsPerCitizen) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("memory", "enabled").raw(enabled);
        root.node("memory", "maxFactsPerCitizen").raw(maxFactsPerCitizen);
        return root;
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 1.0f, 2.0f, 0, 0.5f);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
