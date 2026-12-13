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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that a persistent scheduler retries a rejected completion acknowledgement and still runs
 * the handler of a one-shot task exactly once.
 */
class PersistentAckTest {

    private static final long TIMEOUT_SECONDS = 20L;
    private static final long TICK_STEP_MILLIS = 10_000L;
    private static final int MAX_TICKS = 30;
    private static final int RUN_BUDGET = 64;
    private static final int QUEUE_CAPACITY = 64;
    private static final String STORE = "avrix-storage";
    private static final String TASK_ID = "ack-retry";
    private static final String HANDLER_ID = "ack-probe";

    @TempDir
    Path directory;

    @Test
    void retriesTheCompletionAckAfterTheQueueDrainsWithoutRunningTheHandlerTwice() throws Exception {
        PluginData plugin = pluginData("ack-plugin", createDirectory("ack"));
        AtomicLong clock = new AtomicLong(TICK_STEP_MILLIS);
        CountDownLatch workerHeld = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicInteger callbacks = new AtomicInteger();
        AtomicReference<String> deliveredId = new AtomicReference<>();
        AtomicReference<Throwable> handlerFailure = new AtomicReference<>();
        List<CompletableFuture<?>> queued = new ArrayList<>();

        try {
            SqliteDatabase store = Databases.open(plugin, STORE);
            PersistentScheduler scheduler = new PersistentScheduler(plugin, clock::get);
            try {
                scheduler.register(HANDLER_ID, task -> {
                    deliveredId.set(task.id());
                    if (callbacks.incrementAndGet() > 1) {
                        return;
                    }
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
                        if (!workerHeld.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("the storage worker never started the blocking task");
                        }
                        for (int index = 0; index < QUEUE_CAPACITY; index++) {
                            CompletableFuture<?> filler = store.submit(connection -> null);
                            // An immediate rejection means the queue is already full, which is the state under test.
                            if (!filler.isCompletedExceptionally()) {
                                queued.add(filler);
                            }
                        }
                        CompletableFuture<?> probe = store.submit(connection -> null);
                        if (!probe.isCompletedExceptionally()) {
                            queued.add(probe);
                            handlerFailure.compareAndSet(null,
                                    new IllegalStateException("the full storage queue accepted another submission"));
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        handlerFailure.compareAndSet(null, exception);
                    } catch (RuntimeException exception) {
                        // The scheduler logs and swallows handler failures, so surface it through an assertion.
                        handlerFailure.compareAndSet(null, exception);
                    }
                });

                assertThat(await(scheduler.scheduleAsync(
                        PersistentTask.once(TASK_ID, HANDLER_ID, "payload", Instant.EPOCH)))).isTrue();

                int processed = 0;
                try {
                    for (int attempt = 0; callbacks.get() == 0 && attempt < MAX_TICKS; attempt++) {
                        clock.addAndGet(TICK_STEP_MILLIS);
                        processed += scheduler.tick(RUN_BUDGET);
                        if (callbacks.get() == 0) {
                            // Fetches run on the storage worker, so the query is a barrier before the next tick.
                            await(scheduler.findAsync(TASK_ID));
                        }
                    }
                    assertThat(callbacks.get()).isEqualTo(1);
                    assertThat(processed)
                            .as("the total number of processed persistent tasks")
                            .isEqualTo(1);
                } finally {
                    releaseWorker.countDown();
                }

                awaitAll(queued);

                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
                boolean removed = false;
                while (!removed && System.nanoTime() < deadline) {
                    clock.addAndGet(TICK_STEP_MILLIS);
                    scheduler.tick(RUN_BUDGET);
                    removed = isGone(scheduler, TASK_ID);
                    if (!removed) {
                        pause();
                    }
                }

                assertThat(handlerFailure.get()).isNull();
                assertThat(deliveredId.get()).isEqualTo(TASK_ID);
                assertThat(callbacks.get()).isEqualTo(1);
                assertThat(removed)
                        .as("the completion acknowledgement is retried until the stored task is gone")
                        .isTrue();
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
