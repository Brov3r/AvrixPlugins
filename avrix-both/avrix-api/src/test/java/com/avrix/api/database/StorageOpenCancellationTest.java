package com.avrix.api.database;

import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StorageOpenCancellationTest {

    private static final String STORAGE_FILE = "avrix-storage.db";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void rejectsStorageOpenWhenTheOwnerClosesWhileTheDataDirectoryIsResolved() throws Exception {
        Path storageFile = directory.toRealPath().resolve(STORAGE_FILE);
        PluginData plugin = mock(PluginData.class);
        when(plugin.id()).thenReturn("closing-plugin");
        CountDownLatch directoryEntered = new CountDownLatch(1);
        CountDownLatch releaseDirectory = new CountDownLatch(1);
        when(plugin.getDataDirectory()).thenAnswer(invocation -> {
            directoryEntered.countDown();
            awaitLatch(releaseDirectory);
            return Optional.of(directory);
        });
        AtomicBoolean closedFlag = new AtomicBoolean();
        ExecutorService worker = Executors.newSingleThreadExecutor();

        try {
            CompletableFuture<SqliteDatabase> opening = CompletableFuture.supplyAsync(
                    () -> DatabaseRuntime.openStorage(plugin, closedFlag), worker);
            assertThat(directoryEntered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            closedFlag.set(true);
            Databases.closeAll(plugin);
            releaseDirectory.countDown();

            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> opening.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertThat(failure.getCause()).isInstanceOf(DatabaseException.class);
            assertThat(((DatabaseException) failure.getCause()).error()).isEqualTo(DatabaseError.CLOSED);
            assertThat(storageFile).doesNotExist();

            SqliteDatabase reopened = DatabaseRuntime.openStorage(plugin, new AtomicBoolean());
            assertThat(reopened.isOpen()).isTrue();
            assertThat(storageFile).exists();
        } finally {
            releaseDirectory.countDown();
            Databases.closeAll(plugin);
            worker.shutdownNow();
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
}
