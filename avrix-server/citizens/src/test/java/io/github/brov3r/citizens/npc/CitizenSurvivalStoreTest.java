package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenSurvivalStoreTest {
    private static final long TIMEOUT_SECONDS = 10;
    private static final String CREATE_PRE_SURVIVAL_SCHEMA = "CREATE TABLE citizens_v1 ("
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
            + "zombie_visible INTEGER NOT NULL DEFAULT 0, "
            + "PRIMARY KEY (world, reset_id, id))";
    private static final String INSERT_PRE_SURVIVAL = "INSERT INTO citizens_v1 "
            + "(world, reset_id, id, name, female, clothing, hand, x, y, z, angle, gait, zombie_visible) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @TempDir
    Path directory;

    @Test
    void migratesLegacyRowsAndRoundTripsMortalityHealthAndLoot() throws Exception {
        Path file = directory.resolve("survival.db");
        UUID legacyId = UUID.fromString("00000000-0000-0000-0000-000000000301");
        UUID mortalId = UUID.fromString("00000000-0000-0000-0000-000000000302");
        Citizen legacy = new Citizen(legacyId, "Legacy", true, List.of("Shirt"),
                "", 1.0f, 2.0f, 0, 0.5f, Gait.SNEAK, true);
        assertEquals(Citizen.MAX_HEALTH, 100);
        assertEquals(Citizen.MAX_LOOT, 32);
        assertFalse(legacy.mortal());
        assertEquals(Citizen.MAX_HEALTH, legacy.health());
        assertTrue(legacy.loot().isEmpty());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_PRE_SURVIVAL_SCHEMA);
            database.execute(INSERT_PRE_SURVIVAL,
                    "SurvivalWorld",
                    1,
                    legacy.id().toString(),
                    legacy.name(),
                    legacy.female() ? 1 : 0,
                    String.join("\n", legacy.clothing()),
                    legacy.hand(),
                    (double) legacy.x(),
                    (double) legacy.y(),
                    legacy.z(),
                    (double) legacy.angle(),
                    legacy.gait().name(),
                    legacy.zombieVisible() ? 1 : 0);
        }

        List<String> loot = List.of("Base.Axe", "Base.Axe", "Base.Bandage");
        Citizen mortal = new Citizen(mortalId, "Mortal", false, List.of(), "Primary",
                -1.0f, -2.0f, 1, 1.0f, Gait.WALK, false, true, 1, loot);
        Citizen moved;
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "SurvivalWorld", 1);
            List<Citizen> loaded = await(store.load());
            assertEquals(List.of(legacy), loaded);
            assertFalse(loaded.getFirst().mortal());
            assertEquals(Citizen.MAX_HEALTH, loaded.getFirst().health());
            assertTrue(loaded.getFirst().loot().isEmpty());

            Citizen survivor = new Citizen(legacyId, "Legacy", true, List.of("Shirt"),
                    "", 1.0f, 2.0f, 0, 0.5f, Gait.RUN, true, true, 35, loot);
            Citizen notMortal = survivor.withMortal(false);
            assertFalse(notMortal.mortal());
            assertEquals(35, notMortal.health());
            assertEquals(loot, notMortal.loot());
            Citizen healed = notMortal.withHealth(80);
            assertEquals(80, healed.health());
            assertFalse(healed.mortal());
            assertEquals(loot, healed.loot());
            moved = healed.withGait(Gait.SNEAK).withZombieVisible(false).at(5.0f, 6.0f, 2, 1.25f);
            assertFalse(moved.zombieVisible());
            assertEquals(Gait.SNEAK, moved.gait());
            assertEquals(80, moved.health());
            assertFalse(moved.mortal());
            assertEquals(loot, moved.loot());

            await(store.save(List.of(moved, mortal)));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore reopened = new CitizenStore(database, "SurvivalWorld", 1);
            List<Citizen> loaded = await(reopened.load());
            assertEquals(List.of(moved, mortal), loaded);
            assertFalse(loaded.getFirst().mortal());
            assertEquals(80, loaded.getFirst().health());
            assertEquals(loot, loaded.getFirst().loot());
            assertTrue(loaded.get(1).mortal());
            assertEquals(1, loaded.get(1).health());
            assertEquals(loot, loaded.get(1).loot());
        }
    }

    @Test
    void validatesHealthAndLootLimits() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000303");
        ArrayList<String> mutableLoot = new ArrayList<>(List.of("Bandage", "Bandage"));
        Citizen valid = new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                Gait.WALK, false, true, 1, mutableLoot);
        mutableLoot.add("Base.Axe");
        assertEquals(List.of("Bandage", "Bandage"), valid.loot());
        assertThrows(UnsupportedOperationException.class, () -> valid.loot().add("Base.Axe"));

        ArrayList<String> maxLoot = new ArrayList<>();
        for (int index = 0; index < Citizen.MAX_LOOT; index++) {
            maxLoot.add("Item" + index);
        }
        Citizen withMaxLoot = new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                Gait.WALK, false, false, Citizen.MAX_HEALTH, maxLoot);
        assertEquals(Citizen.MAX_LOOT, withMaxLoot.loot().size());

        ArrayList<String> tooMuchLoot = new ArrayList<>(maxLoot);
        tooMuchLoot.add("Extra");
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, tooMuchLoot));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of("")));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of("   ")));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of("A\nB")));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of("A\rB")));
        ArrayList<String> nullItemLoot = new ArrayList<>();
        nullItemLoot.add(null);
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, nullItemLoot));
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Valid", true, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, null));
        assertThrows(IllegalArgumentException.class, () -> valid.withHealth(0));
        assertThrows(IllegalArgumentException.class, () -> valid.withHealth(Citizen.MAX_HEALTH + 1));
        assertEquals(Citizen.MAX_HEALTH, valid.withHealth(Citizen.MAX_HEALTH).health());
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
