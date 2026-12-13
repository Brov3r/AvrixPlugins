package io.github.brov3r.survivex.backup;

import java.util.Objects;
import java.util.UUID;

/**
 * Mutable lifecycle record of one requested manual backup.
 * <p>
 * The record is updated on the server tick and on the background worker, so every accessor is
 * synchronized. A job is ready for its worker only after the save that was requested with it has
 * completed and its {@link SaveFence} has been captured.
 */
final class BackupJob {

    /**
     * Lifecycle states reported by {@code /backup status} and {@code /backup list}.
     */
    enum State {
        /**
         * The job waits for the requested game save and for an idle vanilla backup thread.
         */
        QUEUED,

        /**
         * The worker owns the job and is producing the archive.
         */
        RUNNING,

        /**
         * The world archive and the database snapshot were published atomically.
         */
        COMPLETED,

        /**
         * The job was discarded before publishing.
         */
        FAILED
    }

    private final UUID id;
    private final long requestedAt;
    private State state = State.QUEUED;
    private long startedAt;
    private long finishedAt;
    private String error;
    private SaveFence fence;
    private boolean saveFinished;

    /**
     * Creates a queued job with the given public identifier.
     *
     * @param id identifier returned by the scheduling command
     * @throws NullPointerException if {@code id} is null
     */
    BackupJob(UUID id) {
        this.id = Objects.requireNonNull(id, "Backup id cannot be null");
        this.requestedAt = System.currentTimeMillis();
    }

    /**
     * Returns the public identifier of this job.
     *
     * @return backup identifier
     */
    synchronized UUID id() {
        return id;
    }

    /**
     * Reports whether the requested game save has completed and a fence was captured.
     *
     * @return {@code true} when the worker may start
     */
    synchronized boolean isSaveFinished() {
        return saveFinished;
    }

    /**
     * Stores the fence captured on the server tick after the requested save returned.
     *
     * @param value fence for the completed save, or {@code null} when none is available yet
     */
    synchronized void saveFinished(SaveFence value) {
        this.fence = value;
        this.saveFinished = true;
    }

    /**
     * Replaces the missing fence before the worker starts.
     *
     * @param value fence captured on the server tick
     */
    synchronized void attachFence(SaveFence value) {
        if (!saveFinished) {
            throw new IllegalStateException("The backup save has not finished yet");
        }
        this.fence = value;
    }

    /**
     * Returns the fence that the worker must await before reading world files.
     *
     * @return captured fence, or {@code null} when the save has not finished
     */
    synchronized SaveFence fence() {
        return fence;
    }

    /**
     * Marks the job as owned by its background worker.
     */
    synchronized void markRunning() {
        if (state == State.QUEUED) {
            state = State.RUNNING;
            startedAt = System.currentTimeMillis();
        }
    }

    /**
     * Marks the job as successfully published.
     */
    synchronized void markCompleted() {
        state = State.COMPLETED;
        finishedAt = System.currentTimeMillis();
    }

    /**
     * Marks the job as failed without publishing its partial directory.
     *
     * @param reason short failure description stored for {@code /backup status}
     */
    synchronized void markFailed(String reason) {
        state = State.FAILED;
        finishedAt = System.currentTimeMillis();
        error = reason;
    }

    /**
     * Creates an immutable view of the current lifecycle values.
     *
     * @return snapshot safe to render from a command thread
     */
    synchronized Snapshot snapshot() {
        return new Snapshot(id, state, requestedAt, startedAt, finishedAt, error);
    }

    /**
     * Immutable lifecycle view returned to command output.
     *
     * @param id          backup identifier
     * @param state       current lifecycle state
     * @param requestedAt wall-clock request time in milliseconds
     * @param startedAt   wall-clock worker start time in milliseconds, or zero before start
     * @param finishedAt  wall-clock finish time in milliseconds, or zero before finish
     * @param error       failure description, or {@code null} when the job did not fail
     */
    record Snapshot(UUID id, State state, long requestedAt, long startedAt, long finishedAt, String error) {
    }
}
