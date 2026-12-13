package io.github.brov3r.survivex.backup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Moves world chunks between a stopped save and a SurviveX restore job.
 * <p>
 * In reset mode the requested {@code map/<x>/<y>.bin} files are moved out of the world so the game
 * regenerates them. In restore mode the staged files below {@code job/incoming} replace the world
 * chunks. Before a world chunk is moved or replaced, the current file is saved below
 * {@code job/original}; when the chunk does not exist, an empty marker below {@code job/missing}
 * records the missing original. Original backups and missing markers are retained after a successful
 * operation and are never overwritten by a later attempt.
 * <p>
 * Every path is validated before the first change: the roots must be plain directories, no existing
 * component may be a symbolic link, junction or other reparse point, and all files must stay below
 * their root. A job is safe to call again after a crash. A resumed reset skips chunks that already
 * have a backup or marker, and a resumed restore re-applies every staged chunk idempotently. If a
 * change fails during one call, the world is rolled back to the state before the call and the
 * failure is rethrown.
 */
final class ChunkFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChunkFiles.class);

    private static final String MAP_DIRECTORY = "map";
    private static final String ORIGINAL_DIRECTORY = "original";
    private static final String INCOMING_DIRECTORY = "incoming";
    private static final String MISSING_DIRECTORY = "missing";
    private static final String WORK_DIRECTORY = "work";
    private static final String CHUNK_SUFFIX = ".bin";
    private static final String MARKER_SUFFIX = ".marker";

    private static final FileOps SYSTEM_OPS = new SystemFileOps();

    /**
     * Prevents instantiation of the static chunk file entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private ChunkFiles() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Applies a chunk reset or restore to a world that is not loaded by the game yet.
     *
     * @param world   world save root that contains the {@code map} directory
     * @param job     existing SurviveX job directory that stores backups and staged files
     * @param points  chunk coordinates to reset or restore
     * @param restore {@code true} to apply staged restore files, {@code false} to reset the chunks
     * @throws IOException          if a path is unsafe, a file operation fails, or the job state is
     *                              inconsistent
     * @throws NullPointerException if the world, the job or the point list is {@code null}
     */
    static void apply(Path world, Path job, List<ChunkPoint> points, boolean restore) throws IOException {
        apply(world, job, points, restore, SYSTEM_OPS);
    }

    /**
     * Applies a chunk reset or restore through the supplied file operations.
     * <p>
     * The overload exists so tests can inject a file-system failure and verify the rollback path.
     *
     * @param world   world save root that contains the {@code map} directory
     * @param job     existing SurviveX job directory that stores backups and staged files
     * @param points  chunk coordinates to reset or restore
     * @param restore {@code true} to apply staged restore files, {@code false} to reset the chunks
     * @param ops     file operations used for every move and copy
     * @throws IOException          if a path is unsafe, a file operation fails, or the job state is
     *                              inconsistent
     * @throws NullPointerException if an argument is {@code null}
     */
    static void apply(Path world, Path job, List<ChunkPoint> points, boolean restore, FileOps ops)
            throws IOException {
        Objects.requireNonNull(ops, "File operations cannot be null");
        List<PointPlan> plans = prepare(world, job, points, restore);
        if (plans.isEmpty()) {
            return;
        }
        if (restore) {
            restore(plans, ops);
            LOGGER.info("Restored {} chunk(s) in '{}'", plans.size(), world);
        } else {
            reset(plans, ops);
            LOGGER.info("Reset {} chunk(s) in '{}'", plans.size(), world);
        }
    }

    /**
     * Validates all roots and point paths without changing the file system.
     *
     * @param world   world save root
     * @param job     SurviveX job directory
     * @param points  chunk coordinates to process
     * @param restore whether a restore or a reset is prepared
     * @return immutable processing plan for every requested chunk
     * @throws IOException if a root or a point path is unsafe or the requested job state is invalid
     */
    private static List<PointPlan> prepare(Path world, Path job, List<ChunkPoint> points,
                                           boolean restore) throws IOException {
        Path worldRoot = requireDirectory(world, "World directory");
        Path jobRoot = requireDirectory(job, "Job directory");
        if (worldRoot.startsWith(jobRoot) || jobRoot.startsWith(worldRoot)) {
            throw new IOException("World and job directories must not overlap: "
                    + worldRoot + " and " + jobRoot);
        }
        Objects.requireNonNull(points, "Chunk points cannot be null");

        Set<ChunkPoint> unique = new HashSet<>();
        List<PointPlan> plans = new ArrayList<>(points.size());
        for (ChunkPoint point : points) {
            if (point == null) {
                throw new IOException("Chunk point list contains null");
            }
            if (!unique.add(point)) {
                throw new IOException("Chunk requested twice: " + point.x() + "," + point.y());
            }
            plans.add(plan(worldRoot, jobRoot, point, restore));
        }
        return plans;
    }

    /**
     * Resolves and validates every path of one chunk point.
     *
     * @param world   validated world root
     * @param job     validated job directory
     * @param point   chunk coordinate
     * @param restore whether a restore or a reset is prepared
     * @return processing plan of the chunk
     * @throws IOException if a path is unsafe or the job state is inconsistent
     */
    private static PointPlan plan(Path world, Path job, ChunkPoint point, boolean restore)
            throws IOException {
        String x = Integer.toString(point.x());
        String y = Integer.toString(point.y());
        PointPlan plan = new PointPlan(
                point,
                world.resolve(MAP_DIRECTORY).resolve(x).resolve(y + CHUNK_SUFFIX),
                job.resolve(ORIGINAL_DIRECTORY).resolve(x).resolve(y + CHUNK_SUFFIX),
                job.resolve(MISSING_DIRECTORY).resolve(x).resolve(y + MARKER_SUFFIX),
                job.resolve(INCOMING_DIRECTORY).resolve(x).resolve(y + CHUNK_SUFFIX),
                job.resolve(WORK_DIRECTORY).resolve(x).resolve(y + CHUNK_SUFFIX));
        validate(plan, world, job, restore);
        return plan;
    }

    /**
     * Validates the paths and the persisted state of one chunk point.
     *
     * @param plan    paths of the chunk
     * @param world   validated world root
     * @param job     validated job directory
     * @param restore whether a restore or a reset is prepared
     * @throws IOException if a path is unsafe or the job state is inconsistent
     */
    private static void validate(PointPlan plan, Path world, Path job, boolean restore)
            throws IOException {
        requireSafeFile(world, plan.source(), "World chunk");
        requireSafeFile(job, plan.backup(), "Original chunk backup");
        requireSafeFile(job, plan.marker(), "Missing chunk marker");
        requireSafeFile(job, plan.incoming(), "Staged restore chunk");
        requireSafeFile(job, plan.work(), "Working chunk");

        boolean source = exists(plan.source());
        boolean backup = exists(plan.backup());
        boolean marker = exists(plan.marker());
        if (backup && marker) {
            throw new IOException("Chunk " + label(plan)
                    + " has both an original backup and a missing marker");
        }
        if (restore) {
            if (!exists(plan.incoming())) {
                throw new IOException("Chunk " + label(plan) + " has no staged restore file");
            }
        } else if (marker && source) {
            throw new IOException("Chunk " + label(plan)
                    + " has a missing marker but still exists in the world");
        } else if (backup && source && Files.mismatch(plan.backup(), plan.source()) != -1) {
            throw new IOException("Chunk " + label(plan)
                    + " already has a different original backup");
        }
    }

    /**
     * Moves the requested chunks out of the world and records their original state.
     *
     * @param plans validated chunk plans
     * @param ops   file operations
     * @throws IOException if a move, a deletion or a marker creation fails
     */
    private static void reset(List<PointPlan> plans, FileOps ops) throws IOException {
        try {
            for (PointPlan plan : plans) {
                if (exists(plan.backup())) {
                    if (exists(plan.source())) {
                        Files.delete(plan.source());
                    }
                    continue;
                }
                if (exists(plan.marker())) {
                    continue;
                }
                if (exists(plan.source())) {
                    Files.createDirectories(plan.backup().getParent());
                    ops.move(plan.source(), plan.backup(), false);
                } else {
                    Files.createDirectories(plan.marker().getParent());
                    Files.createFile(plan.marker());
                }
            }
        } catch (IOException ex) {
            rollbackReset(plans, ops, ex);
            throw ex;
        } catch (RuntimeException ex) {
            rollbackReset(plans, ops, ex);
            throw ex;
        }
        cleanupWork(plans);
    }

    /**
     * Restores the pre-reset world state after a failed reset attempt.
     * <p>
     * The original backups and missing markers are retained. A world chunk is copied back from its
     * retained backup through an atomic temporary move, so a partially written chunk is never left
     * in the world.
     *
     * @param plans   processed chunk plans
     * @param ops     file operations
     * @param failure failure that triggered the rollback and receives suppressed errors
     */
    private static void rollbackReset(List<PointPlan> plans, FileOps ops, Throwable failure) {
        for (int index = plans.size() - 1; index >= 0; index--) {
            PointPlan plan = plans.get(index);
            if (!exists(plan.backup()) || exists(plan.source())) {
                continue;
            }
            try {
                Files.createDirectories(plan.work().getParent());
                ops.copy(plan.backup(), plan.work());
                Files.createDirectories(plan.source().getParent());
                ops.move(plan.work(), plan.source(), true);
            } catch (IOException | RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
        }
        cleanupWork(plans);
    }

    /**
     * Replaces the world chunks with the staged restore files.
     *
     * @param plans validated chunk plans
     * @param ops   file operations
     * @throws IOException if saving the current chunk, copying a staged file or replacing a chunk
     *                     fails
     */
    private static void restore(List<PointPlan> plans, FileOps ops) throws IOException {
        List<PointPlan> saved = new ArrayList<>();
        List<PointPlan> missing = new ArrayList<>();
        try {
            for (PointPlan plan : plans) {
                if (exists(plan.backup())) {
                    saved.add(plan);
                } else if (exists(plan.marker())) {
                    missing.add(plan);
                } else if (exists(plan.source())) {
                    saved.add(plan);
                    Files.createDirectories(plan.backup().getParent());
                    ops.move(plan.source(), plan.backup(), false);
                } else {
                    missing.add(plan);
                    Files.createDirectories(plan.marker().getParent());
                    Files.createFile(plan.marker());
                }
                Files.createDirectories(plan.work().getParent());
                ops.copy(plan.incoming(), plan.work());
                Files.createDirectories(plan.source().getParent());
                ops.move(plan.work(), plan.source(), true);
            }
        } catch (IOException ex) {
            rollbackRestore(saved, missing, ops, ex);
            throw ex;
        } catch (RuntimeException ex) {
            rollbackRestore(saved, missing, ops, ex);
            throw ex;
        }
        cleanupWork(plans);
    }

    /**
     * Restores the pre-restore world state after a failed restore attempt.
     * <p>
     * Original backups and missing markers are retained. Chunks that had an original backup are
     * copied back through an atomic temporary move; chunks that were missing before the attempt are
     * removed again.
     *
     * @param saved   chunks whose previous world file was saved in the original backup
     * @param missing chunks whose previous world file did not exist
     * @param ops     file operations
     * @param failure failure that triggered the rollback and receives suppressed errors
     */
    private static void rollbackRestore(List<PointPlan> saved, List<PointPlan> missing,
                                        FileOps ops, Throwable failure) {
        for (int index = saved.size() - 1; index >= 0; index--) {
            PointPlan plan = saved.get(index);
            try {
                if (exists(plan.backup())) {
                    Files.createDirectories(plan.work().getParent());
                    ops.copy(plan.backup(), plan.work());
                    Files.createDirectories(plan.source().getParent());
                    ops.move(plan.work(), plan.source(), true);
                }
            } catch (IOException | RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
        }
        for (int index = missing.size() - 1; index >= 0; index--) {
            try {
                Files.deleteIfExists(missing.get(index).source());
            } catch (IOException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
        }
        cleanupWork(saved);
        cleanupWork(missing);
    }

    /**
     * Removes the temporary work files of the given chunks.
     *
     * @param plans chunk plans whose work files are removed
     */
    private static void cleanupWork(List<PointPlan> plans) {
        for (PointPlan plan : plans) {
            deleteQuietly(plan.work());
        }
    }

    /**
     * Deletes a temporary work file without masking the operation outcome.
     *
     * @param path path to remove
     */
    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            LOGGER.debug("Could not delete temporary chunk file '{}'", path, failure);
        }
    }

    /**
     * Verifies that a path is part of a root and is either a regular file or a creatable file.
     *
     * @param root root that the file must stay below
     * @param file file to validate
     * @param kind description used in error messages
     * @throws IOException if the file escapes the root, goes through a link, or has a non-file type
     */
    private static void requireSafeFile(Path root, Path file, String kind) throws IOException {
        Path absolute = file.toAbsolutePath().normalize();
        if (!absolute.startsWith(root)) {
            throw new IOException(kind + " escapes " + root + ": " + absolute);
        }
        requirePlainPath(absolute);
        if (exists(absolute)) {
            if (!Files.isRegularFile(absolute, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException(kind + " is not a regular file: " + absolute);
            }
            return;
        }
        Path existing = nearestExisting(absolute);
        if (!Files.isDirectory(existing, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(kind + " has a non-directory ancestor: " + existing);
        }
    }

    /**
     * Verifies that a root exists and is a plain directory.
     *
     * @param path directory path
     * @param kind description used in error messages
     * @return normalized absolute path of the directory
     * @throws IOException if the directory is missing, is a link or is not a directory
     */
    private static Path requireDirectory(Path path, String kind) throws IOException {
        Objects.requireNonNull(path, kind + " cannot be null");
        Path absolute = path.toAbsolutePath().normalize();
        requirePlainPath(absolute);
        if (!Files.isDirectory(absolute, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(kind + " is missing or is not a plain directory: " + absolute);
        }
        return absolute;
    }

    /**
     * Finds the closest existing ancestor of a path.
     *
     * @param path path that may not exist
     * @return closest existing path, which is the path itself when it exists
     * @throws IOException if no ancestor exists
     */
    private static Path nearestExisting(Path path) throws IOException {
        Path current = path;
        while (current != null && !exists(current)) {
            current = current.getParent();
        }
        if (current == null) {
            throw new IOException("Path has no existing ancestor: " + path);
        }
        return current;
    }

    /**
     * Verifies that no existing component of a path is a symbolic link, junction or reparse point.
     * <p>
     * Existing components are resolved to their real path. A different real path means that a
     * component points somewhere else, so the operation is refused instead of following it.
     *
     * @param path path whose existing components must be plain
     * @throws IOException if an existing component is a link or a reparse point
     */
    private static void requirePlainPath(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        Path root = absolute.getRoot();
        if (root == null) {
            throw new IOException("Refusing to use a path without a root: " + path);
        }
        Path current = root;
        for (Path part : root.relativize(absolute)) {
            current = current.resolve(part);
            if (!exists(current)) {
                return;
            }
            if (Files.isSymbolicLink(current)) {
                throw new IOException("Refusing to follow a symbolic link: " + current);
            }
            Path real = current.toRealPath();
            if (!real.equals(current)) {
                throw new IOException("Refusing to follow a junction or reparse point: " + current);
            }
        }
    }

    /**
     * Checks whether a path exists without following a final symbolic link.
     *
     * @param path path to check
     * @return {@code true} when the path itself exists
     */
    private static boolean exists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Builds a short chunk label for error messages.
     *
     * @param plan chunk plan
     * @return {@code x,y} label
     */
    private static String label(PointPlan plan) {
        return plan.point().x() + "," + plan.point().y();
    }

    /**
     * Holds every path that belongs to one chunk point.
     *
     * @param point    chunk coordinate
     * @param source   world chunk file
     * @param backup   retained original chunk file
     * @param marker   marker that records a missing original chunk
     * @param incoming staged restore chunk
     * @param work     temporary file used to replace a world chunk atomically
     */
    private record PointPlan(ChunkPoint point, Path source, Path backup, Path marker,
                             Path incoming, Path work) {
    }

    /**
     * Moves and copies chunk files.
     */
    interface FileOps {

        /**
         * Moves one file, optionally replacing an existing target.
         *
         * @param source  file to move
         * @param target  destination file
         * @param replace whether an existing target may be replaced
         * @throws IOException if the move fails
         */
        void move(Path source, Path target, boolean replace) throws IOException;

        /**
         * Copies one file over the target.
         *
         * @param source file to copy
         * @param target destination file
         * @throws IOException if the copy fails
         */
        void copy(Path source, Path target) throws IOException;
    }

    /**
     * File operations backed by the default file system.
     */
    private static final class SystemFileOps implements FileOps {

        /**
         * Moves a file with an atomic move so a crash cannot leave a half-written chunk.
         *
         * @param source  file to move
         * @param target  destination file
         * @param replace whether an existing target may be replaced
         * @throws IOException if the source cannot be moved atomically
         */
        @Override
        public void move(Path source, Path target, boolean replace) throws IOException {
            if (replace) {
                Files.move(source, target,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            }
        }

        /**
         * Copies a file to the temporary work file.
         *
         * @param source file to copy
         * @param target destination file
         * @throws IOException if the copy fails
         */
        @Override
        public void copy(Path source, Path target) throws IOException {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
