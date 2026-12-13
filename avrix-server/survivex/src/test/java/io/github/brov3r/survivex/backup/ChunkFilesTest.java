package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies offline chunk resets, staged restores and their crash and rollback behavior.
 */
class ChunkFilesTest {

    @TempDir
    private Path root;

    private Path world;
    private Path job;

    @BeforeEach
    void setUp() throws IOException {
        world = Files.createDirectories(root.resolve("world"));
        job = Files.createDirectories(root.resolve("job"));
    }

    @Test
    void resetMovesOnlyTheRequestedChunksAndKeepsTheRest() throws IOException {
        write(worldChunk(0, 0), "zero");
        write(worldChunk(0, 1), "one");
        write(worldChunk(8, 8), "unrelated");
        Path notes = world.resolve("map").resolve("notes.txt");
        write(notes, "keep");
        List<ChunkPoint> points = List.of(new ChunkPoint(0, 0), new ChunkPoint(0, 1));

        ChunkFiles.apply(world, job, points, false);

        assertMissing(worldChunk(0, 0));
        assertMissing(worldChunk(0, 1));
        assertFile(backup(0, 0), "zero");
        assertFile(backup(0, 1), "one");
        assertFile(worldChunk(8, 8), "unrelated");
        assertFile(notes, "keep");
        assertMissing(marker(0, 0));
        assertMissing(marker(0, 1));

        ChunkFiles.apply(world, job, points, false);

        assertFile(backup(0, 0), "zero");
        assertFile(backup(0, 1), "one");
    }

