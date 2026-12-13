package io.github.brov3r.survivex.travel;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies the offline position lookup against a real SQLite table shaped like {@code networkPlayers}.
 * <p>
 * The test schema intentionally has no {@code data} column, so the lookup SQL proves that only the
 * position columns are read. Both split-screen slots, world isolation, real name ambiguity, dead and
 * corrupted characters and the ASCII-only case folding of names are covered.
 */
class OfflineTravelTest extends DatabaseTest {

    private static final String CREATE_TABLE = "CREATE TABLE networkPlayers("
            + "id INTEGER PRIMARY KEY NOT NULL, world TEXT, username TEXT, playerIndex INTEGER, "
            + "x FLOAT, y FLOAT, z FLOAT, isDead BOOLEAN, splitUsername STRING)";
    private static final String INSERT_ROW = "INSERT INTO networkPlayers("
            + "world, username, playerIndex, x, y, z, isDead, splitUsername) VALUES(?, ?, ?, ?, ?, ?, ?, ?)";

    @Test
    void sharedLoginResolvesTheMainSlotAndEachSlotResolvesItsCharacterName(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insert(database, "World", "Bob", 0, 10.5f, 20.5f, 0.0f, false, "Bob");
        insert(database, "World", "Bob", 1, 30.5f, 40.5f, 0.0f, false, "Bob2");
        insertRaw(database, "World", "Bob", 2, 50.5, 60.5, 0.0, 0, null);

        OfflineTravel.Resolution main = OfflineTravel.resolve("World", "bOb", false, query(database));
        OfflineTravel.Resolution second = OfflineTravel.resolve("World", "BOB2", false, query(database));

        assertEquals(OfflineTravel.Outcome.READY, main.outcome(),
                "The shared login must resolve the main slot, not an unattached second slot");
        assertEquals(new Point(10.5f, 20.5f, 0.0f), main.point());
        assertEquals(OfflineTravel.Outcome.READY, second.outcome());
        assertEquals(new Point(30.5f, 40.5f, 0.0f), second.point());
    }

    @Test
    void rowsOfOtherWorldsAreIgnored(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insert(database, "WorldA", "Alice", 0, 1.5f, 2.5f, 0.0f, false, "Alice");
        insert(database, "WorldB", "Alice", 0, 9.5f, 8.5f, 1.0f, true, "Alice");

        OfflineTravel.Resolution first = OfflineTravel.resolve(
                "WorldA", "Alice", false, query(database));
        OfflineTravel.Resolution second = OfflineTravel.resolve(
                "WorldB", "Alice", false, query(database));
        OfflineTravel.Resolution unknown = OfflineTravel.resolve(
                "WorldC", "Alice", false, query(database));

        assertEquals(new Point(1.5f, 2.5f, 0.0f), first.point());
        assertEquals(OfflineTravel.Outcome.DEAD, second.outcome());
        assertEquals(OfflineTravel.Outcome.NOT_FOUND, unknown.outcome(),
                "Rows of another world must not be used");
    }

    @Test
    void twoCharactersWithTheSameNameInOneWorldAreAmbiguous(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insert(database, "World", "Alice", 0, 1.5f, 2.5f, 0.0f, false, "Shared");
        insert(database, "World", "Carol", 0, 3.5f, 4.5f, 0.0f, false, "Shared");

        OfflineTravel.Resolution result = OfflineTravel.resolve(
                "World", "Shared", false, query(database));

        assertEquals(OfflineTravel.Outcome.AMBIGUOUS, result.outcome(),
                "Two saved characters with the same name must be rejected");
        assertNull(result.point());
    }

    @Test
    void deadCharacterIsRejected(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insert(database, "World", "Alice", 0, 1.5f, 2.5f, 0.0f, true, "Alice");

        OfflineTravel.Resolution result = OfflineTravel.resolve(
                "World", "Alice", false, query(database));

        assertEquals(OfflineTravel.Outcome.DEAD, result.outcome());
        assertNull(result.point());
    }

