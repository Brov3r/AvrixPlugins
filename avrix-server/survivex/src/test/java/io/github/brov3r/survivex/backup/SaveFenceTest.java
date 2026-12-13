package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that a save fence waits for the captured save task and two later player save iterations.
 */
class SaveFenceTest {

    @Test
    void waitsForQueuedSaveAndTwoPlayerCycles() throws Exception {
        SaveFence fence = new SaveFence(Duration.ofSeconds(5));
        long sequence = fence.onSaveQueued();
        fence.beginCapture();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = executor.submit(() -> {
                fence.await();
                return null;
            });

            assertThrows(TimeoutException.class, () -> waiting.get(100, TimeUnit.MILLISECONDS));

            fence.onSaveCompleted(sequence);
            assertThrows(TimeoutException.class, () -> waiting.get(100, TimeUnit.MILLISECONDS));

            fence.onCycleCompleted();
            assertThrows(TimeoutException.class, () -> waiting.get(100, TimeUnit.MILLISECONDS));

            fence.onCycleCompleted();
            waiting.get(2, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cyclesCompletedBeforeCaptureDoNotSatisfyTheFence() {
        SaveFence fence = new SaveFence(Duration.ofMillis(250));
        for (int cycle = 0; cycle < 5; cycle++) {
            fence.onCycleCompleted();
        }
        long sequence = fence.onSaveQueued();
        fence.beginCapture();
        fence.onSaveCompleted(sequence);
        fence.onCycleCompleted();

        assertThrows(IOException.class, fence::await);
    }

    @Test
    void doesNotWaitForSavesQueuedAfterCapture() throws IOException {
        SaveFence fence = new SaveFence(Duration.ofSeconds(2));
        long captured = fence.onSaveQueued();
        fence.beginCapture();
        // Queued after the capture, so the fence must not wait for this task.
        fence.onSaveQueued();
        fence.onSaveCompleted(captured);
        fence.onCycleCompleted();
        fence.onCycleCompleted();

        fence.await();
    }

    @Test
    void failsWithIOExceptionWhenTheCapturedSaveNeverCompletes() {
        SaveFence fence = new SaveFence(Duration.ofMillis(150));
        fence.onSaveQueued();
        fence.beginCapture();
        fence.onCycleCompleted();
        fence.onCycleCompleted();

        assertThrows(IOException.class, fence::await);
    }

    @Test
    void interruptionRestoresStatusAndFailsTheWait() throws Exception {
        SaveFence fence = new SaveFence(Duration.ofSeconds(5));
        fence.onSaveQueued();
        fence.beginCapture();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicBoolean statusRestored = new AtomicBoolean();
        Thread worker = new Thread(() -> {
            try {
                fence.await();
            } catch (IOException e) {
                failure.set(e);
                statusRestored.set(Thread.currentThread().isInterrupted());
            }
        }, "save-fence-test");
        worker.start();
        worker.interrupt();
        worker.join(TimeUnit.SECONDS.toMillis(2));

        assertFalse(worker.isAlive());
        assertTrue(failure.get() instanceof IOException);
        assertTrue(statusRestored.get());
    }
}
