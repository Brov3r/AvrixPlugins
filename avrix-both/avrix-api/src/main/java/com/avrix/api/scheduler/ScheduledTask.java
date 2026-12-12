package com.avrix.api.scheduler;

/**
 * Thread-safe handle for a single submission, including every run of a repeating task.
 */
public interface ScheduledTask {

    /**
     * Cancels pending runs without interrupting an action already claimed for execution.
     *
     * @return {@code true} if this call cancelled the task, or {@code false} if it was already done
     */
    boolean cancel();

    /**
     * Reports whether the task was cancelled explicitly, by its owner, or during shutdown.
     *
     * @return whether the task is cancelled
     */
    boolean isCancelled();

    /**
     * Reports whether the task finished or was cancelled.
     * A cancelled task is done even if its last action is still returning.
     *
     * @return whether the task has reached a terminal state
     */
    boolean isDone();
}
