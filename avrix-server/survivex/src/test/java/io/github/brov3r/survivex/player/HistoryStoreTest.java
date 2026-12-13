package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies SQL persistence and column isolation of the player-history store.
 */
class HistoryStoreTest extends DatabaseTest {

    private static final long TIMEOUT_SECONDS = 10L;

    @Test
    void persistsPlaytimeAcrossReopen(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("history.db");
        SqliteDatabase database = open(file);
        HistoryStore store = new HistoryStore(database);

        store.savePlaytimes(Map.of("alice", 3600L, "bob", 90L))
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertEquals(3600L, store.playtimeSeconds("alice"));
        assertEquals(90L, store.playtimeSeconds("bob"));
        assertEquals(0L, store.playtimeSeconds("carol"));

        SqliteDatabase reopened = open(file);
        HistoryStore reloaded = new HistoryStore(reopened);
        assertEquals(Map.of("alice", 3600L, "bob", 90L), reloaded.loadPlaytimes());
        assertEquals(3600L, reloaded.playtimeSeconds("alice"));
    }

    @Test
    void keepsLastSeenAndDeathWithoutOverwritingOtherColumns(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("history.db");
        SqliteDatabase database = open(file);
        HistoryStore store = new HistoryStore(database);
        store.savePlaytimes(Map.of("alice", 120L)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        store.saveLastSeen(List.of("alice", "bob"), 1_700_000_000_000L);
        store.saveDeath("alice", 1_700_000_001_000L, 10.5f, -20.25f, 3.75f);

        assertEquals(120L, store.playtimeSeconds("alice"));
        assertEquals(Optional.of(1_700_000_000_000L), store.lastSeen("alice"));
        HistoryStore.Death death = store.lastDeath("alice").orElseThrow();
        assertEquals(1_700_000_001_000L, death.time());
        assertEquals(10.5f, death.x(), 0.0001f);
        assertEquals(-20.25f, death.y(), 0.0001f);
        assertEquals(3.75f, death.z(), 0.0001f);

        assertEquals(0L, store.playtimeSeconds("bob"));
        assertTrue(store.lastDeath("bob").isEmpty());

        store.saveLastSeen(List.of("alice"), 1_700_000_002_000L);

        assertEquals(Optional.of(1_700_000_002_000L), store.lastSeen("alice"));
        assertEquals(120L, store.playtimeSeconds("alice"));
        assertTrue(store.lastDeath("alice").isPresent());
    }

    @Test
    void staleBatchCannotReduceStoredPlaytime(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("history.db");
        SqliteDatabase database = open(file);
        HistoryStore store = new HistoryStore(database);

        store.savePlaytimesNow(Map.of("alice", 120L));
        store.savePlaytimes(Map.of("alice", 60L)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertEquals(120L, store.playtimeSeconds("alice"));
        assertEquals(Map.of("alice", 120L), store.loadPlaytimes());

        SqliteDatabase reopened = open(file);
        assertEquals(120L, new HistoryStore(reopened).playtimeSeconds("alice"));
    }

    @Test
    void playerHistoryReadsPersistedPlaytimeWithNormalizedKey(@TempDir Path directory) throws Exception {
        SqliteDatabase database = open(directory.resolve("history.db"));
        HistoryStore store = new HistoryStore(database);
        store.savePlaytimes(Map.of("alice", 75L)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        PlayerHistory history = new PlayerHistory(database);

        assertEquals(75L, history.playtimeSeconds("  ALICE  "));
        assertEquals(0L, history.playtimeSeconds("   "));
    }

    @Test
    void finalDrainPersistsPlaytimeAndStatsColumnsDefaultToZero(@TempDir Path directory) {
        Path file = directory.resolve("history.db");
        SqliteDatabase database = open(file);
        HistoryStore store = new HistoryStore(database);

        store.savePlaytimesNow(Map.of("carol", 42L));

        SqliteDatabase reopened = open(file);
        HistoryStore reloaded = new HistoryStore(reopened);
        assertEquals(Map.of("carol", 42L), reloaded.loadPlaytimes());

        List<int[]> stats = reopened.query(
                "SELECT zombie_kills, player_kills, deaths FROM players WHERE account = ?",
                row -> new int[]{row.getInt(1), row.getInt(2), row.getInt(3)}, "carol");
        assertEquals(1, stats.size());
        assertArrayEquals(new int[]{0, 0, 0}, stats.getFirst());
    }
}
