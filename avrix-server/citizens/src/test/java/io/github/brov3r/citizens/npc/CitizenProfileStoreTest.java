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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenProfileStoreTest {
    private static final long TIMEOUT_SECONDS = 10;
    private static final String CREATE_PRE_PROFILE_SCHEMA = "CREATE TABLE citizens_v1 ("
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
            + "mortal INTEGER NOT NULL DEFAULT 0, "
            + "health INTEGER NOT NULL DEFAULT 100, "
            + "loot TEXT NOT NULL DEFAULT '', "
            + "PRIMARY KEY (world, reset_id, id))";
    private static final String INSERT_PRE_PROFILE = "INSERT INTO citizens_v1 "
            + "(world, reset_id, id, name, female, clothing, hand, x, y, z, angle, gait, "
            + "zombie_visible, mortal, health, loot) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @TempDir
    Path directory;

    @Test
    void migratesFullLegacyTablePreservingFieldsAndDefaults() throws Exception {
        Path file = directory.resolve("legacy-profile.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000301");

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_PRE_PROFILE_SCHEMA);
            database.execute(INSERT_PRE_PROFILE,
                    "ProfileWorld",
                    4,
                    id.toString(),
                    "Legacy",
                    1,
                    "Base.Shirt\nBase.Trousers",
                    "Axe",
                    12.5,
                    -3.25,
                    2,
                    0.75,
                    Gait.SNEAK.name(),
                    1,
                    1,
                    37,
                    "Bandage\nAxe");
        }

        Citizen expected = new Citizen(
                id,
                "Legacy",
                true,
                List.of("Base.Shirt", "Base.Trousers"),
                "Axe",
                12.5f,
                -3.25f,
                2,
                0.75f,
                Gait.SNEAK,
                true,
                true,
                37,
                List.of("Bandage", "Axe"));

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ProfileWorld", 4);
            List<Citizen> loaded = await(store.load());
            assertEquals(List.of(expected), loaded);
            Citizen legacy = loaded.getFirst();
            assertEquals("", legacy.personalityId());
            assertEquals(Math.floorMod(id.hashCode(), Integer.MAX_VALUE), legacy.appearanceSeed());
            assertEquals(Gait.SNEAK, legacy.gait());
            assertTrue(legacy.zombieVisible());
            assertTrue(legacy.mortal());
            assertEquals(37, legacy.health());
            assertEquals(List.of("Bandage", "Axe"), legacy.loot());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore reopened = new CitizenStore(database, "ProfileWorld", 4);
            assertEquals(List.of(expected), await(reopened.load()));
        }
    }

    @Test
    void persistsScopedPersonalityAcrossReopenAndReplacesOnlyPersonality() throws Exception {
        Path file = directory.resolve("profile-scope.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000302");
        Citizen baseline = new Citizen(id, "Keeper", true, List.of("Shirt"),
                "Primary", 1.5f, 2.5f, 3, 0.25f, Gait.WALK, true, true, 80, List.of("Water"))
                .withAppearance(4242, List.of("Shirt", "Hat"), "Primary");
        Citizen assigned = baseline.withPersonalityId("citizens:shopkeeper");
        assertEquals(4242, assigned.appearanceSeed());
        assertEquals("citizens:shopkeeper", assigned.personalityId());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore primary = new CitizenStore(database, "Alpha", 1);
            CitizenStore otherReset = new CitizenStore(database, "Alpha", 2);
            assertTrue(await(primary.load()).isEmpty());
            assertTrue(await(otherReset.load()).isEmpty());
            await(primary.save(List.of(assigned)));
            await(otherReset.save(List.of(baseline)));
            assertEquals(List.of(assigned), await(primary.load()));
            assertEquals(List.of(baseline), await(otherReset.load()));
        }

        Citizen renamed = assigned.withPersonalityId("example.mod:greeter");
        assertEquals(assigned.id(), renamed.id());
        assertEquals(assigned.appearanceSeed(), renamed.appearanceSeed());
        assertEquals(assigned.clothing(), renamed.clothing());
        assertEquals(assigned.hand(), renamed.hand());
        assertEquals(assigned.health(), renamed.health());
        assertEquals(assigned.loot(), renamed.loot());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore primary = new CitizenStore(database, "Alpha", 1);
            CitizenStore otherReset = new CitizenStore(database, "Alpha", 2);
            assertEquals(List.of(assigned), await(primary.load()));
            assertEquals(List.of(baseline), await(otherReset.load()));
            await(primary.save(List.of(renamed)));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore primary = new CitizenStore(database, "Alpha", 1);
            CitizenStore otherReset = new CitizenStore(database, "Alpha", 2);
            assertEquals(List.of(renamed), await(primary.load()));
            assertEquals(List.of(baseline), await(otherReset.load()));
        }
    }

    @Test
    void copyMethodsPreserveIdentityAppearanceAndPersonality() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000303");
        Citizen original = new Citizen(id, "Guard", false, List.of("Shirt"), "",
                1.0f, 2.0f, 0, 0.5f)
                .withPersonalityId("citizens:guard")
                .withAppearance(12345, List.of("Armor", "Helmet"), "Rifle");

        Citizen moved = original.at(4.0f, 5.0f, 1, 1.25f);
        assertCopyPreserves(original, moved, "citizens:guard", 12345);
        assertEquals(4.0f, moved.x());
        assertEquals(1, moved.z());

        Citizen running = original.withGait(Gait.RUN);
        assertCopyPreserves(original, running, "citizens:guard", 12345);
        assertEquals(Gait.RUN, running.gait());

        Citizen visible = original.withZombieVisible(true);
        assertCopyPreserves(original, visible, "citizens:guard", 12345);
        assertTrue(visible.zombieVisible());

        Citizen mortal = original.withMortal(true);
        assertCopyPreserves(original, mortal, "citizens:guard", 12345);
        assertTrue(mortal.mortal());

        Citizen wounded = original.withHealth(55);
        assertCopyPreserves(original, wounded, "citizens:guard", 12345);
        assertEquals(55, wounded.health());

        Citizen reassigned = original.withPersonalityId("example:other");
        assertCopyPreserves(original, reassigned, "example:other", 12345);
        assertEquals(original.clothing(), reassigned.clothing());
        assertEquals(original.hand(), reassigned.hand());

        Citizen restyled = original.withAppearance(777, List.of("Coat"), "Bat");
        assertCopyPreserves(original, restyled, "citizens:guard", 777);
        assertEquals(List.of("Coat"), restyled.clothing());
        assertEquals("Bat", restyled.hand());

        Citizen chained = restyled.withZombieVisible(true).withMortal(true).withHealth(90)
                .withGait(Gait.SNEAK).at(7.0f, 8.0f, 2, 0.0f);
        assertCopyPreserves(restyled, chained, "citizens:guard", 777);
        assertEquals(List.of("Coat"), chained.clothing());
        assertEquals("Bat", chained.hand());

        Citizen cleared = chained.withPersonalityId("");
        assertEquals("", cleared.personalityId());
        assertEquals(777, cleared.appearanceSeed());
        assertEquals(chained.id(), cleared.id());
    }

    @Test
    void validatesPersonalityIdentifierAndAppearanceSeed() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000304");
        String maxLength = "a".repeat(47) + ":" + "b".repeat(48);
        assertEquals(96, maxLength.length());
        assertTrue(Citizen.validPersonalityId("citizens:default"));
        assertTrue(Citizen.validPersonalityId("a:b"));
        assertTrue(Citizen.validPersonalityId("mod.name:sub-id_1.2"));
        assertTrue(Citizen.validPersonalityId(maxLength));

        assertFalse(Citizen.validPersonalityId(null));
        assertFalse(Citizen.validPersonalityId(""));
        assertFalse(Citizen.validPersonalityId("Citizens:default"));
        assertFalse(Citizen.validPersonalityId("citizens:Default"));
        assertFalse(Citizen.validPersonalityId("citizens:"));
        assertFalse(Citizen.validPersonalityId(":default"));
        assertFalse(Citizen.validPersonalityId("citizens:two:parts"));
        assertFalse(Citizen.validPersonalityId("-citizens:default"));
        assertFalse(Citizen.validPersonalityId("citizens:default "));
        assertFalse(Citizen.validPersonalityId("citizens/default"));
        assertFalse(Citizen.validPersonalityId("a".repeat(47) + ":" + "b".repeat(49)));

        Citizen valid = new Citizen(id, "Valid", false, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of(), "citizens:default", 0);
        assertEquals("citizens:default", valid.personalityId());
        assertEquals(0, valid.appearanceSeed());

        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Invalid", false, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of(), "Citizens:Bad", 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Invalid", false, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of(), "", -1));
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Invalid", false, List.of(), "", 0.0f, 0.0f, 0, 0.0f,
                        Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of(), null, 1));
        assertThrows(NullPointerException.class, () -> valid.withPersonalityId(null));
        assertThrows(IllegalArgumentException.class, () -> valid.withPersonalityId("Bad"));
        assertThrows(IllegalArgumentException.class,
                () -> valid.withAppearance(-1, List.of(), ""));
        assertThrows(NullPointerException.class,
                () -> valid.withAppearance(1, null, ""));
        assertThrows(NullPointerException.class,
                () -> valid.withAppearance(1, List.of(), null));

        Citizen legacy = new Citizen(id, "Legacy", false, List.of(), "", 0.0f, 0.0f, 0, 0.0f);
        assertEquals("", legacy.personalityId());
        assertEquals(Math.floorMod(id.hashCode(), Integer.MAX_VALUE), legacy.appearanceSeed());
    }

    private static void assertCopyPreserves(Citizen source, Citizen copy, String personalityId,
            int appearanceSeed) {
        assertEquals(source.id(), copy.id());
        assertEquals(personalityId, copy.personalityId());
        assertEquals(appearanceSeed, copy.appearanceSeed());
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