    @Test
    void nonFiniteCoordinatesAreRejected(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        database.execute(INSERT_ROW, "World", "Huge", 0, 1.0e300, 2.0, 0.0, 0, "Huge");

        OfflineTravel.Resolution result = OfflineTravel.resolve(
                "World", "Huge", false, query(database));

        assertEquals(OfflineTravel.Outcome.INVALID, result.outcome());
        assertNull(result.point());
    }

    @Test
    void corruptedRowsAreRejected(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insertRaw(database, "World", "NullX", 0, null, 2.0, 0.0, 0, "NullX");
        insertRaw(database, "World", "TextY", 0, 1.0, "oops", 0.0, 0, "TextY");
        insertRaw(database, "World", "NullDead", 0, 1.0, 2.0, 0.0, null, "NullDead");

        for (String name : List.of("NullX", "TextY", "NullDead")) {
            OfflineTravel.Resolution result = OfflineTravel.resolve(
                    "World", name, false, query(database));

            assertEquals(OfflineTravel.Outcome.INVALID, result.outcome(), name);
            assertNull(result.point());
        }
    }

    @Test
    void missingAccountAndBlankNameAreRejected(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insert(database, "World", "Alice", 0, 1.5f, 2.5f, 0.0f, false, "Alice");

        OfflineTravel.Resolution missing = OfflineTravel.resolve(
                "World", "Unknown", false, query(database));
        OfflineTravel.Resolution blank = OfflineTravel.resolve("World", "   ", false,
                (world, key) -> {
                    throw new AssertionError("A blank name must not query the database");
                });

        assertEquals(OfflineTravel.Outcome.NOT_FOUND, missing.outcome());
        assertEquals(OfflineTravel.Outcome.NOT_FOUND, blank.outcome());
    }

    @Test
    void onlinePlayerIsRejectedWithoutReadingTheDatabase() {
        OfflineTravel.Resolution result = OfflineTravel.resolve("World", "Alice", true,
                (world, key) -> {
                    throw new AssertionError("An online target must not query the database");
                });

        assertEquals(OfflineTravel.Outcome.ONLINE, result.outcome());
        assertNull(result.point());
    }

    @Test
    void accountNamesFoldOnlyAsciiCase(@TempDir Path directory) {
        SqliteDatabase database = players(directory);
        insert(database, "World", "\u00C9lodie", 0, 1.5f, 2.5f, 0.0f, false, "\u00C9lodie");

        OfflineTravel.Resolution upper = OfflineTravel.resolve(
                "World", "\u00C9lodie", false, query(database));
        OfflineTravel.Resolution lower = OfflineTravel.resolve(
                "World", "\u00E9lodie", false, query(database));

        assertEquals(OfflineTravel.Outcome.READY, upper.outcome());
        assertEquals(OfflineTravel.Outcome.NOT_FOUND, lower.outcome(),
                "Non-ASCII letters must keep their case, like the account key");
    }

    private SqliteDatabase players(Path directory) {
        SqliteDatabase database = open(directory.resolve("players.db"));
        database.execute(CREATE_TABLE);
        return database;
    }

    private static void insert(SqliteDatabase database, String world, String username, int index,
                               float x, float y, float z, boolean dead, String splitUsername) {
        insertRaw(database, world, username, index, (double) x, (double) y, (double) z,
                dead ? 1 : 0, splitUsername);
    }

    private static void insertRaw(SqliteDatabase database, String world, String username, int index,
                                  Object x, Object y, Object z, Object dead, String splitUsername) {
        database.execute(INSERT_ROW, world, username, index, x, y, z, dead, splitUsername);
    }

    private static OfflineTravel.SavedPlayerQuery query(SqliteDatabase database) {
        return (world, key) -> database.query(OfflineTravel.SELECT_SAVED, OfflineTravel::read,
                world, key, key);
    }
}
