package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that consecutive chunk jobs keep the original chunks of every applied job and that a
 * marker left behind after a completed archive is retried safely.
 */
class SequentialChunksTest {

    private static final String SERVER = "test-server";

    @TempDir
    Path directory;

    private final List<ChunkQueue> queues = new ArrayList<>();

    @AfterEach
    void closeQueues() {
        for (ChunkQueue queue : queues) {
            queue.close();
        }
        queues.clear();
    }

    @Test
    void subsequentJobsKeepEveryOriginalVersionAcrossReopen() throws IOException {
        Path world = directory.resolve("world");
        Path chunk = world.resolve("map").resolve("1").resolve("2.bin");
        Files.createDirectories(chunk.getParent());
        Files.writeString(chunk, "first");

        ChunkQueue first = open();
        UUID firstId = first.submit(false, null, new ChunkArea(1, 2, 1, 2));
        first.applyPending();
        first.close();

        Path firstOriginal = completed(first, firstId)
                .resolve("original").resolve("1").resolve("2.bin");
        assertEquals("first", Files.readString(firstOriginal));
        assertFalse(Files.exists(chunk), "The first reset must move the chunk out of the world");
        assertFalse(Files.exists(first.jobDirectory()),
                "An applied job directory must be archived before the next job");

        Files.createDirectories(chunk.getParent());
        Files.writeString(chunk, "second");

        ChunkQueue reopened = open();
        UUID secondId = reopened.submit(false, null, new ChunkArea(1, 2, 1, 2));
        reopened.applyPending();

        Path secondOriginal = completed(reopened, secondId)
                .resolve("original").resolve("1").resolve("2.bin");
        assertEquals("second", Files.readString(secondOriginal),
                "The second job must capture the chunk it replaced");
        assertEquals("first", Files.readString(firstOriginal),
                "The first original must survive the second job");
        assertFalse(Files.exists(reopened.pendingMarker()));
        assertFalse(Files.exists(reopened.jobDirectory()));

        ChunkQueue inspected = open();
        assertEquals(ChunkQueue.State.IDLE, inspected.status().state());
        assertEquals("first", Files.readString(firstOriginal),
                "The first original must survive reopening the queue");
        assertEquals("second", Files.readString(secondOriginal),
                "The second original must survive reopening the queue");
    }

    @Test
    void completedArchiveWithLeftoverMarkerIsClearedWithoutReapplying() throws IOException {
        Path world = directory.resolve("world");
        Path chunk = world.resolve("map").resolve("1").resolve("2.bin");
        Files.createDirectories(chunk.getParent());
        Files.writeString(chunk, "original");

        ChunkQueue target = open();
        UUID id = target.submit(false, null, new ChunkArea(1, 2, 1, 2));
        ChunkJob job = ChunkJob.decode(Files.readString(target.pendingMarker()));

        // Simulate a crash after the archive move but before the marker deletion.
        ChunkFiles.apply(world, target.jobDirectory(), job.points(), job.restore());
        Path completed = completed(target, id);
        Files.move(target.jobDirectory(), completed, StandardCopyOption.ATOMIC_MOVE);

        assertTrue(Files.exists(target.pendingMarker()));
        assertFalse(Files.exists(target.jobDirectory()));

        target.applyPending();

        assertFalse(Files.exists(target.pendingMarker()),
                "The stale marker must be cleared without reapplying");
        assertFalse(Files.exists(target.jobDirectory()));
        assertFalse(Files.exists(chunk));
        assertEquals("original", Files.readString(
                completed.resolve("original").resolve("1").resolve("2.bin")));
    }

    /**
     * Opens a queue on the temporary world without starting a restore job.
     *
     * @return queue bound to the temporary state tree
     * @throws IOException if the world directory cannot be created
     */
    private ChunkQueue open() throws IOException {
        Path world = directory.resolve("world");
        Files.createDirectories(world);
        ChunkQueue queue = new ChunkQueue(directory.resolve("SurviveX"), directory.resolve("cache"),
                world, SERVER, (cache, server, backupId, points, job) -> {
                    throw new IOException("Unexpected restore staging");
                });
        queues.add(queue);
        return queue;
    }

    /**
     * Returns the archive directory of an applied job.
     *
     * @param queue queue that owns the job directory
     * @param id    applied job identifier
     * @return sibling archive directory of the reusable job directory
     */
    private static Path completed(ChunkQueue queue, UUID id) {
        return queue.jobDirectory().getParent().resolve("completed-" + id);
    }
}
