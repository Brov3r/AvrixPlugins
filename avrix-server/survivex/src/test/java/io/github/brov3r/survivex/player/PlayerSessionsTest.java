package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies session duration and counter deltas across slots, disconnects and reconnects.
 * <p>
 * The history service uses a controllable clock and a real kill-counter service, so the tests can
 * separate online time from offline gaps and confirm that a new login captures a fresh baseline
 * from counters that were counted before the connection.
 */
class PlayerSessionsTest extends DatabaseTest {

    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final long HOUR = TimeUnit.HOURS.toNanos(1);

    @Test
    void reportsDurationAndDeltasSinceTheLatestLogin(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("sessions.db"));
        AtomicLong clock = new AtomicLong();
        Object owner = new Object();
        PlayerHistory history = new PlayerHistory(database, clock::get);
        KillCounters counters = new KillCounters(database);
        counters.start(owner);
        history.start(new CommandBook(owner, CommentedConfigurationNode.root()));
        history.bindCounters(counters);
        try {
            counters.countZombieKill("alice");
            counters.countDeath("alice", "bob");

            history.connected("Alice");
            assertEquals(new PlayerHistory.SessionData(0L, 0L, 0L, 0L), history.session("alice").orElseThrow(),
                    "A login must capture the already counted totals as a zero delta baseline");

            clock.addAndGet(2 * MINUTE);
            counters.countZombieKill("alice");
            counters.countDeath("alice", "bob");
            assertEquals(new PlayerHistory.SessionData(2 * MINUTE, 1L, 0L, 1L),
                    history.session("ALICE").orElseThrow());

            history.connected("alice");
            clock.addAndGet(MINUTE);
            counters.countZombieKill("alice");
            assertEquals(new PlayerHistory.SessionData(3 * MINUTE, 2L, 0L, 1L),
                    history.session("alice").orElseThrow(),
                    "Another slot of the same login must not reset the session");
        } finally {
            release(history, counters, owner);
        }
    }

    @Test
    void endsTheSessionOnTheLastDisconnectAndStartsANewOneOnReconnect(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("sessions.db"));
        AtomicLong clock = new AtomicLong();
        Object owner = new Object();
        PlayerHistory history = new PlayerHistory(database, clock::get);
        KillCounters counters = new KillCounters(database);
        counters.start(owner);
        history.start(new CommandBook(owner, CommentedConfigurationNode.root()));
        history.bindCounters(counters);
        try {
            history.connected("alice");
            history.connected("alice");
            clock.addAndGet(HOUR);
            counters.countZombieKill("alice");

            history.disconnected("alice");
            assertTrue(history.session("alice").isPresent(),
                    "Releasing one of two slots must keep the session running");

            history.disconnected("alice");
            assertTrue(history.session("alice").isEmpty(),
                    "The session must end when its last slot disconnects");

            clock.addAndGet(3 * HOUR);
            counters.countZombieKill("alice");
            history.connected("alice");
            assertEquals(new PlayerHistory.SessionData(0L, 0L, 0L, 0L), history.session("alice").orElseThrow(),
                    "A reconnect must start a new session and a new baseline after the offline gap");

            clock.addAndGet(30 * MINUTE);
            counters.countZombieKill("alice");
            assertEquals(new PlayerHistory.SessionData(30 * MINUTE, 1L, 0L, 0L),
                    history.session("alice").orElseThrow());
        } finally {
            release(history, counters, owner);
        }
    }

    @Test
    void ignoresUnknownBlankAndDisconnectedSessions(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("sessions.db"));
        AtomicLong clock = new AtomicLong();
        Object owner = new Object();
        PlayerHistory history = new PlayerHistory(database, clock::get);
        KillCounters counters = new KillCounters(database);
        counters.start(owner);
        history.start(new CommandBook(owner, CommentedConfigurationNode.root()));
        history.bindCounters(counters);
        try {
            assertTrue(history.session("ghost").isEmpty());
            assertTrue(history.session(null).isEmpty());
            assertTrue(history.session("   ").isEmpty());

            history.disconnected("ghost");
            history.disconnected(null);
            assertTrue(history.session("ghost").isEmpty(),
                    "A disconnect without a matching connect must be ignored");
        } finally {
            release(history, counters, owner);
        }
    }

    @Test
    void backupCheckpointQueuesRowsChangedDuringAnInFlightCounterBatch(@TempDir Path directory) throws Exception {
        SqliteDatabase database = open(directory.resolve("sessions.db"));
        AtomicLong clock = new AtomicLong();
        Object owner = new Object();
        PlayerHistory history = new PlayerHistory(database, clock::get);
        KillCounters counters = new KillCounters(database);
        counters.start(owner);
        history.start(new CommandBook(owner, CommentedConfigurationNode.root()));
        history.bindCounters(counters);
        try {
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
            history.connected("alice");
            counters.countZombieKill("alice");
            clock.addAndGet(TimeUnit.SECONDS.toNanos(90));

            CompletableFuture<Void> checkpoint = history.checkpointForBackup(counters);

            release.countDown();
            blocker.get(10, TimeUnit.SECONDS);
            checkpoint.get(10, TimeUnit.SECONDS);
            database.submit(connection -> null).join();

            List<long[]> rows = database.query(
                    "SELECT zombie_kills, playtime_seconds FROM players WHERE account = ?",
                    row -> new long[]{row.getLong(1), row.getLong(2)}, "alice");
            assertArrayEquals(new long[]{2L, 90L}, rows.getFirst(),
                    "The checkpoint must queue rows that changed during an in-flight counter batch");
            assertEquals(new PlayerHistory.SessionData(TimeUnit.SECONDS.toNanos(90), 1L, 0L, 0L),
                    history.session("alice").orElseThrow(),
                    "The checkpoint must not reset the running session baseline");
        } finally {
            release(history, counters, owner);
        }
    }

    @Test
    void backupCheckpointFailsOnAsyncWriteAndRecoversForTheNextBackup(@TempDir Path directory) throws Exception {
        SqliteDatabase database = open(directory.resolve("sessions.db"));
        AtomicLong clock = new AtomicLong();
        Object owner = new Object();
        PlayerHistory history = new PlayerHistory(database, clock::get);
        KillCounters counters = new KillCounters(database);
        counters.start(owner);
        history.start(new CommandBook(owner, CommentedConfigurationNode.root()));
        history.bindCounters(counters);
        try {
            counters.countZombieKill("alice");
            history.connected("alice");
            clock.addAndGet(TimeUnit.SECONDS.toNanos(90));

            database.execute("CREATE TRIGGER fail_alice_insert BEFORE INSERT ON players "
                    + "WHEN NEW.account = 'alice' BEGIN SELECT RAISE(ABORT, 'checkpoint failure'); END");
            database.execute("CREATE TRIGGER fail_alice_update BEFORE UPDATE ON players "
                    + "WHEN NEW.account = 'alice' BEGIN SELECT RAISE(ABORT, 'checkpoint failure'); END");

            CompletableFuture<Void> failed = history.checkpointForBackup(counters);
            assertThrows(ExecutionException.class, () -> failed.get(10, TimeUnit.SECONDS),
                    "The backup must be rejected when an asynchronous checkpoint write fails");

            database.execute("DROP TRIGGER fail_alice_insert");
            database.execute("DROP TRIGGER fail_alice_update");

            history.checkpointForBackup(counters).get(10, TimeUnit.SECONDS);
            List<long[]> rows = database.query(
                    "SELECT zombie_kills, playtime_seconds FROM players WHERE account = ?",
                    row -> new long[]{row.getLong(1), row.getLong(2)}, "alice");
            assertArrayEquals(new long[]{1L, 90L}, rows.getFirst(),
                    "A failed checkpoint must restore its rows for the next backup");
        } finally {
            release(history, counters, owner);
        }
    }

    /**
     * Stops both services and removes the commands registered by the history start.
     *
     * @param history  started history service
     * @param counters started counter service
     * @param owner    registration owner of the commands
     */
    private static void release(PlayerHistory history, KillCounters counters, Object owner) {
        history.stop();
        counters.stop();
        CommandManager.unregisterAll(owner);
    }
}
