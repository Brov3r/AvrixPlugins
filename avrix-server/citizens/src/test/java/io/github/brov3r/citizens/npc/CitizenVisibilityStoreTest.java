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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenVisibilityStoreTest {
    private static final long TIMEOUT_SECONDS = 10;
    private static final String CREATE_PRE_VISIBILITY_SCHEMA = "CREATE TABLE citizens_v1 ("
            + "world TEXT NOT NULL, "
            + "reset_id INTEGER NOT NULL, "
            + "id TEXT NOT NULL, "
            + "name TEXT NOT NULL, "
            + "female INTEGER NOT NULL, "
            + "clothing TEXT NOT NULL, "
            + "hand TEXT NOT NULL, "
            + "x REAL NOT NULL, "
            + "y REAL NOT NULL, "
            + "z INTEGER NOT NULL, "
            + "angle REAL NOT NULL, "
            + "gait TEXT NOT NULL DEFAULT 'WALK', "
            + "PRIMARY KEY (world, reset_id, id))";
    private static final String INSERT_PRE_VISIBILITY = "INSERT INTO citizens_v1 "
            + "(world, reset_id, id, name, female, clothing, hand, x, y, z, angle, gait) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @TempDir
    Path directory;

    @Test
    void defaultsFalseForOldAndNewRowsAndPersistsVisibilityChanges() throws Exception {
        Path file = directory.resolve("visibility.db");
        UUID oldId = UUID.fromString("00000000-0000-0000-0000-000000000201");
        UUID newId = UUID.fromString("00000000-0000-0000-0000-000000000202");
        Citizen old = new Citizen(oldId, "OldRow", true, List.of("Shirt"),
                "", 1.0f, 2.0f, 0, 0.5f, Gait.SNEAK);
        Citizen newCitizen = new Citizen(newId, "NewRow", false, List.of(), "Primary",
                3.0f, 4.0f, 1, 1.0f);
        assertFalse(old.zombieVisible());
        assertFalse(newCitizen.zombieVisible());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_PRE_VISIBILITY_SCHEMA);
            database.execute(INSERT_PRE_VISIBILITY,
                    "VisibilityWorld",
                    1,
                    old.id().toString(),
                    old.name(),
                    old.female() ? 1 : 0,
                    String.join("\n", old.clothing()),
                    old.hand(),
                    (double) old.x(),
                    (double) old.y(),
                    old.z(),
                    (double) old.angle(),
                    old.gait().name());
        }

        Citizen visible;
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "VisibilityWorld", 1);
            List<Citizen> loaded = await(store.load());
            assertEquals(List.of(old), loaded);
            assertFalse(loaded.getFirst().zombieVisible());

            await(store.save(List.of(newCitizen)));
            assertEquals(List.of(old, newCitizen), await(store.load()));

            visible = old.withZombieVisible(true);
            assertTrue(visible.zombieVisible());
            Citizen moved = visible.withGait(Gait.RUN).at(5.0f, 6.0f, 2, 1.25f);
            assertTrue(moved.zombieVisible());
            assertEquals(Gait.RUN, moved.gait());
            await(store.save(List.of(moved)));
            visible = moved;
        }

        Citizen hidden;
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore reopened = new CitizenStore(database, "VisibilityWorld", 1);
            List<Citizen> loaded = await(reopened.load());
            assertEquals(List.of(visible, newCitizen), loaded);
            assertTrue(loaded.getFirst().zombieVisible());

            hidden = visible.withZombieVisible(false);
            assertFalse(hidden.zombieVisible());
            await(reopened.save(List.of(hidden)));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore reopened = new CitizenStore(database, "VisibilityWorld", 1);
            List<Citizen> loaded = await(reopened.load());
            assertEquals(List.of(hidden, newCitizen), loaded);
            assertFalse(loaded.getFirst().zombieVisible());
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
