package io.github.brov3r.survivex.backup;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Fence that reports when a world save requested on the server tick has reached the disk.
 * <p>
 * {@link #capture()} is called on the server tick right after a non-quit {@code QueuedSaveAll(false)}
 * and only records counters, so the tick is never blocked. {@link #await()} is called on the
 * background backup worker and waits for two facts:
 * <ul>
 *     <li>the last {@code ServerChunkLoader.SaveGameTimeTask} queued when the fence was captured has
 *     run, which also means every earlier chunk save was written because the save thread processes
 *     its queue in order;</li>
 *     <li>the {@code ServerPlayersVehicles.SPVThread} completed two further iterations, so player and
 *     vehicle data that was still pending at capture time is committed even if the thread had already
 *     polled its queues before the capture.</li>
 * </ul>
 * Mixin hooks publish queue, completion and iteration events through the static methods of this
 * class. Waiting is bounded by the configured timeout; exceeding it or being interrupted fails the
 * wait with an {@link IOException}.
 */
public final class SaveFence {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(120);
    private static final int REQUIRED_CYCLES_AFTER_CAPTURE = 2;
    private static final SaveFence SHARED = new SaveFence(DEFAULT_TIMEOUT);

    private final Object monitor = new Object();
    private final AtomicLong queuedSaves = new AtomicLong();
    private final AtomicLong completedSaves = new AtomicLong();
    private final AtomicLong completedCycles = new AtomicLong();
    private final Duration timeout;
    private volatile long requiredSave;
    private volatile long requiredCycles;

    /**
     * Creates a fence with an explicit wait timeout.
     *
     * @param timeout maximum time {@link #await()} may block, must be positive
     * @throws IllegalArgumentException when the timeout is missing, zero or negative
     */
    SaveFence(Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Save fence timeout must be positive");
        }
        this.timeout = timeout;
    }

    /**
     * Records the current save and player cycle counters on the server tick.
     * <p>
     * The returned fence can be handed to a background worker; the tick thread must not call
     * {@link #await()} on it. Captures must not overlap, because the shared fence keeps a single pair
     * of targets that the next capture replaces.
     *
     * @return fence holding the captured counters
     */
    public static SaveFence capture() {
        return SHARED.beginCapture();
    }

    /**
     * Registers a save task that was queued for the background chunk saver.
     *
     * @return unique sequence of the queued save, to be published once the task has been written
     */
    public static long onSaveTaskQueued() {
        return SHARED.onSaveQueued();
    }

    /**
     * Reports that a queued save task has finished its write.
     *
     * @param sequence sequence returned by {@link #onSaveTaskQueued()} for that task
     */
    public static void onSaveTaskCompleted(long sequence) {
        SHARED.onSaveCompleted(sequence);
    }

    /**
     * Reports that the player and vehicle background thread finished one iteration.
     */
    public static void onSaveCycleCompleted() {
        SHARED.onCycleCompleted();
    }

    /**
     * Waits until the captured save task and the required player cycles have completed.
     * <p>
     * Must be called on the background backup worker only, because the call blocks. The wait is
     * bounded by the fence timeout.
     *
     * @throws IOException when the timeout elapses or the calling thread is interrupted; the
     *                     interrupt status is restored in the latter case
     */
    public void await() throws IOException {
        long remainingNanos = timeout.toNanos();
        synchronized (monitor) {
            while (!targetsReached()) {
                if (remainingNanos <= 0) {
                    throw new IOException("Timed out after " + timeout + " waiting for the save fence;"
                            + " completed saves " + completedSaves.get() + "/" + requiredSave
                            + ", completed player cycles " + completedCycles.get() + "/" + requiredCycles);
                }
                long waitMillis = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
                long startedAt = System.nanoTime();
                try {
                    monitor.wait(waitMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while waiting for the save fence", e);
                }
                remainingNanos -= System.nanoTime() - startedAt;
            }
        }
    }

    /**
     * Snapshots the counters that {@link #await()} has to observe.
     *
     * @return this fence, holding the captured targets
     */
    SaveFence beginCapture() {
        synchronized (monitor) {
            requiredSave = queuedSaves.get();
            requiredCycles = completedCycles.get() + REQUIRED_CYCLES_AFTER_CAPTURE;
        }
        return this;
    }

    /**
     * Registers one queued save task.
     *
     * @return unique sequence of the queued save
     */
    long onSaveQueued() {
        return queuedSaves.incrementAndGet();
    }

    /**
     * Marks the save task with the given sequence as written.
     *
     * @param sequence sequence of the finished task
     */
    void onSaveCompleted(long sequence) {
        completedSaves.accumulateAndGet(sequence, Math::max);
        signal();
    }

    /**
     * Marks one finished player and vehicle thread iteration.
     */
    void onCycleCompleted() {
        completedCycles.incrementAndGet();
        signal();
    }

    /**
     * Checks whether every captured target has been observed.
     *
     * @return {@code true} when the captured save and player cycles are reached
     */
    private boolean targetsReached() {
        return completedSaves.get() >= requiredSave && completedCycles.get() >= requiredCycles;
    }

    /**
     * Wakes the worker blocked in {@link #await()}.
     */
    private void signal() {
        synchronized (monitor) {
            monitor.notifyAll();
        }
    }
}
