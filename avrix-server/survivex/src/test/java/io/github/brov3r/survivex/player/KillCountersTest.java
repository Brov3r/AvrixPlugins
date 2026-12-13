package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies account aggregation, filtering and batched persistence of the kill counters.
 */
class KillCountersTest extends DatabaseTest {

    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(10);

    private final Object owner = new Object();
    private KillCounters counters;

    @AfterEach
    void stopCounters() {
        if (counters != null) {
            counters.stop();
            counters = null;
        }
    }

    @Test
    void aggregatesKillsAndDeathsByAccountKey(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("counters.db"));
        new HistoryStore(database);
        counters = new KillCounters(database);
        counters.start(owner);

        counters.countDeath("Alice", "Bob");
        counters.countDeath(" alice ", "BOB");
        counters.countDeath("Alice", "Alice");
        counters.countZombieKill("alice");

        assertEquals(new KillCounters.Counts(1L, 0L, 3L), counters.totals("ALICE"));
        assertEquals(new KillCounters.Counts(0L, 2L, 0L), counters.totals("bob"));
        assertEquals(KillCounters.Counts.ZERO, counters.totals("carol"));

        counters.flush();
        counters.awaitWrites(WRITE_TIMEOUT);

        assertArrayEquals(new long[]{1L, 0L, 3L}, countersIn(database, "alice"));
        assertArrayEquals(new long[]{0L, 2L, 0L}, countersIn(database, "bob"));
        assertEquals(new KillCounters.Counts(1L, 0L, 3L), counters.totals("Alice"));
    }

    @Test
    void ignoresBlankAccountsAndSelfKills(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("counters.db"));
        new HistoryStore(database);
        counters = new KillCounters(database);
        counters.start(owner);

        counters.countDeath(null, "bob");
        counters.countDeath("   ", "bob");
        counters.countDeath("bob", "bob");
        counters.countZombieKill(null);
        counters.countZombieKill(" ");
        KillCounters.recordZombieKill(null, null);

        assertEquals(new KillCounters.Counts(0L, 0L, 1L), counters.totals("bob"));
        assertEquals(KillCounters.Counts.ZERO, counters.totals("   "));

        counters.stop();
        counters = null;

        assertArrayEquals(new long[]{0L, 0L, 1L}, countersIn(database, "bob"));
        assertNull(countersIn(database, ""));
    }

    @Test
    void retriesFailedBatchOnNextFlush(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("counters.db"));
        new HistoryStore(database);
        counters = new KillCounters(database);
        counters.start(owner);

        counters.countZombieKill("alice");
        counters.countZombieKill("bob");
        database.execute("DROP TABLE players");
        counters.flush();
        counters.awaitWrites(WRITE_TIMEOUT);

        assertEquals(new KillCounters.Counts(1L, 0L, 0L), counters.totals("alice"));
        assertEquals(new KillCounters.Counts(1L, 0L, 0L), counters.totals("bob"));

        new HistoryStore(database);
        counters.flush();
        counters.awaitWrites(WRITE_TIMEOUT);

        assertArrayEquals(new long[]{1L, 0L, 0L}, countersIn(database, "alice"));
        assertArrayEquals(new long[]{1L, 0L, 0L}, countersIn(database, "bob"));
        assertEquals(new KillCounters.Counts(1L, 0L, 0L), counters.totals("alice"));
    }

    @Test
    void stopPersistsUnsavedCountersAndReloadsThem(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("counters.db"));
        new HistoryStore(database);
        counters = new KillCounters(database);
        counters.start(owner);

        counters.countDeath("carol", "dave");
        counters.stop();
        counters = null;

        assertArrayEquals(new long[]{0L, 0L, 1L}, countersIn(database, "carol"));
        assertArrayEquals(new long[]{0L, 1L, 0L}, countersIn(database, "dave"));

        KillCounters reloaded = new KillCounters(database);
        reloaded.start(owner);
        try {
            assertEquals(new KillCounters.Counts(0L, 0L, 1L), reloaded.totals("carol"));
            assertEquals(new KillCounters.Counts(0L, 1L, 0L), reloaded.totals("dave"));
        } finally {
            reloaded.stop();
        }
    }

    @Test
    void inFlightBatchCannotDoubleCountNewerTotals(@TempDir Path directory) throws Exception {
        SqliteDatabase database = open(directory.resolve("counters.db"));
        new HistoryStore(database);
        counters = new KillCounters(database);
        counters.start(owner);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> blocker = database.submit(connection -> {
            started.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("The database worker was not released");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while holding the database worker", ex);
            }
            return null;
        });
        assertTrue(started.await(10, TimeUnit.SECONDS), "The database worker did not start");

        counters.countZombieKill("alice");
        counters.flush();
        counters.countZombieKill("alice");
        counters.awaitWrites(Duration.ZERO);
        assertEquals(new KillCounters.Counts(2L, 0L, 0L), counters.totals("alice"));

        release.countDown();
        blocker.get(10, TimeUnit.SECONDS);
        counters.stop();
        counters = null;

        assertArrayEquals(new long[]{2L, 0L, 0L}, countersIn(database, "alice"));
    }

    private static long[] countersIn(SqliteDatabase database, String key) {
        List<long[]> rows = database.query(
                "SELECT zombie_kills, player_kills, deaths FROM players WHERE account = ?",
                row -> new long[]{row.getLong(1), row.getLong(2), row.getLong(3)}, key);
        return rows.isEmpty() ? null : rows.getFirst();
    }
}
