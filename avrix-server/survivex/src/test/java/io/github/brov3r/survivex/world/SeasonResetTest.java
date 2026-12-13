package io.github.brov3r.survivex.world;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the seasonal database reset, including its backup and journal behavior.
 */
class SeasonResetTest extends DatabaseTest {

    private static final List<String> SEASONAL_TABLES = List.of(
            "players",
            "places",
            "homes",
            "referral_links",
            "referral_codes",
            "kit_claims",
            "daily_streaks",
            "promo_redemptions",
            "promo_accounts",
            "promo_codes");

    private static final List<String> KEPT_TABLES = List.of(
            "restrictions",
            "moderation_warnings",
            "moderation_restrictions",
            "moderation_returns",
            "moderation_jail",
            "reports",
            "mail",
            "moderation_temp_bans",
            "world_promos",
            "promo_disabled",
            "world_kits",
            "world_kit_items");

    @Test
    void backsUpTheDatabaseBeforeClearingSeasonalTables(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("survivex.db"));
        createSchema(database);
        Path dataDirectory = directory.resolve("data");
        UUID archiveId = UUID.randomUUID();

        Optional<Path> backup = SeasonReset.reset(database, dataDirectory, archiveId);

        assertTrue(backup.isPresent());
        Path file = backup.get();
        assertTrue(Files.isRegularFile(file));
        assertEquals(dataDirectory, file.getParent());
        for (String table : SEASONAL_TABLES) {
            assertEquals(0L, count(database, table), table + " must be cleared");
        }
        for (String table : KEPT_TABLES) {
            assertEquals(1L, count(database, table), table + " must be kept");
        }

