package io.github.brov3r.survivex.world;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the one-shot handoff behavior of the scheduled world archive.
 */
class WipeArchiveTest {

    @Test
    void appliesDueWipeExactlyOnce(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        Path world = createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();
        Instant due = Instant.now().minusSeconds(5);

        archive.schedule(id, due);
        assertEquals(Optional.of(new WipeArchive.Plan(id, due)), archive.pending());

        archive.applyDue();

        assertFalse(Files.exists(world));
        assertEquals(Optional.of(id), archive.completed());
        assertTrue(archive.pending().isEmpty());
        Path backup = expectedBackup(saves, server, id);
        assertTrue(Files.isDirectory(backup));
        assertEquals("world", Files.readString(backup.resolve("map.bin")));

        Path recreated = createWorld(saves, server);
        archive.applyDue();
        assertTrue(Files.exists(recreated.resolve("map.bin")));
        assertEquals(Optional.of(id), archive.completed());
    }

    @Test
    void withoutScheduleLeavesWorldUntouched(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        Path world = createWorld(saves, "Alpha");

        new WipeArchive(saves, "Alpha").applyDue();

        assertTrue(Files.exists(world.resolve("map.bin")));
        assertFalse(Files.exists(saves.resolve("SurviveX")));
    }

    @Test
    void futureWipeIsNotApplied(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        Path world = createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();
        Instant due = Instant.now().plusSeconds(3600);

        archive.schedule(id, due);
        archive.applyDue();

        assertTrue(Files.exists(world.resolve("map.bin")));
        assertEquals(Optional.of(new WipeArchive.Plan(id, due)), archive.pending());
        assertTrue(archive.completed().isEmpty());
        assertFalse(Files.exists(expectedBackup(saves, server, id)));
    }

    @Test
    void cancelRemovesScheduledWipe(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        Path world = createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);

        archive.schedule(UUID.randomUUID(), Instant.now().minusSeconds(5));

