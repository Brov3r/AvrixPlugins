package io.github.brov3r.survivex.backup;

import com.avrix.api.database.SqliteDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.core.ThreadGroups;
import zombie.core.backup.ZipBackup;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Coordinates requested manual backups with the vanilla backup thread.
 * <p>
 * A request is accepted on a command tick, the requested save is completed by the game, and then
 * the {@link ZipBackup} hook claims the job on a later tick. The checkpoint supplier is invoked on
 * that tick and its future is awaited on the worker with a bounded timeout. The worker awaits the
 * supplied {@link SaveFence} before it starts {@code VACUUM INTO} or the vanilla archive writer, so
 * the published ZIP and database snapshot belong to the completed save. Only one requested job is
 * active at a time; a second request is rejected until the first finishes.
 */
public final class BackupCoordinator {

    private static final Logger LOGGER = LoggerFactory.getLogger(BackupCoordinator.class);
    private static final long CHECKPOINT_TIMEOUT_SECONDS = 300L;
    private static final int RECENT_LIMIT = 20;
    private static volatile WeakReference<BackupCoordinator> active = new WeakReference<>(null);

    private final SqliteDatabase database;
    private final Supplier<CompletableFuture<Void>> checkpoint;
    private final Supplier<Path> rootSupplier;
    private final Supplier<String> serverNameSupplier;
    private final Supplier<Path> worldDirectorySupplier;
    private final Object lock = new Object();
    private final Deque<BackupJob> recent = new ArrayDeque<>();
    private BackupJob pending;
    private BackupJob current;
    private boolean stopped;

