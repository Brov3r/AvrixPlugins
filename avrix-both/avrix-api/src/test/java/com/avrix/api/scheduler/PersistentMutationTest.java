package com.avrix.api.scheduler;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that a public mutation does not disturb an in-flight one-shot run and that a saturated
 * storage queue reaches the caller instead of being retried forever.
 */
class PersistentMutationTest {

    private static final long TIMEOUT_SECONDS = 20L;
    private static final long TICK_STEP_MILLIS = 10_000L;
    private static final int RUN_BUDGET = 64;
    private static final int QUEUE_CAPACITY = 64;
    private static final String STORE = "avrix-storage";
    private static final String HANDLER_ID = "mutation-handler";

    @TempDir
    Path directory;

    @Test
    void duplicateScheduleFromTheHandlerDoesNotSuppressTheAckOrRunTwice() throws Exception {
        PluginData plugin = pluginData("duplicate-plugin", createDirectory("duplicate"));
        AtomicLong clock = new AtomicLong(TICK_STEP_MILLIS);
        CountDownLatch workerHeld = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicInteger callbacks = new AtomicInteger();
        AtomicReference<CompletableFuture<Boolean>> duplicate = new AtomicReference<>();
        AtomicReference<Throwable> handlerFailure = new AtomicReference<>();
        List<CompletableFuture<?>> queued = new ArrayList<>();

        try {
            SqliteDatabase store = Databases.open(plugin, STORE);
            PersistentScheduler scheduler = new PersistentScheduler(plugin, clock::get);
            try {
                PersistentTask task = PersistentTask.once("duplicate-schedule", HANDLER_ID, "payload",
                        Instant.EPOCH);
                scheduler.register(HANDLER_ID, received -> {
                    if (callbacks.incrementAndGet() == 1) {
                        try {
                            duplicate.set(scheduler.scheduleAsync(task));
                        } catch (RuntimeException exception) {
                            handlerFailure.compareAndSet(null, exception);
                        }
                    }
                });

                assertThat(await(scheduler.scheduleAsync(task))).isTrue();

                // The first tick starts the asynchronous load; the query is the barrier for the next tick.
                clock.addAndGet(TICK_STEP_MILLIS);
                scheduler.tick(RUN_BUDGET);
                await(scheduler.findAsync(task.id()));

                // Hold the only storage worker so the handler's duplicate schedule is pending at the ack.
                queued.add(store.submit(connection -> {
                    workerHeld.countDown();
                    try {
                        if (!releaseWorker.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("the storage worker was never released");
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("the storage worker was interrupted", exception);
                    }
                    return null;
                }));
                assertThat(workerHeld.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

                try {
                    clock.addAndGet(TICK_STEP_MILLIS);
                    assertThat(scheduler.tick(RUN_BUDGET)).isEqualTo(1);
                    assertThat(callbacks.get()).isEqualTo(1);
                    assertThat(duplicate.get()).isNotNull();
                    assertThat(duplicate.get().isDone()).isFalse();
                } finally {
                    releaseWorker.countDown();
                }

                awaitAll(queued);
                assertThat(await(duplicate.get())).isFalse();

                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
                boolean removed = false;
                while (!removed && System.nanoTime() < deadline) {
                    clock.addAndGet(TICK_STEP_MILLIS);
                    scheduler.tick(RUN_BUDGET);
                    removed = isGone(scheduler, task.id());
                    if (!removed) {
                        pause();
                    }
                }

                assertThat(handlerFailure.get()).isNull();
                assertThat(callbacks.get()).isEqualTo(1);
                assertThat(removed)
                        .as("the stored task is acknowledged instead of running a second time")
                        .isTrue();
            } finally {
                scheduler.close();
            }
        } finally {
            releaseWorker.countDown();
            Databases.closeAll(plugin);
        }
    }

    @Test
    void cancelAsyncReportsQueueFullWhileTheWorkerAndQueueAreSaturated() throws Exception {
        PluginData plugin = pluginData("pressure-plugin", createDirectory("pressure"));
        AtomicLong clock = new AtomicLong(TICK_STEP_MILLIS);
        CountDownLatch workerHeld = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        List<CompletableFuture<?>> queued = new ArrayList<>();

        try {
            SqliteDatabase store = Databases.open(plugin, STORE);
            PersistentScheduler scheduler = new PersistentScheduler(plugin, clock::get);
            try {
                PersistentTask task = PersistentTask.once("pressure-cancel", HANDLER_ID, "payload",
                        Instant.EPOCH);
                assertThat(await(scheduler.scheduleAsync(task))).isTrue();

                try {
                    queued.add(store.submit(connection -> {
                        workerHeld.countDown();
                        try {
                            if (!releaseWorker.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("the storage worker was never released");
                            }
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("the storage worker was interrupted", exception);
                        }
                        return null;
                    }));
                    assertThat(workerHeld.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
                    for (int index = 0; index < QUEUE_CAPACITY; index++) {
                        CompletableFuture<?> filler = store.submit(connection -> null);
                        if (!filler.isCompletedExceptionally()) {
                            queued.add(filler);
                        }
                    }

                    ExecutionException failure = assertThrows(ExecutionException.class,
                            () -> scheduler.cancelAsync(task.id()).get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                    assertThat(failure.getCause()).isInstanceOf(DatabaseException.class);
                    assertThat(((DatabaseException) failure.getCause()).error())
                            .isEqualTo(DatabaseError.QUEUE_FULL);
                } finally {
                    releaseWorker.countDown();
                }

                awaitAll(queued);

                assertThat(await(scheduler.findAsync(task.id())))
                        .as("a rejected cancel must not remove the stored task")
                        .isPresent();
            } finally {
                scheduler.close();
            }
        } finally {
            releaseWorker.countDown();
            Databases.closeAll(plugin);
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

    private static boolean isGone(PersistentScheduler scheduler, String id) throws Exception {
        try {
            return await(scheduler.findAsync(id)).isEmpty();
        } catch (ExecutionException exception) {
            if (isQueueFull(exception.getCause())) {
                return false;
            }
            throw exception;
        }
    }

    private static boolean isQueueFull(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause instanceof DatabaseException database && database.error() == DatabaseError.QUEUE_FULL;
    }

    private static void pause() throws Exception {
        await(CompletableFuture.runAsync(() -> { },
                CompletableFuture.delayedExecutor(10, TimeUnit.MILLISECONDS)));
    }

    private static void awaitAll(List<CompletableFuture<?>> futures) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        for (CompletableFuture<?> future : futures) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) {
                throw new AssertionError("Timed out while draining the saturated storage queue");
            }
            future.get(remaining, TimeUnit.NANOSECONDS);
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