        assertTrue(archive.cancel());
        assertTrue(archive.pending().isEmpty());
        archive.applyDue();
        assertTrue(Files.exists(world.resolve("map.bin")));
    }

    @Test
    void acknowledgeRemovesCompletedHandoff(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();

        archive.schedule(id, Instant.now().minusSeconds(5));
        archive.applyDue();
        assertEquals(Optional.of(id), archive.completed());

        archive.acknowledge(id);
        assertTrue(archive.completed().isEmpty());
        assertTrue(archive.pending().isEmpty());
        archive.acknowledge(id);
    }

    @Test
    void completedRequiresBackupAfterItIsMovedAway(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();

        archive.schedule(id, Instant.now().minusSeconds(5));
        archive.applyDue();
        Path backup = expectedBackup(saves, server, id);
        assertEquals(Optional.of(id), archive.completed());

        Path detached = root.resolve("detached-backup");
        Files.move(backup, detached);

        assertThrows(IOException.class, archive::completed);
        assertTrue(Files.exists(detached.resolve("map.bin")));
        assertTrue(Files.exists(findMarker(saves)));
    }

    @Test
    void completedRequiresBackupAfterItIsDeleted(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();

        archive.schedule(id, Instant.now().minusSeconds(5));
        archive.applyDue();
        Path backup = expectedBackup(saves, server, id);
        assertEquals(Optional.of(id), archive.completed());

        deleteRecursively(backup);

        assertThrows(IOException.class, archive::completed);
        assertTrue(Files.exists(findMarker(saves)));
    }

    @Test
    void missingWorldAndBackupIsRefused(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        Files.createDirectories(saves);
        WipeArchive archive = new WipeArchive(saves, "Alpha");
        UUID id = UUID.randomUUID();

        archive.schedule(id, Instant.now().minusSeconds(5));

        assertThrows(IllegalStateException.class, archive::applyDue);
        assertTrue(archive.pending().isPresent());
        assertTrue(archive.completed().isEmpty());
    }

    @Test
    void existingBackupIsNotOverwritten(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        Path world = createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();
        Path backup = expectedBackup(saves, server, id);
        Files.createDirectories(backup);
        Files.writeString(backup.resolve("keep.txt"), "keep");

        archive.schedule(id, Instant.now().minusSeconds(5));

        assertThrows(IllegalStateException.class, archive::applyDue);
        assertTrue(Files.exists(world.resolve("map.bin")));
        assertEquals("keep", Files.readString(backup.resolve("keep.txt")));
    }

    @Test
    void recoversAfterMoveBeforeCompletionWasRecorded(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        Path world = createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();
        Path backup = expectedBackup(saves, server, id);
        Files.createDirectories(backup.getParent());

        archive.schedule(id, Instant.now().minusSeconds(5));
        Files.move(world, backup);

        archive.applyDue();
        assertEquals(Optional.of(id), archive.completed());
        assertFalse(Files.exists(world));
        assertEquals("world", Files.readString(backup.resolve("map.bin")));

        Path recreated = createWorld(saves, server);
        archive.applyDue();
        assertTrue(Files.exists(recreated.resolve("map.bin")));
        assertEquals(Optional.of(id), archive.completed());
    }

    @Test
    void malformedHandoffFailsWithoutMoving(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        Path world = createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);

        archive.schedule(UUID.randomUUID(), Instant.now().minusSeconds(5));
        Path marker = findMarker(saves);
        Files.writeString(marker, "operation=not-a-uuid\n");

        assertThrows(IOException.class, archive::applyDue);
        assertTrue(Files.exists(world.resolve("map.bin")));
        assertTrue(Files.exists(marker));
    }

    @Test
    void scheduleDoesNotOverwriteExistingHandoff(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();
        Instant due = Instant.now().minusSeconds(5);

        archive.schedule(id, due);

        assertThrows(IOException.class,
                () -> archive.schedule(UUID.randomUUID(), Instant.now().minusSeconds(5)));
        assertEquals(Optional.of(new WipeArchive.Plan(id, due)), archive.pending());
    }

    @Test
    void handoffContainsNoPaths(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Alpha";
        createWorld(saves, server);
        WipeArchive archive = new WipeArchive(saves, server);
        UUID id = UUID.randomUUID();

        archive.schedule(id, Instant.now().minusSeconds(5));

        String text = Files.readString(findMarker(saves));
        assertTrue(text.contains(id.toString()));
        assertFalse(text.contains(root.toString()));
        assertFalse(text.contains(saves.toString()));
        assertFalse(text.contains(server));
    }

    @Test
    void rejectsUnsafeServerNames(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        Files.createDirectories(saves);

        assertThrows(IllegalArgumentException.class, () -> new WipeArchive(saves, ".."));
        assertThrows(IllegalArgumentException.class, () -> new WipeArchive(saves, "Sub/Other"));
        assertThrows(IllegalArgumentException.class, () -> new WipeArchive(saves, "Sub\\Other"));
        assertThrows(IllegalArgumentException.class, () -> new WipeArchive(saves, " Alpha"));
        assertThrows(IllegalArgumentException.class, () -> new WipeArchive(saves, "CON"));
    }

    @Test
    void refusesSymbolicLinkWorld(@TempDir Path root) throws IOException {
        Path saves = root.resolve("Saves");
        String server = "Linked";
        Path target = root.resolve("Elsewhere");
        Files.createDirectories(target);
        Files.writeString(target.resolve("map.bin"), "target");
        Path world = saves.resolve("Multiplayer").resolve(server);
        Files.createDirectories(world.getParent());
        try {
            Files.createSymbolicLink(world, target);
        } catch (UnsupportedOperationException | IOException failure) {
            Assumptions.assumeTrue(false, "Symbolic links are not supported: " + failure.getMessage());
        }
        WipeArchive archive = new WipeArchive(saves, server);
        archive.schedule(UUID.randomUUID(), Instant.now().minusSeconds(5));

        assertThrows(IOException.class, archive::applyDue);

        assertEquals("target", Files.readString(target.resolve("map.bin")));
        assertTrue(Files.isSymbolicLink(world));
    }

    /**
     * Creates a dedicated world folder with a marker file.
     *
     * @param saves  save root
     * @param server dedicated server name
     * @return created world folder
     * @throws IOException if the folder cannot be created
     */
    private static Path createWorld(Path saves, String server) throws IOException {
        Path world = saves.resolve("Multiplayer").resolve(server);
        Files.createDirectories(world);
        Files.writeString(world.resolve("map.bin"), "world");
        return world;
    }

    /**
     * Builds the expected backup folder of one operation.
     *
     * @param saves  save root
     * @param server dedicated server name
     * @param id     operation identifier
     * @return expected backup folder
     */
    private static Path expectedBackup(Path saves, String server, UUID id) {
        return saves.resolve("SurviveX").resolve("backups").resolve(server + "-backup-" + id);
    }

    /**
     * Deletes a directory tree in a temporary test location.
     *
     * @param path directory to delete
     * @throws IOException if an entry cannot be deleted
     */
    private static void deleteRecursively(Path path) throws IOException {
        try (Stream<Path> entries = Files.walk(path)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(entry);
            }
        }
    }

    /**
     * Finds the single handoff file of the server.
     *
     * @param saves save root
     * @return handoff file
     * @throws IOException if the handoff directory cannot be listed
     */
    private static Path findMarker(Path saves) throws IOException {
        Path directory = saves.resolve("SurviveX");
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".properties"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No wipe handoff found in " + directory));
        }
    }
}
