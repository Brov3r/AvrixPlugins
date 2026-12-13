package io.github.brov3r.survivex.world;

import com.avrix.api.database.SqliteDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Resets the seasonal player data of a world after the world folder was archived for a new season.
 * <p>
 * The reset runs once per completed archive. A journal table records the archive identifier in the
 * same transaction that clears the seasonal tables, so a crash between clearing and acknowledging
 * the archive never clears the same season twice. The database is copied with {@code VACUUM INTO}
 * before anything is removed, and every attempt uses a fresh file name so a failed attempt can never
 * overwrite an earlier backup.
 */
public final class SeasonReset {

    private static final Logger LOGGER = LoggerFactory.getLogger(SeasonReset.class);

    private static final String JOURNAL_TABLE = "season_resets";
    private static final int MAX_NAME_ATTEMPTS = 32;

    private static final List<String> SEASONAL_TABLES = List.of(
            "referral_links",
            "kit_claims",
            "daily_streaks",
            "promo_redemptions",
            "promo_accounts",
            "promo_codes",
            "referral_codes",
            "homes",
            "places",
            "players");

    private static final String CREATE_JOURNAL = "CREATE TABLE IF NOT EXISTS " + JOURNAL_TABLE + "("
            + "archive_id TEXT PRIMARY KEY,"
            + "completed_at INTEGER NOT NULL)";
    private static final String SELECT_COMPLETED =
            "SELECT 1 FROM " + JOURNAL_TABLE + " WHERE archive_id = ?";
    private static final String INSERT_COMPLETED =
            "INSERT INTO " + JOURNAL_TABLE + "(archive_id, completed_at) VALUES(?, ?)";
    private static final String SELECT_TABLE =
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?";

    /**
     * Prevents instantiation of the static reset entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private SeasonReset() {
        throw new UnsupportedOperationException("This is an entrypoint class and cannot be instantiated.");
    }

    /**
     * Applies a pending season reset for the world that has just been archived.
     * <p>
     * The reset is refused, without touching the database, when the running world is not the season
     * server, because the archive belongs to a different server. When no archive has completed, the
     * method also returns without work. The archive is acknowledged only after the clearing
     * transaction committed, so a crash keeps the archive pending for the next start.
     *
     * @param database      open database of the current world
     * @param dataDirectory directory that stores the database backup files
     * @param saves         save directory that contains the completed world archive
     * @param serverName    name of the season server that owns the reset
     * @param worldName     name of the world that has just been loaded
     * @throws NullPointerException  if any argument is {@code null}
     * @throws IllegalStateException if the backup, the journal or the clearing transaction fails
     */
    public static void apply(SqliteDatabase database, Path dataDirectory, Path saves,
                             String serverName, String worldName) {
        Objects.requireNonNull(database, "Database cannot be null");
        Objects.requireNonNull(dataDirectory, "Data directory cannot be null");
        Objects.requireNonNull(saves, "Save directory cannot be null");
        Objects.requireNonNull(serverName, "Server name cannot be null");
        Objects.requireNonNull(worldName, "World name cannot be null");

        if (!worldName.equals(serverName)) {
            LOGGER.info("Skipping the season reset: world '{}' is not the season server '{}'",
                    worldName, serverName);
            return;
        }

        try {
            WipeArchive archive = new WipeArchive(saves, serverName);
            Optional<UUID> completed = archive.completed();
            if (completed.isEmpty()) {
                return;
            }
            UUID archiveId = completed.get();
            reset(database, dataDirectory, archiveId);
            archive.acknowledge(archiveId);
            LOGGER.info("Acknowledged the completed season archive {}", archiveId);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to finish the season reset for world " + worldName, ex);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Failed to finish the season reset for world " + worldName, ex);
        }
    }

    /**
     * Clears the seasonal tables once for the given archive and records the archive in the journal.
     * <p>
     * A journal lookup is performed before the backup so a repeated invocation does not create
     * another copy. The lookup and the journal insert are repeated inside the clearing transaction,
     * which makes a concurrent or repeated invocation harmless. The backup is stored under a fresh,
     * non-existing name on every attempt, so a retry after a crash never overwrites an older copy.
     *
     * @param database      open database of the current world
     * @param dataDirectory directory that stores the database backup files
     * @param archiveId     identifier of the completed archive
     * @return path of the backup created by this call, or empty when the archive was already reset
     * @throws NullPointerException  if any argument is {@code null}
     * @throws IllegalStateException if the backup or the clearing transaction fails
     */
    static Optional<Path> reset(SqliteDatabase database, Path dataDirectory, UUID archiveId) {
        Objects.requireNonNull(database, "Database cannot be null");
        Objects.requireNonNull(dataDirectory, "Data directory cannot be null");
        Objects.requireNonNull(archiveId, "Archive id cannot be null");

        String id = archiveId.toString();
        try {
            database.execute(CREATE_JOURNAL);
            if (database.exists(SELECT_COMPLETED, id)) {
                LOGGER.info("The season reset for archive {} is already recorded", id);
                return Optional.empty();
            }

            Path backup = backup(database, dataDirectory, archiveId);
            database.inTransaction(session -> {
                if (!session.exists(SELECT_COMPLETED, id)) {
                    for (String table : SEASONAL_TABLES) {
                        if (session.exists(SELECT_TABLE, table)) {
                            session.execute("DELETE FROM " + table);
                        }
                    }
                    session.execute(INSERT_COMPLETED, id, System.currentTimeMillis());
                }
                return null;
            });
            LOGGER.info("Season reset for archive {} completed; backup stored at '{}'", id, backup);
            return Optional.of(backup);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to back up the world database for archive " + id, ex);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Failed to reset the season for archive " + id, ex);
        }
    }

    /**
     * Copies the database into a fresh file inside the data directory and moves it to a unique name.
     *
     * @param database      open database to copy
     * @param dataDirectory directory that stores the backup files
     * @param archiveId     identifier of the completed archive
     * @return path of the finished backup
     * @throws IOException if the directory cannot be created, the copy fails or the move fails
     */
    private static Path backup(SqliteDatabase database, Path dataDirectory, UUID archiveId) throws IOException {
        Files.createDirectories(dataDirectory);
        String prefix = "survivex-backup-" + archiveId + "-";
        Path temporary = uniquePath(dataDirectory, prefix, ".tmp");
        database.execute("VACUUM INTO ?", temporary.toString());
        Path backup = uniquePath(dataDirectory, prefix, ".sqlite");
        Files.move(temporary, backup, StandardCopyOption.ATOMIC_MOVE);
        return backup;
    }

    /**
     * Allocates a path inside the directory that does not exist yet.
     *
     * @param directory directory that receives the file
     * @param prefix    file name prefix
     * @param suffix    file name suffix, including the leading dot
     * @return non-existing path with a random name
     * @throws IOException if no non-existing name can be found
     */
    private static Path uniquePath(Path directory, String prefix, String suffix) throws IOException {
        for (int attempt = 0; attempt < MAX_NAME_ATTEMPTS; attempt++) {
            Path candidate = directory.resolve(prefix + UUID.randomUUID() + suffix);
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IOException("Could not allocate a unique backup file name in " + directory);
    }
}
