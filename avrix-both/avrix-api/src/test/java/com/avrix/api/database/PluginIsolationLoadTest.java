package com.avrix.api.database;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PluginIsolationLoadTest {
    private static final long TIMEOUT_SECONDS = 30;
    private static final int PLUGIN_COUNT = 12;
    private static final int PLAYERS = 1000;

    @TempDir
    Path directory;

    @Test
    void isolatesConcurrentManagedDatabases() throws Exception {
        List<PluginData> owners = new ArrayList<>();
        List<SqliteDatabase> databases = new ArrayList<>();
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try {
            for (int index = 0; index < PLUGIN_COUNT; index++) {
                PluginData owner = pluginData("isolated-" + index, createDirectory("plugin-" + index));
                SqliteDatabase database = Databases.open(owner, "activity");
                database.execute("CREATE TABLE activity (player_id INTEGER PRIMARY KEY, "
                        + "marker TEXT NOT NULL)");
                owners.add(owner);
                databases.add(database);
            }

            databases.getFirst().submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            List<Integer> ids = IntStream.rangeClosed(1, PLAYERS).boxed().toList();
            List<CompletableFuture<int[]>> batches = new ArrayList<>();
            for (int index = 0; index < PLUGIN_COUNT; index++) {
                String marker = "plugin-" + index;
                batches.add(databases.get(index).batchAsync(
                        "INSERT INTO activity (player_id, marker) VALUES (?, ?)", ids,
                        playerId -> new Object[]{playerId, marker}));
            }
            CompletableFuture<int[]> firstBatch = batches.getFirst();

            try {
                for (int index = 1; index < PLUGIN_COUNT; index++) {
                    assertThat(batches.get(index).get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                            .hasSize(PLAYERS);
                }
                assertThat(firstBatch).isNotDone();
            } finally {
                releaseWorker.countDown();
            }

            assertThat(firstBatch.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).hasSize(PLAYERS);

            for (PluginData owner : owners) {
                Databases.closeAll(owner);
            }

            for (int index = 0; index < PLUGIN_COUNT; index++) {
                String marker = "plugin-" + index;
                try (SqliteDatabase reopened = Databases.open(owners.get(index), "activity")) {
                    assertThat(reopened.queryValue("SELECT COUNT(*) FROM activity", Integer.class))
                            .contains(PLAYERS);
                    assertThat(reopened.query("SELECT DISTINCT marker FROM activity",
                            row -> row.getString(1))).containsExactly(marker);
                }
            }
        } finally {
            releaseWorker.countDown();
            Databases.shutdown();
        }
    }

    private Path createDirectory(String name) throws Exception {
        return Files.createDirectories(directory.resolve(name));
    }

    private static PluginData pluginData(String id, Path dataDirectory) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(dataDirectory));
        return data;
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Latch was never released");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a latch", exception);
        }
    }
}