    /**
     * Creates a coordinator whose world paths are resolved only when a job is claimed.
     *
     * @param database               open SurviveX database used for the snapshot
     * @param checkpoint             checkpoint supplier invoked on the server tick
     * @param rootSupplier           supplier of the fixed backups directory
     * @param serverNameSupplier     supplier of the current server name
     * @param worldDirectorySupplier supplier of the live multiplayer save directory
     * @throws NullPointerException if an argument is null
     */
    BackupCoordinator(SqliteDatabase database, Supplier<CompletableFuture<Void>> checkpoint,
                      Supplier<Path> rootSupplier, Supplier<String> serverNameSupplier,
                      Supplier<Path> worldDirectorySupplier) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        this.checkpoint = Objects.requireNonNull(checkpoint, "Checkpoint cannot be null");
        this.rootSupplier = Objects.requireNonNull(rootSupplier, "Backup root supplier cannot be null");
        this.serverNameSupplier = Objects.requireNonNull(serverNameSupplier, "Server name supplier cannot be null");
        this.worldDirectorySupplier = Objects.requireNonNull(worldDirectorySupplier,
                "World directory supplier cannot be null");
    }

    /**
     * Installs the coordinator used by the vanilla backup hook of the current plugin instance.
     *
     * @param coordinator coordinator to install
     * @throws NullPointerException if {@code coordinator} is null
     */
    static void install(BackupCoordinator coordinator) {
        active = new WeakReference<>(Objects.requireNonNull(coordinator, "Coordinator cannot be null"));
    }

    /**
     * Clears the hook installed by this plugin instance.
     */
    static void clear() {
        active = new WeakReference<>(null);
    }

    /**
     * Stops the installed coordinator and clears the hook.
     */
    static void shutdownActive() {
        BackupCoordinator coordinator = current();
        if (coordinator != null) {
            coordinator.stop();
        }
        clear();
    }

    /**
     * Returns the installed coordinator, if it is still strongly reachable.
     *
     * @return installed coordinator, or {@code null} after shutdown or collection
     */
    private static BackupCoordinator current() {
        WeakReference<BackupCoordinator> reference = active;
        return reference == null ? null : reference.get();
    }

    /**
     * Captures a save fence for the pending requested job after the game save returned.
     * <p>
     * The vanilla save mixin calls this method on the server tick. Calls without a pending requested
     * job, including periodic vanilla saves, do nothing.
     */
    public static void saveFinished() {
        BackupCoordinator coordinator = current();
        if (coordinator != null) {
            coordinator.capturePendingFence();
        }
    }

    /**
     * Claims a ready requested job and builds its not-yet-started worker.
     * <p>
     * The method is called from the {@code ZipBackup.onPeriod} hook on the server tick. It refuses
     * to claim while a vanilla backup is running or while the requested save has not completed.
     *
     * @param writer vanilla archive writer invoked on the worker
     * @return claimed job and worker, or {@code null} when no job can start now
     * @throws NullPointerException if {@code writer} is null
     */
    public static Claim claim(Writer writer) {
        Objects.requireNonNull(writer, "Writer cannot be null");
        BackupCoordinator coordinator = current();
        return coordinator == null ? null : coordinator.claimJob(writer);
    }

    /**
     * Discards a claim whose worker could not be started by the mixin.
     *
     * @param claim claim whose thread was not started
     * @param error failure raised by {@link Thread#start()}
     * @throws NullPointerException if an argument is null
     */
    public static void startFailed(Claim claim, Throwable error) {
        Objects.requireNonNull(claim, "Claim cannot be null");
        Objects.requireNonNull(error, "Error cannot be null");
        claim.store.discard(claim.staging);
        claim.job.markFailed(describe(error));
        BackupCoordinator coordinator = current();
        if (coordinator != null) {
            synchronized (coordinator.lock) {
                if (coordinator.current == claim.job) {
                    coordinator.current = null;
                }
            }
        }
        LOGGER.error("Could not start the backup worker for {}", claim.id(), error);
    }

    /**
     * Accepts one manual backup request.
     *
     * @return queued job, or {@code null} when another request is pending or a worker is running
     */
    BackupJob request() {
        synchronized (lock) {
            if (stopped || pending != null || current != null) {
                return null;
            }
            BackupJob job = new BackupJob(UUID.randomUUID());
            pending = job;
            recent.addLast(job);
            while (recent.size() > RECENT_LIMIT) {
                recent.removeFirst();
            }
            return job;
        }
    }

    /**
     * Marks a request as failed before it ever reached the save or the worker.
     *
     * @param job    job created by {@link #request()}
     * @param reason short failure description
     */
    void cancel(BackupJob job, String reason) {
        synchronized (lock) {
            if (pending == job) {
                pending = null;
            }
            job.markFailed(reason);
        }
        LOGGER.warn("Backup {} was cancelled: {}", job.id(), reason);
    }

    /**
     * Returns the active job, preferring the running worker over a pending request.
     *
     * @return snapshot of the active job, or empty when none is active
     */
    Optional<BackupJob.Snapshot> activeSnapshot() {
        synchronized (lock) {
            BackupJob job = current != null ? current : pending;
            return job == null ? Optional.empty() : Optional.of(job.snapshot());
        }
    }

    /**
     * Returns recent in-memory job states, newest first.
     *
     * @return immutable snapshots bounded by the coordinator history limit
     */
    List<BackupJob.Snapshot> recentSnapshots() {
        List<BackupJob.Snapshot> snapshots = new ArrayList<>();
        synchronized (lock) {
            Iterator<BackupJob> iterator = recent.descendingIterator();
            while (iterator.hasNext()) {
                snapshots.add(iterator.next().snapshot());
            }
        }
        return List.copyOf(snapshots);
    }

    /**
     * Lists verified backup directories on disk.
     *
     * @return immutable records ordered from newest to oldest
     * @throws IOException if the backup root cannot be read
     */
    List<BackupStore.BackupRecord> completedBackups() throws IOException {
        Path root = rootSupplier.get();
        String serverName = serverNameSupplier.get();
        if (root == null || serverName == null) {
            throw new IOException("The server world is not available");
        }
        return new BackupStore(root, serverName).completed();
    }

    /**
     * Returns the server name used in command output.
     *
     * @return current server name, or {@code unknown} when the world is not available
     */
    String displayServerName() {
        try {
            String value = serverNameSupplier.get();
            return value == null || value.isBlank() ? "unknown" : value;
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not resolve the server name", ex);
            return "unknown";
        }
    }

    /**
     * Stops accepting requests and fails a job that never reached its worker.
     * <p>
     * A running worker is not interrupted; it is a daemon thread and the vanilla shutdown wait can
     * still observe it through {@code ZipBackup.waitFinish()}.
     */
    void stop() {
        BackupJob job;
        synchronized (lock) {
            stopped = true;
            job = pending;
            pending = null;
        }
        if (job != null) {
            job.markFailed("The plugin stopped before the backup started");
        }
    }

    private void capturePendingFence() {
        BackupJob job;
        synchronized (lock) {
            job = pending;
            if (stopped || job == null || job.isSaveFinished()) {
                return;
            }
        }

        SaveFence fence;
        try {
            fence = SaveFence.capture();
            if (fence == null) {
                throw new IllegalStateException("The save fence is not available");
            }
        } catch (RuntimeException ex) {
            fail(job, "Could not capture the save fence: " + describe(ex));
            LOGGER.error("Could not capture the save fence for backup {}", job.id(), ex);
            return;
        }

        synchronized (lock) {
            if (pending == job) {
                job.saveFinished(fence);
            }
        }
    }

    private Claim claimJob(Writer writer) {
        BackupJob job;
        synchronized (lock) {
            if (stopped || pending == null || current != null || !pending.isSaveFinished()) {
                return null;
            }
            if (ZipBackup.isRunning()) {
                return null;
            }
            job = pending;
            pending = null;
            current = job;
            job.markRunning();
        }

        SaveFence capturedFence = job.fence();
        if (capturedFence == null) {
            try {
                SaveFence fallbackFence = SaveFence.capture();
                if (fallbackFence == null) {
                    throw new IllegalStateException("The save fence is not available");
                }
                job.attachFence(fallbackFence);
                capturedFence = fallbackFence;
            } catch (RuntimeException ex) {
                fail(job, "Could not capture the save fence: " + describe(ex));
                LOGGER.error("Could not capture the save fence for backup {}", job.id(), ex);
                return null;
            }
        }
        final SaveFence fence = capturedFence;

        CompletableFuture<Void> checkpointFuture;
        try {
            checkpointFuture = checkpoint.get();
            if (checkpointFuture == null) {
                throw new IllegalStateException("The checkpoint did not return a future");
            }
        } catch (RuntimeException ex) {
            fail(job, "Could not start the checkpoint: " + describe(ex));
            LOGGER.error("Could not checkpoint the database for backup {}", job.id(), ex);
            return null;
        }

        BackupStore store = null;
        Path staging = null;
        try {
            Path root = rootSupplier.get();
            String serverName = serverNameSupplier.get();
            Path worldDirectory = worldDirectorySupplier.get();
            if (root == null || serverName == null || worldDirectory == null) {
                throw new IOException("The server world is not available");
            }
            BackupStore createdStore = new BackupStore(root, serverName);
            Path createdStaging = createdStore.createStaging(job.id());
            store = createdStore;
            staging = createdStaging;
            Thread thread = new Thread(ThreadGroups.Workers,
                    () -> runWorker(job, createdStore, createdStaging, worldDirectory, serverName, fence,
                            checkpointFuture, writer),
                    "survivex-backup-" + job.id());
            thread.setDaemon(true);
            return new Claim(job, store, staging, thread);
        } catch (IOException | RuntimeException ex) {
            if (store != null) {
                store.discard(staging);
            }
            fail(job, "Could not prepare the backup: " + describe(ex));
            LOGGER.error("Could not prepare backup {}", job.id(), ex);
            return null;
        }
    }

    private void runWorker(BackupJob job, BackupStore store, Path staging, Path worldDirectory,
                           String serverName, SaveFence fence, CompletableFuture<Void> checkpointFuture,
                           Writer writer) {
        try {
            fence.await();
            awaitCheckpoint(checkpointFuture);
            requireRunning();
            database.execute("VACUUM INTO ?", staging.resolve(BackupStore.DATABASE_ARCHIVE).toString());
            if (!writer.write(serverName, staging.toString())) {
                throw new IOException("The vanilla backup writer reported a failure");
            }
            requireRunning();
            store.publish(job.id(), staging, worldDirectory);
            synchronized (lock) {
                job.markCompleted();
            }
        } catch (Throwable ex) {
            store.discard(staging);
            synchronized (lock) {
                job.markFailed(describe(ex));
            }
            LOGGER.error("Backup {} failed", job.id(), ex);
        } finally {
            synchronized (lock) {
                if (current == job) {
                    current = null;
                }
            }
        }
    }

    private static void awaitCheckpoint(CompletableFuture<Void> future) throws IOException {
        try {
            future.get(CHECKPOINT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for the backup checkpoint", ex);
        } catch (ExecutionException ex) {
            throw new IOException("The backup checkpoint failed", ex.getCause());
        } catch (TimeoutException ex) {
            throw new IOException("The backup checkpoint timed out", ex);
        }
    }

    private void requireRunning() throws IOException {
        synchronized (lock) {
            if (stopped) {
                throw new IOException("The plugin stopped before the backup was published");
            }
        }
    }

    private void fail(BackupJob job, String reason) {
        synchronized (lock) {
            if (pending == job) {
                pending = null;
            }
            if (current == job) {
                current = null;
            }
            job.markFailed(reason);
        }
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    /**
     * Vanilla archive writer invoked on the backup worker.
     */
    @FunctionalInterface
    public interface Writer {

        /**
         * Writes the vanilla backup archive into the supplied directory.
         *
         * @param serverName      current server name
         * @param backupDirectory staging directory that receives {@code backup_1.zip.tmp}
         * @return {@code true} when the archive was written
         */
        boolean write(String serverName, String backupDirectory);
    }

    /**
     * Claimed job and its prepared, not-yet-started worker.
     */
    public static final class Claim {

        private final BackupJob job;
        private final BackupStore store;
        private final Path staging;
        private final Thread thread;

        private Claim(BackupJob job, BackupStore store, Path staging, Thread thread) {
            this.job = job;
            this.store = store;
            this.staging = staging;
            this.thread = thread;
        }

        /**
         * Returns the claimed backup identifier.
         *
         * @return backup identifier
         */
        public UUID id() {
            return job.id();
        }

        /**
         * Returns the prepared worker thread.
         *
         * @return thread that has not been started yet
         */
        public Thread thread() {
            return thread;
        }
    }
}
