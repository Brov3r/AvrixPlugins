package com.avrix.api.data;

import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShutdownDrainTest {

    private static final String STORAGE_DATABASE = "avrix-storage";
    private static final String VALUE_KEY = "shutdown-drain";
    private static final int STALE_VALUE = 11;
    private static final int LATEST_VALUE = 42;
    private static final long TIMEOUT_SECONDS = 20;

    @TempDir
    Path directory;

    private boolean originalShuttingDown;

    @BeforeEach
    void rememberShutdownState() throws ReflectiveOperationException {
        originalShuttingDown = readShuttingDown();
    }

    @AfterEach
    void restoreShutdownState() throws ReflectiveOperationException {
        setShuttingDown(originalShuttingDown);
    }

    @Test
    void interruptedShutdownKeepsThePendingCloseForTheFollowingDatabasesShutdown() throws Exception {
        PluginData plugin = pluginData("shutdown-drain-plugin", createDirectory("drain"));
        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try {
            PersistentData server = await(Data.loadServerAsync(plugin));
            SqliteDatabase store = Databases.open(plugin, STORAGE_DATABASE);
            store.submit(connection -> {
                workerEntered.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerEntered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            server.set(VALUE_KEY, STALE_VALUE);
            // Queue the first flush behind the stalled worker so shutdown must drain a second cycle.
            CompletableFuture<Void> first = server.flushAsync();
            assertThat(first).isNotDone();

            server.set(VALUE_KEY, LATEST_VALUE);

            Thread.currentThread().interrupt();
            try {
                Data.shutdown();
            } finally {
                Thread.interrupted();
            }

            CompletableFuture<Void> closing = Data.closeAsync(plugin);
            assertThat(closing).isNotDone();

            // The same interrupt makes this drain return without waiting, while the close chain stays
            // attached to the retained data close.
            Thread.currentThread().interrupt();
            try {
                Databases.shutdown();
            } finally {
                Thread.interrupted();
            }
            assertThat(closing).isNotDone();
            releaseWorker.countDown();

            await(first);
            await(closing);
            await(store.closeAsync());
            setShuttingDown(false);

            PersistentData reopened = await(Data.loadServerAsync(plugin));
            assertThat(reopened.getInt(VALUE_KEY, -1)).isEqualTo(LATEST_VALUE);
        } finally {
            releaseWorker.countDown();
            setShuttingDown(originalShuttingDown);
            release(plugin);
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

    private static boolean readShuttingDown() throws ReflectiveOperationException {
        return shuttingDownField().getBoolean(null);
    }

    private static void setShuttingDown(boolean value) throws ReflectiveOperationException {
        shuttingDownField().setBoolean(null, value);
    }

    private static Field shuttingDownField() throws NoSuchFieldException {
        Field field = Data.class.getDeclaredField("shuttingDown");
        field.setAccessible(true);
        return field;
    }

    private static void release(PluginData plugin) throws Exception {
        try {
            await(Data.closeAsync(plugin));
        } finally {
            Databases.closeAll(plugin);
        }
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

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