    @Test
    void resetRecordsMissingChunksWithoutCreatingBackups() throws IOException {
        write(worldChunk(2, 2), "present");

        ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(2, 2)), false);

        assertTrue(Files.isRegularFile(marker(1, 1), LinkOption.NOFOLLOW_LINKS));
        assertMissing(backup(1, 1));
        assertMissing(worldChunk(1, 1));
        assertFile(backup(2, 2), "present");
        assertMissing(marker(2, 2));
    }

    @Test
    void restoreBacksUpCurrentChunksAndReplacesThemWithStagedCopies() throws IOException {
        write(worldChunk(1, 1), "current");
        write(incoming(1, 1), "staged");
        Path unrelated = worldChunk(9, 9);
        write(unrelated, "unrelated");

        ChunkFiles.apply(world, job, List.of(new ChunkPoint(1, 1)), true);

        assertFile(worldChunk(1, 1), "staged");
        assertFile(backup(1, 1), "current");
        assertFile(incoming(1, 1), "staged");
        assertFile(unrelated, "unrelated");
        assertMissing(marker(1, 1));
        assertMissing(work(1, 1));

        ChunkFiles.apply(world, job, List.of(new ChunkPoint(1, 1)), true);

        assertFile(worldChunk(1, 1), "staged");
        assertFile(backup(1, 1), "current");
    }

    @Test
    void restoreRecordsMissingWorldChunksAndStillAppliesStagedCopies() throws IOException {
        write(incoming(3, 3), "staged");

        ChunkFiles.apply(world, job, List.of(new ChunkPoint(3, 3)), true);

        assertFile(worldChunk(3, 3), "staged");
        assertTrue(Files.isRegularFile(marker(3, 3), LinkOption.NOFOLLOW_LINKS));
        assertMissing(backup(3, 3));
        assertMissing(work(3, 3));

        ChunkFiles.apply(world, job, List.of(new ChunkPoint(3, 3)), true);

        assertFile(worldChunk(3, 3), "staged");
        assertTrue(Files.isRegularFile(marker(3, 3), LinkOption.NOFOLLOW_LINKS));
    }

    @Test
    void restoreRefusesAnIncompleteJobBeforeChangingAnything() throws IOException {
        write(worldChunk(4, 4), "regenerated");
        write(backup(5, 5), "old");
        write(marker(5, 5), "present-marker");
        write(incoming(5, 5), "staged");

        assertThrows(IOException.class,
                () -> ChunkFiles.apply(world, job, List.of(new ChunkPoint(4, 4)), true));
        assertFile(worldChunk(4, 4), "regenerated");
        assertMissing(backup(4, 4));
        assertMissing(marker(4, 4));

        assertThrows(IOException.class,
                () -> ChunkFiles.apply(world, job, List.of(new ChunkPoint(5, 5)), true));
        assertMissing(worldChunk(5, 5));
        assertFile(backup(5, 5), "old");
        assertFile(marker(5, 5), "present-marker");
        assertFile(incoming(5, 5), "staged");
    }

    @Test
    void rejectsANonDirectoryChunkGroupBeforeChangingAnything() throws IOException {
        write(worldChunk(1, 1), "valid");
        Path blocker = world.resolve("map").resolve("2");
        Files.writeString(blocker, "not a directory");

        assertThrows(IOException.class, () -> ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(2, 1)), false));

        assertFile(worldChunk(1, 1), "valid");
        assertMissing(backup(1, 1));
        assertMissing(worldChunk(2, 1));
    }

    @Test
    void rejectsSymbolicLinkTraversalInAChunkPath() throws IOException {
        Path outside = Files.createDirectories(root.resolve("outside"));
        write(outside.resolve("1.bin"), "outside");
        Path group = world.resolve("map").resolve("7");
        Files.createDirectories(group.getParent());
        try {
            Files.createSymbolicLink(group, outside);
        } catch (UnsupportedOperationException | IOException failure) {
            Assumptions.assumeTrue(false, "Symbolic links are not supported: " + failure.getMessage());
        }
        write(worldChunk(1, 1), "valid");

        assertThrows(IOException.class, () -> ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(7, 1)), false));

        assertFile(outside.resolve("1.bin"), "outside");
        assertFile(worldChunk(1, 1), "valid");
        assertMissing(backup(1, 1));

        Path jobGroup = job.resolve("original").resolve("8");
        Files.createDirectories(jobGroup.getParent());
        Files.createSymbolicLink(jobGroup, outside);
        write(worldChunk(8, 1), "valid-job");

        assertThrows(IOException.class, () -> ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(8, 1)), false));

        assertFile(worldChunk(8, 1), "valid-job");
    }

    @Test
    void rejectsMissingOrOverlappingRoots() throws IOException {
        Path missing = root.resolve("missing");
        assertThrows(IOException.class, () -> ChunkFiles.apply(missing, job, List.of(), false));

        Path file = root.resolve("file");
        Files.writeString(file, "not a directory");
        assertThrows(IOException.class, () -> ChunkFiles.apply(file, job, List.of(), false));
        assertThrows(IOException.class, () -> ChunkFiles.apply(world, file, List.of(), false));

        Path nested = Files.createDirectories(world.resolve("nested-job"));
        assertThrows(IOException.class, () -> ChunkFiles.apply(world, nested, List.of(), false));
    }

    @Test
    void rejectsDuplicateChunkPoints() {
        assertThrows(IOException.class, () -> ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(1, 1)), false));
    }

    @Test
    void rollsBackCompletedMovesWhenALaterMoveFailsAndRetainsTheBackup() throws IOException {
        write(worldChunk(1, 1), "first");
        write(worldChunk(2, 2), "second");

        assertThrows(IOException.class, () -> ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(2, 2)), false, failOnMove(2)));

        assertFile(worldChunk(1, 1), "first");
        assertFile(worldChunk(2, 2), "second");
        assertFile(backup(1, 1), "first");
        assertMissing(backup(2, 2));
        assertMissing(marker(1, 1));
        assertMissing(marker(2, 2));
        assertMissing(work(1, 1));
    }

    @Test
    void rollsBackReplacedChunksWhenALaterCopyFailsAndRetainsTheBackups() throws IOException {
        write(worldChunk(1, 1), "regen-first");
        write(worldChunk(2, 2), "regen-second");
        write(incoming(1, 1), "new-first");
        write(incoming(2, 2), "new-second");

        assertThrows(IOException.class, () -> ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(2, 2)), true, failOnCopy(2)));

        assertFile(worldChunk(1, 1), "regen-first");
        assertFile(worldChunk(2, 2), "regen-second");
        assertFile(backup(1, 1), "regen-first");
        assertFile(backup(2, 2), "regen-second");
        assertFile(incoming(1, 1), "new-first");
        assertFile(incoming(2, 2), "new-second");
        assertMissing(work(1, 1));
        assertMissing(work(2, 2));
    }

    @Test
    void refusesAResetWhenTheRetainedBackupDiffers() throws IOException {
        write(worldChunk(6, 6), "world");
        write(backup(6, 6), "backup");

        assertThrows(IOException.class,
                () -> ChunkFiles.apply(world, job, List.of(new ChunkPoint(6, 6)), false));

        assertFile(worldChunk(6, 6), "world");
        assertFile(backup(6, 6), "backup");
    }

    @Test
    void resumesAnInterruptedResetWithoutOverwritingBackups() throws IOException {
        write(backup(1, 1), "kept");
        write(worldChunk(2, 2), "pending");
        write(marker(3, 3), "present-marker");
        write(backup(4, 4), "same");
        write(worldChunk(4, 4), "same");

        ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(2, 2), new ChunkPoint(3, 3),
                        new ChunkPoint(4, 4)), false);

        assertFile(backup(1, 1), "kept");
        assertMissing(worldChunk(1, 1));
        assertFile(backup(2, 2), "pending");
        assertMissing(worldChunk(2, 2));
        assertFile(marker(3, 3), "present-marker");
        assertMissing(worldChunk(3, 3));
        assertFile(backup(4, 4), "same");
        assertMissing(worldChunk(4, 4));
    }

    @Test
    void resumesAnInterruptedRestoreAndCompletesRemainingChunks() throws IOException {
        write(backup(1, 1), "old-first");
        write(worldChunk(1, 1), "new-first");
        write(worldChunk(2, 2), "regen-second");
        write(marker(3, 3), "present-marker");
        write(incoming(1, 1), "new-first");
        write(incoming(2, 2), "new-second");
        write(incoming(3, 3), "new-third");

        ChunkFiles.apply(world, job,
                List.of(new ChunkPoint(1, 1), new ChunkPoint(2, 2), new ChunkPoint(3, 3)), true);

        assertFile(worldChunk(1, 1), "new-first");
        assertFile(worldChunk(2, 2), "new-second");
        assertFile(worldChunk(3, 3), "new-third");
        assertFile(backup(1, 1), "old-first");
        assertFile(backup(2, 2), "regen-second");
        assertFile(marker(3, 3), "present-marker");
        assertMissing(work(1, 1));
        assertMissing(work(2, 2));
        assertMissing(work(3, 3));
    }

    private Path worldChunk(int x, int y) {
        return world.resolve("map").resolve(Integer.toString(x)).resolve(y + ".bin");
    }

    private Path backup(int x, int y) {
        return job.resolve("original").resolve(Integer.toString(x)).resolve(y + ".bin");
    }

    private Path marker(int x, int y) {
        return job.resolve("missing").resolve(Integer.toString(x)).resolve(y + ".marker");
    }

    private Path incoming(int x, int y) {
        return job.resolve("incoming").resolve(Integer.toString(x)).resolve(y + ".bin");
    }

    private Path work(int x, int y) {
        return job.resolve("work").resolve(Integer.toString(x)).resolve(y + ".bin");
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static void assertFile(Path file, String content) throws IOException {
        assertTrue(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS), "Expected file " + file);
        assertEquals(content, Files.readString(file));
    }

    private static void assertMissing(Path file) {
        assertFalse(Files.exists(file, LinkOption.NOFOLLOW_LINKS), "Expected no file at " + file);
    }

    private static ChunkFiles.FileOps failOnMove(int index) {
        return new FailingOps(index, 0);
    }

    private static ChunkFiles.FileOps failOnCopy(int index) {
        return new FailingOps(0, index);
    }

    /**
     * Delegates file operations to the default file system and fails selected operations.
     */
    private static final class FailingOps implements ChunkFiles.FileOps {

        private final int moveFailure;
        private final int copyFailure;
        private int moves;
        private int copies;

        /**
         * Creates file operations that fail on the selected move or copy.
         *
         * @param moveFailure one-based move to fail, or {@code 0} to never fail a move
         * @param copyFailure one-based copy to fail, or {@code 0} to never fail a copy
         */
        private FailingOps(int moveFailure, int copyFailure) {
            this.moveFailure = moveFailure;
            this.copyFailure = copyFailure;
        }

        /**
         * Moves a file with an atomic move and fails the selected move.
         *
         * @param source  file to move
         * @param target  destination file
         * @param replace whether an existing target may be replaced
         * @throws IOException on the selected move or when the move fails
         */
        @Override
        public void move(Path source, Path target, boolean replace) throws IOException {
            moves++;
            if (moves == moveFailure) {
                throw new IOException("Injected move failure");
            }
            if (replace) {
                Files.move(source, target,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            }
        }

        /**
         * Copies a file over the target and fails the selected copy.
         *
         * @param source file to copy
         * @param target destination file
         * @throws IOException on the selected copy or when the copy fails
         */
        @Override
        public void copy(Path source, Path target) throws IOException {
            copies++;
            if (copies == copyFailure) {
                throw new IOException("Injected copy failure");
            }
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
