package com.avrix.api.data;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class DataFanoutTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataFanoutTest.class);
    private static final String SCOPE = "player";
    private static final int PLAYERS = 500;
    private static final int KEYS_PER_SCOPE = 10;
    private static final int LOAD_BATCH = 32;
    private static final int REMOVED_KEYS_PER_SCOPE = 5;
    private static final int MISSING = -1;
    private static final int CHANGED_EVEN_BASE = 1_000_000;
    private static final int CHANGED_ODD_BASE = 2_000_000;
    private static final long TIMEOUT_SECONDS = 60;

    @TempDir
    Path directory;

    @Test
    void persistsChangesAndRemovalsAcrossManyPlayersAndKeys() throws Exception {
        Path file = directory.resolve("fanout.db");
        int initialKeys = PLAYERS * KEYS_PER_SCOPE;
        long firstFlushMicros;
        long secondFlushMicros;

        SqliteDatabase database = SqliteDatabase.open(file);
        try {
            DataStore store = new DataStore(database);
            try {
                PersistentData[] players = loadAll(store);
                for (int player = 0; player < PLAYERS; player++) {
                    for (int key = 0; key < KEYS_PER_SCOPE; key++) {
                        players[player].set(keyName(key), initialValue(player, key));
                    }
                }

                long firstStartedAt = System.nanoTime();
                await(store.flushAsync());
                firstFlushMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - firstStartedAt);

                for (int player = 0; player < PLAYERS; player++) {
                    for (int key = 0; key < KEYS_PER_SCOPE; key++) {
                        if (player % 2 == 0) {
                            players[player].set(keyName(key), changedValue(player, key));
                        } else if (key < REMOVED_KEYS_PER_SCOPE) {
                            players[player].remove(keyName(key));
                        } else {
                            players[player].set(keyName(key), changedOddValue(player, key));
                        }
                    }
                }

                long secondStartedAt = System.nanoTime();
                await(store.flushAsync());
                secondFlushMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - secondStartedAt);
            } finally {
                await(store.closeAsync());
            }
        } finally {
            await(database.closeAsync());
        }

        SqliteDatabase reopened = SqliteDatabase.open(file);
        try {
            DataStore reopenedStore = new DataStore(reopened);
            try {
                PersistentData[] players = loadAll(reopenedStore);
                for (int player = 0; player < PLAYERS; player++) {
                    assertPersisted(players[player], player);
                }
            } finally {
                await(reopenedStore.closeAsync());
            }
        } finally {
            await(reopened.closeAsync());
        }

        LOGGER.info("DATA_LOAD players={} initialKeys={} firstFlushMicros={} secondFlushMicros={}",
                PLAYERS, initialKeys, firstFlushMicros, secondFlushMicros);
    }

    private static PersistentData[] loadAll(DataStore store) throws Exception {
        PersistentData[] players = new PersistentData[PLAYERS];
        List<CompletableFuture<PersistentData>> queued = new ArrayList<>(LOAD_BATCH);
        for (int player = 0; player < PLAYERS; player++) {
            queued.add(store.load(SCOPE, playerId(player)));
            if (queued.size() == LOAD_BATCH || player == PLAYERS - 1) {
                List<PersistentData> loaded = awaitAll(queued);
                int first = player - loaded.size() + 1;
                for (int offset = 0; offset < loaded.size(); offset++) {
                    players[first + offset] = loaded.get(offset);
                }
                queued.clear();
            }
        }
        return players;
    }

    private static void assertPersisted(PersistentData data, int player) {
        for (int key = 0; key < KEYS_PER_SCOPE; key++) {
            String name = keyName(key);
            if (player % 2 == 0) {
                assertThat(data.has(name)).as("even player %s keeps %s", player, name).isTrue();
                assertThat(data.getInt(name, MISSING))
                        .as("even player %s value of %s", player, name)
                        .isEqualTo(changedValue(player, key));
            } else if (key < REMOVED_KEYS_PER_SCOPE) {
                assertThat(data.has(name)).as("odd player %s removed %s", player, name).isFalse();
                assertThat(data.getInt(name, MISSING))
                        .as("removed key %s of player %s", name, playerId(player))
                        .isEqualTo(MISSING);
            } else {
                assertThat(data.has(name)).as("odd player %s keeps %s", player, name).isTrue();
                assertThat(data.getInt(name, MISSING))
                        .as("odd player %s changed %s", player, name)
                        .isEqualTo(changedOddValue(player, key));
            }
        }
    }

    private static String playerId(int player) {
        return "p" + player;
    }

    private static String keyName(int key) {
        return "k" + key;
    }

    private static int initialValue(int player, int key) {
        return player * KEYS_PER_SCOPE + key;
    }

    private static int changedValue(int player, int key) {
        return CHANGED_EVEN_BASE + initialValue(player, key);
    }

    private static int changedOddValue(int player, int key) {
        return CHANGED_ODD_BASE + initialValue(player, key);
    }

    private static <T> List<T> awaitAll(List<CompletableFuture<T>> futures) throws Exception {
        List<T> values = new ArrayList<>(futures.size());
        for (CompletableFuture<T> future : futures) {
            values.add(await(future));
        }
        return values;
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