        SqliteDatabase copy = open(file);
        for (String table : SEASONAL_TABLES) {
            assertEquals(1L, count(copy, table), table + " must be present in the backup");
        }
        for (String table : KEPT_TABLES) {
            assertEquals(1L, count(copy, table), table + " must be present in the backup");
        }
    }

    @Test
    void rollsBackTheClearingTransactionWhenOneTableFails(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("survivex.db"));
        createSchema(database);
        Path dataDirectory = directory.resolve("data");
        UUID archiveId = UUID.randomUUID();
        database.execute("CREATE TRIGGER reject_places_delete BEFORE DELETE ON places "
                + "BEGIN SELECT RAISE(ABORT, 'blocked'); END");

        assertThrows(IllegalStateException.class,
                () -> SeasonReset.reset(database, dataDirectory, archiveId));

        for (String table : SEASONAL_TABLES) {
            assertEquals(1L, count(database, table), table + " must survive a rolled back reset");
        }
        for (String table : KEPT_TABLES) {
            assertEquals(1L, count(database, table), table + " must survive a rolled back reset");
        }

        database.execute("DROP TRIGGER reject_places_delete");
        Optional<Path> backup = SeasonReset.reset(database, dataDirectory, archiveId);
        assertTrue(backup.isPresent());
        for (String table : SEASONAL_TABLES) {
            assertEquals(0L, count(database, table), table + " must be cleared by the retry");
        }
    }

    @Test
    void doesNotRepeatARecordedResetOrLoseNewerProgress(@TempDir Path directory) throws IOException {
        SqliteDatabase database = open(directory.resolve("survivex.db"));
        createSchema(database);
        Path dataDirectory = directory.resolve("data");
        UUID archiveId = UUID.randomUUID();
        assertTrue(SeasonReset.reset(database, dataDirectory, archiveId).isPresent());

        database.execute("INSERT INTO places(name) VALUES('after-reset')");

        assertTrue(SeasonReset.reset(database, dataDirectory, archiveId).isEmpty(),
                "A recorded archive must not be reset twice");
        assertEquals(1L, count(database, "places"),
                "A recorded reset must not clear progress made after it");
        try (Stream<Path> files = Files.list(dataDirectory)) {
            assertEquals(1L, files.filter(SeasonResetTest::isBackupFile).count(),
                    "A duplicate invocation must not create another backup");
        }

        Optional<Path> next = SeasonReset.reset(database, dataDirectory, UUID.randomUUID());
        assertTrue(next.isPresent(), "A different archive must trigger a new reset");
        assertEquals(0L, count(database, "places"), "A new archive must clear the seasonal tables");
    }

    @Test
    void couplesArchiveCompletionWithResetAndAcknowledgesOnlyAfterCommit(@TempDir Path directory)
            throws IOException {
        Path saves = directory.resolve("Saves");
        String server = "SeasonServer";
        UUID wipeId = UUID.randomUUID();
        Path world = saves.resolve("Multiplayer").resolve(server);
        Files.createDirectories(world);
        Files.writeString(world.resolve("player.db"), "old-player");

        WipeArchive archive = new WipeArchive(saves, server);
        archive.schedule(wipeId, Instant.EPOCH);
        archive.applyDue();
        assertEquals(Optional.of(wipeId), archive.completed());
        Path archived = saves.resolve("SurviveX").resolve("backups")
                .resolve(server + "-backup-" + wipeId);
        assertTrue(Files.isRegularFile(archived.resolve("player.db")),
                "The old world must be archived before the reset");

        Files.createDirectories(world);
        Path newWorldFile = world.resolve("fresh-world.sav");
        Files.writeString(newWorldFile, "fresh");

        SqliteDatabase database = open(directory.resolve("survivex.db"));
        createSchema(database);
        Path dataDirectory = directory.resolve("data");
        database.execute("CREATE TRIGGER reject_places_delete BEFORE DELETE ON places "
                + "BEGIN SELECT RAISE(ABORT, 'blocked'); END");

        assertThrows(IllegalStateException.class,
                () -> SeasonReset.apply(database, dataDirectory, saves, server, server));

        assertEquals(Optional.of(wipeId), archive.completed(),
                "A failed reset must leave the archive pending");
        assertEquals(1L, count(database, "places"), "A failed reset must keep the old progress");
        assertEquals(1L, count(database, "restrictions"),
                "A failed reset must keep moderation entries");

        database.execute("DROP TRIGGER reject_places_delete");
        SeasonReset.apply(database, dataDirectory, saves, server, server);

        assertTrue(archive.completed().isEmpty(), "A committed reset must acknowledge the archive");
        assertEquals(0L, count(database, "places"), "The old seasonal progress must be gone");
        assertEquals(1L, count(database, "restrictions"),
                "Moderation entries must survive the reset");

        database.execute("INSERT INTO places(name) VALUES('new-season-progress')");
        Path newProgress = world.resolve("new-progress.sav");
        Files.writeString(newProgress, "progress");

        SeasonReset.apply(database, dataDirectory, saves, server, server);

        assertEquals(1L, count(database, "places"),
                "A repeated boot must not clear progress made after the reset");
        assertTrue(Files.isRegularFile(newProgress),
                "A repeated boot must not touch the new world");
        assertTrue(Files.isRegularFile(newWorldFile),
                "A repeated boot must not archive the new world again");
    }

    private static void createSchema(SqliteDatabase database) {
        for (String table : SEASONAL_TABLES) {
            database.execute("CREATE TABLE " + table + "(name TEXT PRIMARY KEY)");
            database.execute("INSERT INTO " + table + "(name) VALUES('seed')");
        }
        for (String table : KEPT_TABLES) {
            database.execute("CREATE TABLE " + table + "(name TEXT PRIMARY KEY)");
            database.execute("INSERT INTO " + table + "(name) VALUES('kept')");
        }
    }

    private static long count(SqliteDatabase database, String table) {
        return database.queryValue("SELECT COUNT(*) FROM " + table, Long.class).orElse(0L);
    }

    private static boolean isBackupFile(Path path) {
        return path.getFileName().toString().endsWith(".sqlite");
    }
}
