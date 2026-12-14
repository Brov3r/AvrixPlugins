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
import static org.junit.jupiter.api.Assertions.assertThrows;

class CitizenGaitStoreTest {
    private static final long TIMEOUT_SECONDS = 10;
    private static final String CREATE_LEGACY_SCHEMA = "CREATE TABLE citizens_v1 ("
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
            + "PRIMARY KEY (world, reset_id, id))";
    private static final String INSERT_LEGACY = "INSERT INTO citizens_v1 "
            + "(world, reset_id, id, name, female, clothing, hand, x, y, z, angle) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @TempDir
    Path directory;

    @Test
    void migratesLegacySchemaAndPersistsGaitAcrossReopen() throws Exception {
        Path file = directory.resolve("legacy.db");
        UUID legacyId = UUID.fromString("00000000-0000-0000-0000-000000000101");
        UUID otherId = UUID.fromString("00000000-0000-0000-0000-000000000102");
        Citizen legacy = new Citizen(legacyId, "Legacy", true, List.of("Shirt", "Hat"),
                "", 1.0f, 2.0f, 0, 0.5f);
        Citizen other = new Citizen(otherId, "Other", false, List.of(), "Primary",
                3.0f, 4.0f, 1, 1.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_LEGACY_SCHEMA);
            insertLegacy(database, "LegacyWorld", 1, legacy);
            insertLegacy(database, "OtherWorld", 1, other);
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "LegacyWorld", 1);
            List<Citizen> loaded = await(store.load());
            assertEquals(List.of(legacy), loaded);
            assertEquals(Gait.WALK, loaded.getFirst().gait());
            assertEquals(List.of(legacy),
                    await(new CitizenStore(database, "LegacyWorld", 1).load()));
            assertEquals(List.of(other), await(new CitizenStore(database, "OtherWorld", 1).load()));

            await(store.save(List.of(legacy.withGait(Gait.SNEAK))));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore reopened = new CitizenStore(database, "LegacyWorld", 1);
            assertEquals(List.of(legacy.withGait(Gait.SNEAK)), await(reopened.load()));
            assertEquals(List.of(other), await(new CitizenStore(database, "OtherWorld", 1).load()));
        }
    }

    @Test
    void preservesGaitAcrossPositionUpdatesAndRejectsNullGait() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000103");
        Citizen walking = new Citizen(id, "Walker", true, List.of("Shirt"),
                "", 1.0f, 2.0f, 3, 0.5f);
        assertEquals(Gait.WALK, walking.gait());

        Citizen sneaking = walking.withGait(Gait.SNEAK);
        assertEquals(Gait.SNEAK, sneaking.gait());
        Citizen moved = sneaking.at(4.0f, 5.0f, 6, 1.0f);
        assertEquals(Gait.SNEAK, moved.gait());

        assertThrows(NullPointerException.class, () -> walking.withGait(null));
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Walker", true, List.of("Shirt"), "", 1.0f, 2.0f, 3, 0.5f, null));
    }

    private static void insertLegacy(SqliteDatabase database, String world, int resetId, Citizen citizen) {
        database.execute(INSERT_LEGACY,
                world,
                resetId,
                citizen.id().toString(),
                citizen.name(),
                citizen.female() ? 1 : 0,
                String.join("\n", citizen.clothing()),
                citizen.hand(),
                (double) citizen.x(),
                (double) citizen.y(),
                citizen.z(),
                (double) citizen.angle());
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
