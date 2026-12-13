package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that playtime batches larger than one database batch are split and stay atomic.
 */
class HistoryStoreBatchingTest extends DatabaseTest {

    private static final long TIMEOUT_SECONDS = 10L;

    @Test
    void persistsPlaytimesAcrossManyChunks(@TempDir Path directory) throws Exception {
        SqliteDatabase database = open(directory.resolve("history.db"));
        HistoryStore store = new HistoryStore(database);
        Map<String, Long> playtimes = playtimes(5_000);

        store.savePlaytimes(playtimes).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertEquals(playtimes, store.loadPlaytimes());
    }

    @Test
    void rollsBackEveryChunkWhenALaterChunkFails(@TempDir Path directory) throws Exception {
        SqliteDatabase database = open(directory.resolve("history.db"));
        HistoryStore store = new HistoryStore(database);
        database.execute("CREATE TRIGGER players_limit BEFORE INSERT ON players "
                + "WHEN (SELECT COUNT(*) FROM players) >= 4096 "
                + "BEGIN SELECT RAISE(ABORT, 'too many rows'); END");

        Map<String, Long> playtimes = playtimes(4_097);

        assertThrows(ExecutionException.class, () ->
                store.savePlaytimes(playtimes).get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertTrue(store.loadPlaytimes().isEmpty(), "A failed later chunk must roll back earlier chunks");
    }

    private static Map<String, Long> playtimes(int accounts) {
        Map<String, Long> playtimes = new HashMap<>(accounts);
        for (int index = 0; index < accounts; index++) {
            playtimes.put("account-" + index, (long) (index + 1));
        }
        return playtimes;
    }
}
