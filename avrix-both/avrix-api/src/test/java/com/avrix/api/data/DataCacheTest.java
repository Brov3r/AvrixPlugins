package com.avrix.api.data;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.DatabaseOptions;
import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DataCacheTest {

    private static final long TIMEOUT_SECONDS = 20;
    private static final int BULK_HANDLES = 4094;

    @TempDir
    Path directory;

    private SqliteDatabase database;

    @AfterEach
    void closeDatabase() {
        if (database != null) {
            database.close();
            database = null;
        }
    }

    @Test
    void evictsCleanHandlesWhileKeepingDirtyOnesBeyondTheBound() throws Exception {
        DataStore store = openStore();
        PersistentData dirty = load(store, "player", "dirty");
        dirty.set("value", 11);
        PersistentData cold = load(store, "player", "cold");

        for (int index = 0; index < BULK_HANDLES; index++) {
            load(store, "player", "bulk-" + index);
        }

        assertThat(store.cached("player", "dirty")).isSameAs(dirty);
        assertThat(load(store, "player", "dirty")).isSameAs(dirty);
        load(store, "player", "additional");

        assertThat(store.cached("player", "dirty")).isSameAs(dirty);
        assertThat(dirty.getInt("value", -1)).isEqualTo(11);
        assertThat(store.cached("player", "cold")).isNull();
        assertThatThrownBy(() -> cold.set("value", 2)).isInstanceOf(IllegalStateException.class);

        PersistentData fresh = load(store, "player", "cold");
        assertThat(fresh).isNotSameAs(cold);
        fresh.set("value", 2);

        await(dirty.flushAsync());
        PersistentData reloaded = load(reopenStore(), "player", "dirty");

        assertThat(reloaded.getInt("value", -1)).isEqualTo(11);
    }

    @Test
    void cancellingACopiedFlushDoesNotCancelTheSharedFlush() throws Exception {
        DataStore store = openStore();
        PersistentData handle = load(store, "cancel", "id");
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try {
            handle.set("value", 73L);
            database.submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Void> first = handle.flushAsync();
            CompletableFuture<Void> second = handle.flushAsync();

            assertThat(first.cancel(true)).isTrue();
            assertThat(second.isDone()).isFalse();

            releaseWorker.countDown();

            await(second);
            assertThat(second.isDone()).isTrue();
            assertThat(second.isCompletedExceptionally()).isFalse();
        } finally {
            releaseWorker.countDown();
        }

        PersistentData reloaded = load(reopenStore(), "cancel", "id");

        assertThat(reloaded.getLong("value", -1L)).isEqualTo(73L);
    }

    @Test
    void closeAsyncWaitsForQueueSpaceWhileSaturated() throws Exception {
        database = SqliteDatabase.open(directory.resolve("data.db"),
                DatabaseOptions.builder().queueCapacity(1).build());
        DataStore store = new DataStore(database);
        PersistentData handle = load(store, "close", "saturated");
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        CompletableFuture<Void> closed = null;

        try {
            handle.set("value", 91L);
            database.submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            database.submit(connection -> null);

            ExecutionException flushFailure = assertThrows(ExecutionException.class,
                    () -> await(handle.flushAsync()));
            Throwable cause = flushFailure.getCause();
            while (cause instanceof CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            assertThat(cause).isInstanceOf(DatabaseException.class);
            assertThat(((DatabaseException) cause).error()).isEqualTo(DatabaseError.QUEUE_FULL);

            CompletableFuture<CompletableFuture<Void>> closing = CompletableFuture.supplyAsync(
                    store::closeAsync, caller);
            closed = closing.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(closed.isDone()).isFalse();
        } finally {
            releaseWorker.countDown();
            caller.shutdownNow();
        }

        await(closed);
        PersistentData reloaded = load(reopenStore(), "close", "saturated");

        assertThat(reloaded.getLong("value", -1L)).isEqualTo(91L);
    }

    private DataStore openStore() {
        database = SqliteDatabase.open(directory.resolve("data.db"));
        return new DataStore(database);
    }

    private DataStore reopenStore() {
        closeDatabase();
        return openStore();
    }

    private static PersistentData load(DataStore store, String scope, String id) throws Exception {
        return await(store.load(scope, id));
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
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
