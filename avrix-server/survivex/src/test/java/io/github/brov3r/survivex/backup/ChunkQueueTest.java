package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies chunk job staging, atomic handoff, cancellation and failure reporting on a temporary
 * state tree.
 */
class ChunkQueueTest {

    private static final String SERVER = "test-server";

    @TempDir
    Path directory;

    private ChunkQueue queue;

    @AfterEach
    void closeQueue() {
        if (queue != null) {
            queue.close();
            queue = null;
        }
    }

    @Test
    void publishesRestoreJobOnlyAfterStagingCompletes() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ChunkQueue target = newQueue((cache, server, backupId, points, job) -> {
            started.countDown();
            await(release);
            Path chunk = job.resolve("incoming").resolve("1").resolve("2.bin");
            Files.createDirectories(chunk.getParent());
            Files.writeString(chunk, Integer.toString(points.size()));
        });

        UUID id = target.submit(true, "period:1", new ChunkArea(1, 2, 2, 3));
        assertTrue(started.await(5, TimeUnit.SECONDS), "The staging worker did not start");
        assertEquals(ChunkQueue.State.STAGING, target.status().state());
        assertFalse(Files.exists(target.pendingMarker()), "A stage job must not be visible yet");
        assertTrue(target.pending(), "An in-flight staging job must block other submissions");
        assertThrows(IllegalStateException.class,
                () -> target.submit(true, "period:1", new ChunkArea(1, 2, 1, 2)));

        release.countDown();
        ChunkQueue.Status status = awaitState(target, ChunkQueue.State.QUEUED);

