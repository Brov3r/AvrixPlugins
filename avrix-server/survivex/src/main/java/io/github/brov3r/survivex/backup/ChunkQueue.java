package io.github.brov3r.survivex.backup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.ZomboidFileSystem;
import zombie.network.GameServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Persists and applies one chunk job per server world.
 * <p>
 * Restore jobs are staged on a single background worker that only reads the backup archive and
 * writes staged files; it never touches the live game world. A job becomes visible to the boot
 * process only after staging succeeded and the pending marker was published atomically. Reset jobs
 * have no source archive, so they are published immediately.
 * <p>
 * All mutable state is confined to one lock. Cross-feature coordination against a world wipe is
 * performed by callers through {@code ChunkCommands.class}.
 */
final class ChunkQueue {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChunkQueue.class);

    private static final String STATE_DIRECTORY = "SurviveX";
    private static final String SERVERS_DIRECTORY = "servers";
    private static final String CHUNKS_DIRECTORY = "chunks";
    private static final String JOB_DIRECTORY = "job";
    private static final String COMPLETED_PREFIX = "completed-";
    private static final String INCOMING_DIRECTORY = "incoming";
    private static final String PENDING_FILE = "pending";
    private static final String STAGING_PREFIX = ".staging-";
    private static final int MAX_NAMESPACE_PREFIX = 48;

    private final Path stateRoot;
    private final Path backupRoot;
    private final Path world;
    private final String server;
    private final Stager stager;
    private final Path jobDirectory;
    private final Path pendingMarker;
    private final ExecutorService worker;
    private final Object lock = new Object();

    private Staging staging;
    private Status lastFailure;

    /**
     * Creates a queue for one world.
     *
     * @param stateRoot  SurviveX state directory, normally {@code Saves/SurviveX}
     * @param backupRoot cache root that contains the backup archives
     * @param world      loaded world directory, normally {@code Saves/Multiplayer/<server>}
     * @param server     server name used for staging and namespacing
     * @param stager     source staging operation
     * @throws NullPointerException if an argument is null
     */
    ChunkQueue(Path stateRoot, Path backupRoot, Path world, String server, Stager stager) {
        this.stateRoot = Objects.requireNonNull(stateRoot, "State root cannot be null")
                .toAbsolutePath().normalize();
        this.backupRoot = Objects.requireNonNull(backupRoot, "Backup root cannot be null")
                .toAbsolutePath().normalize();
        this.world = Objects.requireNonNull(world, "World directory cannot be null")
                .toAbsolutePath().normalize();
        this.server = Objects.requireNonNull(server, "Server name cannot be null");
        this.stager = Objects.requireNonNull(stager, "Stager cannot be null");

        Path serverDirectory = this.stateRoot.resolve(SERVERS_DIRECTORY).resolve(namespace(server));
        Path chunksDirectory = serverDirectory.resolve(CHUNKS_DIRECTORY);
        this.jobDirectory = chunksDirectory.resolve(JOB_DIRECTORY);
        this.pendingMarker = chunksDirectory.resolve(PENDING_FILE);
        this.worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "SurviveX-ChunkQueue-" + namespace(server));
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Creates a queue bound to the currently running dedicated server.
     *
     * @return queue for the current save directory and server name
     * @throws IllegalStateException if the server name or world path is not usable
     */
    static ChunkQueue openCurrentWorld() {
        String server = GameServer.serverName;
        if (server == null || server.isBlank()) {
            throw new IllegalStateException("The dedicated server name is not available yet");
        }
        Path saves = Path.of(ZomboidFileSystem.instance.getSaveDir());
        Path multiplayer = saves.resolve("Multiplayer").normalize();
        Path world = multiplayer.resolve(server).normalize();
        if (!world.startsWith(multiplayer)) {
            throw new IllegalStateException("Refusing a server name that escapes the saves directory: " + server);
        }
        Path backups = Path.of(ZomboidFileSystem.instance.getCacheDir());
        return new ChunkQueue(saves.resolve(STATE_DIRECTORY), backups, world, server, ChunkSource::stage);
    }

    /**
     * Checks whether the queue has a pending marker or an in-flight restore staging.
     *
     * @return {@code true} when a chunk operation is queued or being staged
     * @throws IOException if a state path is a link or cannot be inspected
     */
    boolean pending() throws IOException {
        synchronized (lock) {
            return staging != null || markerExists();
        }
    }

    /**
     * Starts a new job.
     * <p>
     * A restore job is staged asynchronously and only then becomes pending. A reset job has no
     * source archive, so its directory and marker are published before this method returns.
     *
     * @param restore  {@code true} for a restore job, {@code false} for a reset job
     * @param backupId backup identifier for a restore job, or {@code null} for a reset job
     * @param area     rectangle of chunks covered by the job
     * @return unique identifier of the new job
     * @throws IOException          if the job cannot be published or staged
     * @throws IllegalStateException if another job is already pending or staging
     */
    UUID submit(boolean restore, String backupId, ChunkArea area) throws IOException {
        Objects.requireNonNull(area, "Chunk area cannot be null");
        synchronized (lock) {
            if (staging != null) {
                throw new IllegalStateException("A chunk job is already staging");
            }
            if (markerExists()) {
                throw new IllegalStateException("A chunk job is already pending");
            }

            ChunkJob job = new ChunkJob(UUID.randomUUID(), restore, restore ? backupId : "", area.points());
            lastFailure = null;
            if (!restore) {
                publishReset(job);
                return job.id();
            }

            ensureDirectory(jobDirectory.getParent());
            Path temporary = jobDirectory.getParent().resolve(STAGING_PREFIX + job.id());
            Files.createDirectory(temporary);
            Staging state = new Staging(job, temporary);
            staging = state;
            try {
                worker.execute(() -> stage(state));
            } catch (RejectedExecutionException ex) {
                staging = null;
                cleanupQuietly(temporary);
                throw new IOException("Could not start the chunk staging worker", ex);
            }
            return job.id();
        }
    }

    /**
     * Returns a snapshot of the queue for status replies.
     *
     * @return current state, or the last failure when nothing is pending
     */
    Status status() {
        synchronized (lock) {
            if (staging != null) {
                ChunkJob job = staging.job;
                return new Status(State.STAGING, job.id(), true, job.backupId(), job.area(), "");
            }
            try {
                if (markerExists()) {
                    ChunkJob job = readPendingJob();
                    if (!Files.isDirectory(jobDirectory, LinkOption.NOFOLLOW_LINKS)) {
                        if (Files.isDirectory(completedDirectory(job.id()), LinkOption.NOFOLLOW_LINKS)) {
                            return Status.idle();
                        }
                        return new Status(State.FAILED, job.id(), job.restore(), job.backupId(),
                                job.area(), "The chunk job directory is missing");
                    }
                    return new Status(State.QUEUED, job.id(), job.restore(), job.backupId(),
                            job.area(), "");
                }
            } catch (IOException ex) {
                return new Status(State.FAILED, null, false, "", null, message(ex));
            }
            if (lastFailure != null) {
                return lastFailure;
            }
            return Status.idle();
        }
    }

    /**
     * Cancels the staging job or the persisted pending job.
     * <p>
     * Cancelling a staging job marks it cancelled; the worker removes its temporary directory when
     * staging returns. Cancelling a pending job removes only the marker; the job directory itself
     * is left untouched, while originals of already applied jobs stay in their own archive.
     *
     * @return cancellation outcome
     * @throws IOException if the marker cannot be inspected or removed
     */
    CancelResult cancel() throws IOException {
        synchronized (lock) {
            if (staging != null) {
                staging.cancelled = true;
                return new CancelResult(CancelKind.CANCELLING, staging.job.id());
            }
            if (!markerExists()) {
                return new CancelResult(CancelKind.IDLE, null);
            }

            UUID id = null;
            try {
                id = readPendingJob().id();
            } catch (IOException ex) {
                LOGGER.warn("Removing an unreadable chunk job marker '{}'", pendingMarker, ex);
            }
            Files.delete(pendingMarker);
            lastFailure = null;
            return new CancelResult(CancelKind.CANCELLED, id);
        }
    }

    /**
     * Applies the persisted job, if any, before the world is loaded.
     * <p>
     * The method refuses to continue when the marker exists but its job directory is missing,
     * unreadable or linked. A successful apply archives the job directory as
     * {@code completed-<id>} with one atomic move before the marker is removed, so the original
     * chunks of every applied job survive and a later job can never reuse them. If a crash happens
     * after the archive move but before the marker removal, the next start sees the marker without
     * the job directory, detects the finished archive and clears the marker without applying again.
     * A crash before the archive move keeps the job directory and the marker, so the idempotent
     * apply is repeated safely.
     *
     * @throws IOException if the job is unresolved or cannot be applied
     */
    void applyPending() throws IOException {
        synchronized (lock) {
            if (!markerExists()) {
                return;
            }
            ChunkJob job = readPendingJob();
            Path completed = completedDirectory(job.id());
            requirePlainAncestors(completed);

            if (!Files.exists(jobDirectory, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.exists(completed, LinkOption.NOFOLLOW_LINKS)) {
                    requireDirectory(completed);
                    Files.delete(pendingMarker);
                    lastFailure = null;
                    LOGGER.info("Chunk job {} was already applied; cleared the stale pending marker",
                            job.id());
                    return;
                }
                throw new IOException("Chunk job path is missing: " + jobDirectory);
            }
            requirePlainAncestors(jobDirectory);
            requireDirectory(jobDirectory);
            if (Files.exists(completed, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Chunk job archive already exists: " + completed);
            }
            requireDirectory(world);

            ChunkFiles.apply(world, jobDirectory, job.points(), job.restore());
            Files.move(jobDirectory, completed, StandardCopyOption.ATOMIC_MOVE);
            Files.delete(pendingMarker);
            lastFailure = null;
            LOGGER.info("Applied pending chunk job {} for {} chunk(s); originals archived in '{}'",
                    job.id(), job.points().size(), completed);
        }
    }

    /**
     * Stops the background worker of this queue.
     * <p>
     * An in-flight staging job is marked cancelled before the worker is interrupted, so a stage
     * that happens to finish during shutdown can never publish a marker after this method returns.
     * Production queues live for the server process. Tests use this method to release the worker.
     */
    void close() {
        synchronized (lock) {
            if (staging != null) {
                staging.cancelled = true;
            }
        }
        worker.shutdownNow();
        synchronized (lock) {
            staging = null;
        }
    }

    /**
     * Returns the marker file used to persist the pending job.
     *
     * @return pending marker path
     */
    Path pendingMarker() {
        return pendingMarker;
    }

    /**
     * Returns the single persistent job directory of the world.
     *
     * @return job directory path
     */
    Path jobDirectory() {
        return jobDirectory;
    }

    /**
     * Publishes a reset job without staged chunk files.
     *
     * @param job job to publish
     * @throws IOException if the directory or marker cannot be written
     */
    private void publishReset(ChunkJob job) throws IOException {
        ensureDirectory(jobDirectory);
        Path incoming = jobDirectory.resolve(INCOMING_DIRECTORY);
        if (Files.exists(incoming, LinkOption.NOFOLLOW_LINKS)) {
            ensureNotLink(incoming);
            cleanupQuietly(incoming);
        }
        writeAtomically(pendingMarker, job.encode());
    }

    /**
     * Runs the source staging operation and publishes the job when it succeeds.
     *
     * @param state staging state captured at submission time
     */
    private void stage(Staging state) {
        ChunkJob job = state.job;
        try {
            stager.stage(backupRoot, server, job.backupId(), job.points(), state.directory);
        } catch (IOException | RuntimeException ex) {
            synchronized (lock) {
                if (staging == state) {
                    staging = null;
                }
                cleanupQuietly(state.directory);
                lastFailure = new Status(State.FAILED, job.id(), true, job.backupId(),
                        job.area(), message(ex));
            }
            LOGGER.error("Failed to stage chunk restore job {}", job.id(), ex);
            return;
        }

        synchronized (lock) {
            if (state.cancelled) {
                if (staging == state) {
                    staging = null;
                }
                cleanupQuietly(state.directory);
                return;
            }
            Path incoming = jobDirectory.resolve(INCOMING_DIRECTORY);
            boolean published = false;
            try {
                ensureDirectory(jobDirectory);
                requireDirectory(state.directory.resolve(INCOMING_DIRECTORY));
                if (Files.exists(incoming, LinkOption.NOFOLLOW_LINKS)) {
                    ensureNotLink(incoming);
                }
                cleanupQuietly(incoming);
                Files.move(state.directory.resolve(INCOMING_DIRECTORY), incoming,
                        StandardCopyOption.ATOMIC_MOVE);
                published = true;
                cleanupQuietly(state.directory);
                writeAtomically(pendingMarker, job.encode());
                staging = null;
                LOGGER.info("Chunk restore job {} is staged and pending", job.id());
            } catch (IOException ex) {
                if (staging == state) {
                    staging = null;
                }
                cleanupQuietly(state.directory);
                if (published) {
                    cleanupQuietly(incoming);
                }
                lastFailure = new Status(State.FAILED, job.id(), true, job.backupId(),
                        job.area(), message(ex));
                LOGGER.error("Failed to publish chunk restore job {}", job.id(), ex);
            }
        }
    }

    /**
     * Reads and decodes the pending marker.
     *
     * @return parsed pending job
     * @throws IOException if the marker is a link, missing or malformed
     */
    private ChunkJob readPendingJob() throws IOException {
        requirePlainAncestors(pendingMarker);
        ensureNotLink(pendingMarker);
        return ChunkJob.decode(Files.readString(pendingMarker, StandardCharsets.UTF_8));
    }

    /**
     * Checks the pending marker without following links.
     *
     * @return {@code true} when a regular marker file exists
     * @throws IOException if the marker or one of its parents is a link, or it is not a regular file
     */
    private boolean markerExists() throws IOException {
        requirePlainAncestors(pendingMarker);
        if (!Files.exists(pendingMarker, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        BasicFileAttributes attributes = Files.readAttributes(
                pendingMarker, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther()) {
            throw new IOException("Pending chunk marker is a link: " + pendingMarker);
        }
        if (!attributes.isRegularFile()) {
            throw new IOException("Pending chunk marker is not a regular file: " + pendingMarker);
        }
        return true;
    }

    /**
     * Creates a directory below the state root, rejecting links and non-directories.
     *
     * @param directory directory to create
     * @throws IOException if a path component is a link, a file or cannot be created
     */
    private void ensureDirectory(Path directory) throws IOException {
        Path normalized = directory.toAbsolutePath().normalize();
        if (!normalized.startsWith(stateRoot)) {
            throw new IOException("Refusing to create a directory outside the SurviveX state root: " + directory);
        }
        if (!Files.exists(stateRoot, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(stateRoot);
        }
        ensureNotLink(stateRoot);
        if (!Files.isDirectory(stateRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Chunk state root is not a directory: " + stateRoot);
        }
        Path current = stateRoot;
        for (Path part : stateRoot.relativize(normalized)) {
            current = current.resolve(part);
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(current);
            }
            ensureNotLink(current);
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Chunk state path is not a directory: " + current);
            }
        }
    }

    /**
     * Requires an existing directory without following links.
     *
     * @param directory directory to inspect
     * @throws IOException if the directory is missing, linked or not a directory
     */
    private static void requireDirectory(Path directory) throws IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Chunk job path is missing: " + directory);
        }
        ensureNotLink(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Chunk job path is not a directory: " + directory);
        }
    }

    /**
     * Verifies that every existing ancestor of a state path is a plain directory below the state
     * root.
     * <p>
     * Missing components are accepted because they cannot contain the inspected path yet. This
     * prevents marker and job paths from being reached through a symbolic link or junction while
     * still allowing the first job to create the state tree.
     *
     * @param path state path whose existing ancestors are checked
     * @throws IOException if the path escapes the state root or an ancestor is linked
     */
    private void requirePlainAncestors(Path path) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(stateRoot)) {
            throw new IOException("Refusing to use a path outside the SurviveX state root: " + path);
        }
        if (!Files.exists(stateRoot, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        ensureNotLink(stateRoot);
        if (!Files.isDirectory(stateRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Chunk state root is not a directory: " + stateRoot);
        }
        Path relative = stateRoot.relativize(normalized);
        Path current = stateRoot;
        for (int index = 0; index < relative.getNameCount() - 1; index++) {
            current = current.resolve(relative.getName(index));
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            ensureNotLink(current);
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Chunk state path is not a directory: " + current);
            }
        }
    }

    /**
     * Returns the archive directory that keeps the originals of one applied job.
     *
     * @param id applied job identifier
     * @return sibling directory of the reusable job directory
     */
    private Path completedDirectory(UUID id) {
        return jobDirectory.resolveSibling(COMPLETED_PREFIX + id);
    }

    /**
     * Rejects symbolic links, junctions and other reparse-point paths.
     * <p>
     * The real path must equal the normalized absolute path, so a path reached through a junction
     * or another reparse point is refused on Windows as well.
     *
     * @param path path to inspect
     * @throws IOException if the path is a link, resolves through a junction, or cannot be inspected
     */
    private static void ensureNotLink(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(
                path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther()) {
            throw new IOException("Refusing to use a linked chunk state path: " + path);
        }
        Path absolute = path.toAbsolutePath().normalize();
        if (!absolute.toRealPath().equals(absolute)) {
            throw new IOException("Refusing to follow a junction or reparse point: " + path);
        }
    }

    /**
     * Writes a file through a temporary sibling and an atomic move.
     *
     * @param target destination file
     * @param text   UTF-8 content
     * @throws IOException if the temporary file cannot be written or the move fails
     */
    private static void writeAtomically(Path target, String text) throws IOException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Refusing to overwrite an existing chunk state file: " + target);
        }
        Path parent = target.getParent();
        Path temporary = parent.resolve("." + target.getFileName() + ".tmp-" + UUID.randomUUID());
        try {
            Files.writeString(temporary, text, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ex) {
                LOGGER.debug("Could not remove the temporary chunk state file '{}'", temporary, ex);
            }
        }
    }

    /**
     * Deletes a path tree without following links.
     *
     * @param root tree to delete
     * @throws IOException if a path cannot be deleted
     */
    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        BasicFileAttributes rootAttributes = Files.readAttributes(
                root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (rootAttributes.isSymbolicLink() || rootAttributes.isOther()) {
            Files.delete(root);
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            /**
             * Deletes one regular file of the tree without following links.
             *
             * @param file       file visited by the tree walk
             * @param attributes attributes of the visited file
             * @return instruction to continue walking the tree
             * @throws IOException if the file cannot be deleted
             */
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            /**
             * Deletes a directory after its contents were visited.
             *
             * @param directory directory visited after its children
             * @param failure   failure from visiting the children, or {@code null} when none occurred
             * @return instruction to continue walking the tree
             * @throws IOException if the directory cannot be deleted or a child visit failed
             */
            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) {
                    throw failure;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Deletes a path tree and logs cleanup failures.
     *
     * @param path path to delete
     */
    private static void cleanupQuietly(Path path) {
        try {
            deleteTree(path);
        } catch (IOException ex) {
            LOGGER.warn("Could not remove chunk state path '{}'", path, ex);
        }
    }

    /**
     * Builds a filesystem-safe namespace for a server name.
     *
     * @param server server name
     * @return readable sanitized prefix followed by a deterministic UUID
     */
    private static String namespace(String server) {
        Objects.requireNonNull(server, "Server name cannot be null");
        StringBuilder prefix = new StringBuilder();
        for (int index = 0; index < server.length() && prefix.length() < MAX_NAMESPACE_PREFIX; index++) {
            char character = server.charAt(index);
            boolean safe = Character.isLetterOrDigit(character)
                    || character == '.' || character == '_' || character == '-';
            prefix.append(safe ? character : '_');
        }
        String readable = prefix.toString();
        if (readable.isEmpty() || ".".equals(readable) || "..".equals(readable)) {
            readable = "server";
        }
        UUID suffix = UUID.nameUUIDFromBytes(server.getBytes(StandardCharsets.UTF_8));
        return readable + '-' + suffix;
    }

    /**
     * Returns a readable failure description.
     *
     * @param error failure
     * @return message text or the exception type when no message is present
     */
    private static String message(Throwable error) {
        String text = error.getMessage();
        return text == null || text.isBlank() ? error.getClass().getSimpleName() : text;
    }

    /**
     * Source operation that stages and validates backup chunks.
     */
    @FunctionalInterface
    interface Stager {
        /**
         * Stages the requested chunks from one backup into a job directory.
         *
         * @param cache    cache root that contains the backup archives
         * @param server   server name that owns the backup
         * @param backupId backup identifier
         * @param points   chunks to stage
         * @param job      directory that receives staged files
         * @throws IOException if the backup is missing, invalid or cannot be staged
         */
        void stage(Path cache, String server, String backupId, List<ChunkPoint> points, Path job)
                throws IOException;
    }

    /**
     * Queue state reported by status.
     */
    enum State {
        /**
         * No job is pending or staging.
         */
        IDLE,
        /**
         * A restore job is being staged on the worker.
         */
        STAGING,
        /**
         * A completed job is persisted and waits for the next boot.
         */
        QUEUED,
        /**
         * The last chunk operation failed.
         */
        FAILED
    }

    /**
     * Immutable snapshot of the queue state.
     *
     * @param state    queue state
     * @param id       job identifier, or {@code null} when unknown
     * @param restore  {@code true} for a restore job
     * @param backupId backup identifier, empty when not applicable
     * @param area     chunk rectangle, or {@code null} when unknown
     * @param error    failure text, empty when there is no failure
     */
    record Status(State state, UUID id, boolean restore, String backupId, ChunkArea area, String error) {

        /**
         * Creates the idle status.
         *
         * @return idle snapshot
         */
        static Status idle() {
            return new Status(State.IDLE, null, false, "", null, "");
        }
    }

    /**
     * Cancellation outcome.
     */
    enum CancelKind {
        /**
         * Nothing was pending.
         */
        IDLE,
        /**
         * The staging worker was asked to cancel.
         */
        CANCELLING,
        /**
         * A persisted pending job was removed.
         */
        CANCELLED
    }

    /**
     * Result of a cancel request.
     *
     * @param kind cancellation outcome
     * @param id   affected job identifier, or {@code null} when unknown
     */
    record CancelResult(CancelKind kind, UUID id) {
    }

    /**
     * Mutable staging state protected by the queue lock.
     */
    private static final class Staging {
        private final ChunkJob job;
        private final Path directory;
        private boolean cancelled;

        /**
         * Creates staging state for one restore job.
         *
         * @param job       job being staged
         * @param directory temporary staging directory
         */
        private Staging(ChunkJob job, Path directory) {
            this.job = job;
            this.directory = directory;
        }
    }
}
