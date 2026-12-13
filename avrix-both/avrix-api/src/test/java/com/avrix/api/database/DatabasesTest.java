package com.avrix.api.database;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DatabasesTest {
    private static final String CREATE_VISITS = "CREATE TABLE visits (stamp INTEGER)";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void reusesTheSameHandleForTheSamePluginAndName() {
        Path dataDirectory = createDirectory("reuse");
        PluginData plugin = pluginData("reuse-plugin", dataDirectory);

        try {
            SqliteDatabase first = Databases.open(plugin, "visits");
            SqliteDatabase second = Databases.open(plugin, "visits");

            assertThat(second).isSameAs(first);
            first.execute(CREATE_VISITS);
            assertThat(dataDirectory.resolve("visits.db")).exists();
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void reusesOneHandleForConcurrentOpens() throws Exception {
        PluginData plugin = pluginData("concurrent-plugin", createDirectory("concurrent"));
        ExecutorService threads = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<CompletableFuture<SqliteDatabase>> opens = IntStream.range(0, 8)
                    .mapToObj(index -> CompletableFuture.supplyAsync(() -> {
                        awaitLatch(start);
                        return Databases.open(plugin, "visits");
                    }, threads))
                    .toList();
            start.countDown();

            SqliteDatabase first = opens.getFirst().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            for (CompletableFuture<SqliteDatabase> open : opens) {
                assertThat(open.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isSameAs(first);
            }
        } finally {
            Databases.shutdown();
            threads.shutdownNow();
        }
    }

    @Test
    void rejectsAnotherPluginForTheSameFile() {
        Path shared = createDirectory("shared");
        PluginData owner = pluginData("owner-plugin", shared);
        PluginData intruder = pluginData("intruder-plugin", shared);

        try {
            Databases.open(owner, "visits");

            assertThatThrownBy(() -> Databases.open(intruder, "visits"))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void rejectsConflictingOptionsForTheSameName() {
        PluginData plugin = pluginData("options-plugin", createDirectory("options"));
        DatabaseOptions first = DatabaseOptions.builder().queueCapacity(2).build();
        DatabaseOptions second = DatabaseOptions.builder().queueCapacity(3).build();

        try {
            Databases.open(plugin, "visits", first);

            assertThatThrownBy(() -> Databases.open(plugin, "visits", second))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void keepsPluginsInSeparateFiles() {
        PluginData left = pluginData("left-plugin", createDirectory("left"));
        PluginData right = pluginData("right-plugin", createDirectory("right"));

        try {
            SqliteDatabase leftHandle = Databases.open(left, "visits");
            SqliteDatabase rightHandle = Databases.open(right, "visits");

            leftHandle.execute(CREATE_VISITS);
            rightHandle.execute(CREATE_VISITS);
            leftHandle.execute("INSERT INTO visits (stamp) VALUES (?)", 1);
            rightHandle.execute("INSERT INTO visits (stamp) VALUES (?)", 2);

            assertThat(leftHandle).isNotSameAs(rightHandle);
            assertThat(stamps(leftHandle)).containsExactly(1);
            assertThat(stamps(rightHandle)).containsExactly(2);
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void closesOnlyTheHandlesOfTheGivenPlugin() {
        PluginData first = pluginData("first-plugin", createDirectory("first"));
        PluginData second = pluginData("second-plugin", createDirectory("second"));

        try {
            SqliteDatabase firstHandle = Databases.open(first, "visits");
            SqliteDatabase secondHandle = Databases.open(second, "visits");

            Databases.closeAll(first);

            assertThat(firstHandle.isOpen()).isFalse();
            assertThat(secondHandle.isOpen()).isTrue();
            assertThat(secondHandle.queryValue("SELECT COUNT(*) FROM sqlite_master", Integer.class))
                    .isPresent();
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void directCloseAllowsReopeningTheFile() {
        PluginData plugin = pluginData("closed-plugin", createDirectory("closed"));

        try {
            SqliteDatabase first = Databases.open(plugin, "visits");
            first.execute(CREATE_VISITS);
            first.close();

            SqliteDatabase reopened = Databases.open(plugin, "visits");

            assertThat(reopened).isNotSameAs(first);
            assertThat(reopened.isOpen()).isTrue();
            reopened.execute("INSERT INTO visits (stamp) VALUES (?)", 7);
            assertThat(stamps(reopened)).containsExactly(7);
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void rejectsReopenWhileTheClosedHandleIsDraining() throws Exception {
        PluginData plugin = pluginData("draining-plugin", createDirectory("draining"));
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        ExecutorService threads = Executors.newSingleThreadExecutor();

        try {
            SqliteDatabase database = Databases.open(plugin, "visits");
            database.submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            try {
                assertThat(database.closeAsync()).isNotDone();

                CompletableFuture<SqliteDatabase> reopen = CompletableFuture.supplyAsync(
                        () -> Databases.open(plugin, "visits"), threads);
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> reopen.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));

                assertThat(failure.getCause()).isInstanceOf(IllegalStateException.class);
            } finally {
                releaseWorker.countDown();
            }
        } finally {
            Databases.shutdown();
            threads.shutdownNow();
        }
    }

    @Test
    void shutdownClosesEveryHandleAndAllowsAFreshOpen() {
        PluginData first = pluginData("shutdown-first", createDirectory("shutdown-first"));
        PluginData second = pluginData("shutdown-second", createDirectory("shutdown-second"));
        SqliteDatabase firstHandle = Databases.open(first, "visits");
        SqliteDatabase secondHandle = Databases.open(second, "visits");

        Databases.shutdown();

        try {
            assertThat(firstHandle.isOpen()).isFalse();
            assertThat(secondHandle.isOpen()).isFalse();
            assertThat(Databases.open(first, "visits")).isNotSameAs(firstHandle);
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void rejectsTraversalAndBlankNames() {
        PluginData plugin = pluginData("names-plugin", createDirectory("names"));

        try {
            assertAll(
                    () -> assertThatThrownBy(() -> Databases.open(plugin, " "))
                            .isInstanceOf(IllegalArgumentException.class),
                    () -> assertThatThrownBy(() -> Databases.open(plugin, "../escape"))
                            .isInstanceOf(IllegalArgumentException.class)
            );
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void rejectsPluginsWithoutADataDirectory() {
        PluginData plugin = mock(PluginData.class);
        when(plugin.id()).thenReturn("missing-directory-plugin");
        when(plugin.getDataDirectory()).thenReturn(Optional.empty());

        try {
            DatabaseException failure = assertThrows(DatabaseException.class,
                    () -> Databases.open(plugin, "visits"));

            assertThat(failure.error()).isEqualTo(DatabaseError.UNAVAILABLE);
        } finally {
            Databases.shutdown();
        }
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(directory.resolve(name));
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create test data directory " + name, exception);
        }
    }

    private static PluginData pluginData(String id, Path dataDirectory) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(dataDirectory));
        return data;
    }

    private static List<Integer> stamps(SqliteDatabase database) {
        return database.query("SELECT stamp FROM visits ORDER BY stamp", row -> row.getInt(1));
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