        assertEquals(id, status.id());
        assertTrue(Files.isRegularFile(target.pendingMarker()));
        ChunkJob job = ChunkJob.decode(Files.readString(target.pendingMarker()));
        assertEquals(id, job.id());
        assertTrue(job.restore());
        assertEquals("period:1", job.backupId());
        assertEquals(4, job.points().size());
        assertTrue(Files.isRegularFile(target.jobDirectory().resolve("incoming").resolve("1").resolve("2.bin")));
    }

    @Test
    void cancelDuringStagingRemovesTheHandoffAndKeepsUnrelatedFiles() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ChunkQueue target = newQueue((cache, server, backupId, points, job) -> {
            started.countDown();
            await(release);
            Path chunk = job.resolve("incoming").resolve("3").resolve("4.bin");
            Files.createDirectories(chunk.getParent());
            Files.writeString(chunk, "staged");
        });

        UUID id = target.submit(true, "period:2", new ChunkArea(3, 4, 3, 4));
        assertTrue(started.await(5, TimeUnit.SECONDS), "The staging worker did not start");

        Path unrelated = directory.resolve("SurviveX").resolve("keep.txt");
        Files.writeString(unrelated, "keep");
        Path original = target.jobDirectory().resolve("original").resolve("3").resolve("4.bin");
        Files.createDirectories(original.getParent());
        Files.writeString(original, "original");

        ChunkQueue.CancelResult cancelled = target.cancel();
        assertEquals(ChunkQueue.CancelKind.CANCELLING, cancelled.kind());
        assertEquals(id, cancelled.id());

        release.countDown();
        awaitState(target, ChunkQueue.State.IDLE);

        assertFalse(Files.exists(target.pendingMarker()), "A cancelled stage must not be published");
        try (Stream<Path> files = Files.list(target.jobDirectory().getParent())) {
            assertEquals(0L, files.filter(path -> path.getFileName().toString()
                            .startsWith(".staging-")).count(),
                    "The cancelled staging directory must be removed");
        }
        assertEquals("original", Files.readString(original),
                "Cancelling a restore must retain original chunk backups");
        assertTrue(Files.exists(unrelated), "Cancelling a job must not remove unrelated files");
    }

    @Test
    void stagingFailureIsReportedAndDoesNotPublishAJob() throws IOException {
        ChunkQueue target = newQueue((cache, server, backupId, points, job) -> {
            throw new IOException("boom");
        });

        UUID id = target.submit(true, "startup:1", new ChunkArea(6, 7, 6, 7));
        ChunkQueue.Status status = awaitState(target, ChunkQueue.State.FAILED);

        assertEquals(id, status.id());
        assertTrue(status.error().contains("boom"), "The failure text must be reported: " + status.error());
        assertFalse(Files.exists(target.pendingMarker()), "A failed stage must not publish a marker");
        try (Stream<Path> files = Files.list(target.jobDirectory().getParent())) {
            assertEquals(0L, files.filter(path -> path.getFileName().toString()
                            .startsWith(".staging-")).count(),
                    "A failed stage must remove its temporary directory");
        }
    }

    @Test
    void resetJobIsPublishedImmediatelyAndCanBeCancelled() throws IOException {
        AtomicBoolean staged = new AtomicBoolean();
        ChunkQueue target = newQueue((cache, server, backupId, points, job) -> staged.set(true));

        UUID id = target.submit(false, null, new ChunkArea(8, 9, 8, 9));

        assertEquals(ChunkQueue.State.QUEUED, target.status().state());
        assertFalse(staged.get(), "A reset job must not use the backup stager");
        ChunkJob job = ChunkJob.decode(Files.readString(target.pendingMarker()));
        assertEquals(id, job.id());
        assertFalse(job.restore());
        assertEquals("", job.backupId());

        assertThrows(IllegalStateException.class,
                () -> target.submit(true, "version:1", new ChunkArea(1, 1, 1, 1)));

        ChunkQueue.CancelResult cancelled = target.cancel();
        assertEquals(ChunkQueue.CancelKind.CANCELLED, cancelled.kind());
        assertEquals(id, cancelled.id());
        assertFalse(Files.exists(target.pendingMarker()));
        assertTrue(Files.isDirectory(target.jobDirectory()),
                "The single job directory must be retained after cancellation");
        assertEquals(ChunkQueue.State.IDLE, target.status().state());
    }

    @Test
    void appliesResetThenRestoreWithSeparateArchivedOriginals() throws IOException {
        Path world = directory.resolve("world");
        Path chunk = world.resolve("map").resolve("1").resolve("2.bin");
        Files.createDirectories(chunk.getParent());
        Files.writeString(chunk, "original");

        ChunkQueue target = newQueue((cache, server, backupId, points, job) -> {
            Path incoming = job.resolve("incoming").resolve("1").resolve("2.bin");
            Files.createDirectories(incoming.getParent());
            Files.writeString(incoming, "restored");
        });

        UUID resetId = target.submit(false, null, new ChunkArea(1, 2, 1, 2));
        target.applyPending();

        assertFalse(Files.exists(target.pendingMarker()));
        assertFalse(Files.exists(chunk), "A reset must move the world chunk out for regeneration");
        Path resetOriginal = completed(target, resetId)
                .resolve("original").resolve("1").resolve("2.bin");
        assertEquals("original", Files.readString(resetOriginal));
        Path resetIncoming = completed(target, resetId)
                .resolve("incoming").resolve("1").resolve("2.bin");
        assertFalse(Files.exists(resetIncoming),
                "A reset job must not keep a staged restore file");

        Files.writeString(chunk, "regenerated");
        UUID restoreId = target.submit(true, "period:1", new ChunkArea(1, 2, 1, 2));
        awaitState(target, ChunkQueue.State.QUEUED);
        target.applyPending();

        assertEquals("restored", Files.readString(chunk));
        Path restoreOriginal = completed(target, restoreId)
                .resolve("original").resolve("1").resolve("2.bin");
        assertEquals("regenerated", Files.readString(restoreOriginal),
                "Each job must keep the original chunk it replaced");
        assertEquals("original", Files.readString(resetOriginal),
                "An earlier original must survive a later job");
        Path restoreIncoming = completed(target, restoreId)
                .resolve("incoming").resolve("1").resolve("2.bin");
        assertEquals("restored", Files.readString(restoreIncoming),
                "The staged restore file must survive with its job archive");
    }

    @Test
    void cancelWithoutAJobIsIdle() throws IOException {
        ChunkQueue target = newQueue((cache, server, backupId, points, job) -> {
            Files.writeString(job.resolve("chunk.bin"), "staged");
        });

        assertEquals(ChunkQueue.CancelKind.IDLE, target.cancel().kind());
        assertEquals(ChunkQueue.State.IDLE, target.status().state());
    }

    /**
     * Returns the archive directory of an applied job.
     *
     * @param target queue that owns the job directory
     * @param id     applied job identifier
     * @return sibling archive directory of the reusable job directory
     */
    private static Path completed(ChunkQueue target, UUID id) {
        return target.jobDirectory().getParent().resolve("completed-" + id);
    }

    /**
     * Creates a queue for the temporary world as the test's active queue.
     *
     * @param stager staging operation used by the queue
     * @return queue bound to the temporary state tree
     * @throws IOException if the world directory cannot be created
     */
    private ChunkQueue newQueue(ChunkQueue.Stager stager) throws IOException {
        Path world = directory.resolve("world");
        Files.createDirectories(world);
        queue = new ChunkQueue(directory.resolve("SurviveX"), directory.resolve("cache"),
                world, SERVER, stager);
        return queue;
    }

    /**
     * Waits for a queue state and returns the matching status.
     *
     * @param target queue to poll
     * @param state  expected state
     * @return status observed in the expected state
     */
    private static ChunkQueue.Status awaitState(ChunkQueue target, ChunkQueue.State state) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        ChunkQueue.Status status = target.status();
        while (status.state() != state && System.nanoTime() < deadline) {
            try {
                Thread.sleep(10L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("Interrupted while waiting for " + state, ex);
            }
            status = target.status();
        }
        assertEquals(state, status.state(), "Timed out waiting for " + state + "; last status: " + status);
        return status;
    }

    /**
     * Waits for a test latch on the staging worker.
     *
     * @param latch latch to await
     */
    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The test staging latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The test staging worker was interrupted", ex);
        }
    }
}
