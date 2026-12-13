package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqlSession;
import com.avrix.api.database.SqliteDatabase;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Owns the SQL statements used by the player-history service.
 * <p>
 * The store keeps playtime, last-seen times and the last death position in one row per normalized
 * account. Playtime writes can be batched asynchronously through the database worker, while rare
 * events such as a death or a logout use targeted statements. Kill and death counters are part of
 * the schema for future statistics, but this class does not change them yet.
 */
final class HistoryStore {

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS players("
            + "account TEXT PRIMARY KEY NOT NULL, "
            + "playtime_seconds INTEGER NOT NULL DEFAULT 0, "
            + "last_seen INTEGER, "
            + "death_time INTEGER, "
            + "death_x REAL, "
            + "death_y REAL, "
            + "death_z REAL, "
            + "zombie_kills INTEGER NOT NULL DEFAULT 0, "
            + "player_kills INTEGER NOT NULL DEFAULT 0, "
            + "deaths INTEGER NOT NULL DEFAULT 0)";
    private static final String CREATE_INDEX = "CREATE INDEX IF NOT EXISTS players_playtime_idx "
            + "ON players(playtime_seconds DESC, account ASC)";
    private static final String SELECT_PLAYTIMES = "SELECT account, playtime_seconds FROM players "
            + "WHERE playtime_seconds > 0";
    private static final String SELECT_PLAYTIME = "SELECT playtime_seconds FROM players WHERE account = ?";
    private static final String SELECT_LAST_SEEN = "SELECT last_seen FROM players "
            + "WHERE account = ? AND last_seen IS NOT NULL";
    private static final String SELECT_DEATH = "SELECT death_time, death_x, death_y, death_z FROM players "
            + "WHERE account = ? AND death_time IS NOT NULL";
    private static final String UPSERT_PLAYTIME = "INSERT INTO players(account, playtime_seconds) VALUES (?, ?) "
            + "ON CONFLICT(account) DO UPDATE SET "
            + "playtime_seconds = MAX(players.playtime_seconds, excluded.playtime_seconds)";
    private static final String UPSERT_LAST_SEEN = "INSERT INTO players(account, last_seen) VALUES (?, ?) "
            + "ON CONFLICT(account) DO UPDATE SET last_seen = excluded.last_seen";
    private static final String UPSERT_DEATH = "INSERT INTO players(account, death_time, death_x, death_y, death_z) "
            + "VALUES (?, ?, ?, ?, ?) ON CONFLICT(account) DO UPDATE SET "
            + "death_time = excluded.death_time, death_x = excluded.death_x, "
            + "death_y = excluded.death_y, death_z = excluded.death_z";

    private final SqliteDatabase database;

    /**
     * Creates the store and ensures the player-history schema exists.
     *
     * @param database open SQLite database owned by the plugin
     * @throws NullPointerException if the database is {@code null}
     */
    HistoryStore(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "History database cannot be null");
        database.execute(CREATE_TABLE);
        database.execute(CREATE_INDEX);
    }

    /**
     * Loads every account with a positive stored playtime.
     *
     * @return stored playtime in seconds by normalized account key
     */
    Map<String, Long> loadPlaytimes() {
        List<Map.Entry<String, Long>> rows = database.query(SELECT_PLAYTIMES,
                row -> Map.entry(row.getString(1), row.getLong(2)));
        Map<String, Long> playtimes = new LinkedHashMap<>(rows.size());
        for (Map.Entry<String, Long> row : rows) {
            if (row.getValue() > 0L) {
                playtimes.put(row.getKey(), row.getValue());
            }
        }
        return Map.copyOf(playtimes);
    }

    /**
     * Reads the stored playtime of one account.
     *
     * @param key normalized account key
     * @return stored playtime in whole seconds, or zero when the account has no row
     */
    long playtimeSeconds(String key) {
        if (key == null || key.isBlank()) {
            return 0L;
        }
        return database.queryValue(SELECT_PLAYTIME, Long.class, key)
                .map(value -> Math.max(0L, value))
                .orElse(0L);
    }

    /**
     * Returns the last stored logout time of an account.
     *
     * @param key normalized account key
     * @return logout time in epoch milliseconds, or empty when it was never stored
     */
    Optional<Long> lastSeen(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return database.queryValue(SELECT_LAST_SEEN, Long.class, key);
    }

    /**
     * Returns the last stored death of an account.
     *
     * @param key normalized account key
     * @return death metadata, or empty when the account has no recorded death
     */
    Optional<Death> lastDeath(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return database.queryOne(SELECT_DEATH, row -> new Death(
                row.getLong(1), row.getFloat(2), row.getFloat(3), row.getFloat(4)), key);
    }

    /**
     * Queues a batch of playtime totals on the database worker.
     * <p>
     * Only the supplied accounts are written. The returned future reports the transaction outcome
     * so the caller can retry the batch after a failure.
     *
     * @param seconds playtime in whole seconds by normalized account key
     * @return future completed when the batch has committed or failed
     */
    CompletableFuture<Void> savePlaytimes(Map<String, Long> seconds) {
        if (seconds == null || seconds.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        Map<String, Long> snapshot = Map.copyOf(seconds);
        return database.transactionAsync(session -> {
            writePlaytimes(session, snapshot);
            return null;
        });
    }

    /**
     * Writes a batch of playtime totals synchronously for the final shutdown drain.
     *
     * @param seconds playtime in whole seconds by normalized account key
     */
    void savePlaytimesNow(Map<String, Long> seconds) {
        if (seconds == null || seconds.isEmpty()) {
            return;
        }
        Map<String, Long> snapshot = Map.copyOf(seconds);
        database.inTransaction(session -> {
            writePlaytimes(session, snapshot);
            return null;
        });
    }

    /**
     * Upserts the logout time of the given accounts without touching their other columns.
     *
     * @param keys normalized account keys to update
     * @param time logout time in epoch milliseconds
     */
    void saveLastSeen(Collection<String> keys, long time) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        List<String> snapshot = List.copyOf(keys);
        database.inTransaction(session -> {
            PlayerBatches.write(session, UPSERT_LAST_SEEN, snapshot, key -> new Object[]{key, time});
            return null;
        });
    }

    /**
     * Upserts the last death position and time of an account without touching its other columns.
     *
     * @param key  normalized account key
     * @param time death time in epoch milliseconds
     * @param x    death position on the x-axis
     * @param y    death position on the y-axis
     * @param z    death position on the z-axis
     */
    void saveDeath(String key, long time, float x, float y, float z) {
        Objects.requireNonNull(key, "Account key cannot be null");
        database.execute(UPSERT_DEATH, key, time, (double) x, (double) y, (double) z);
    }

    private static void writePlaytimes(SqlSession session, Map<String, Long> seconds) {
        PlayerBatches.write(session, UPSERT_PLAYTIME, seconds.entrySet(),
                entry -> new Object[]{entry.getKey(), Math.max(0L, entry.getValue())});
    }

    /**
     * Immutable snapshot of the last stored death of an account.
     *
     * @param time death time in epoch milliseconds
     * @param x    death position on the x-axis
     * @param y    death position on the y-axis
     * @param z    death position on the z-axis
     */
    record Death(long time, float x, float y, float z) {
    }
}
