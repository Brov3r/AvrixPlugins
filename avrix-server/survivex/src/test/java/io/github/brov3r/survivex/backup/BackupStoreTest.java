package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a staged vanilla archive is checked before it becomes a visible backup.
 */
class BackupStoreTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("Publishes a verified ZIP and database snapshot under the job UUID")
    void publishesVerifiedBackup() throws IOException {
        Path root = directory.resolve("backups");
        Path world = createWorld("server");
        BackupStore store = new BackupStore(root, "server");
        UUID id = UUID.randomUUID();
        Path staging = store.createStaging(id);
        writeZip(staging.resolve("backup_1.zip.tmp"), List.of(
                "Saves\\Multiplayer\\server\\map_t.bin",
                "Saves\\Multiplayer\\server\\players.db",
                "options.ini"));
        Files.writeString(staging.resolve(BackupStore.DATABASE_ARCHIVE), "database", StandardCharsets.UTF_8);

        store.publish(id, staging, world);

        Path published = root.resolve(id.toString());
        assertTrue(Files.isRegularFile(published.resolve("world.zip")), "The world archive was not published");
        assertTrue(Files.isRegularFile(published.resolve(BackupStore.DATABASE_ARCHIVE)),
                "The database snapshot was not published");
        assertTrue(Files.isRegularFile(published.resolve("server.name")),
                "The server name marker was not published");
        assertFalse(Files.exists(published.resolve("backup_1.zip.tmp")), "The vanilla temporary archive remained");
        assertFalse(Files.exists(staging), "The staging directory remained after publishing");
        assertEquals(List.of(id), store.completed().stream().map(BackupStore.BackupRecord::id).toList());
    }

    @Test
    @DisplayName("Rejects an archive without the present player database and publishes nothing")
    void rejectsMissingPlayerDatabase() throws IOException {
        Path root = directory.resolve("backups");
        Path world = createWorld("server");
        BackupStore store = new BackupStore(root, "server");
        UUID id = UUID.randomUUID();
        Path staging = store.createStaging(id);
        writeZip(staging.resolve("backup_1.zip.tmp"), List.of(
                "Saves\\Multiplayer\\server\\map_t.bin"));
        Files.writeString(staging.resolve(BackupStore.DATABASE_ARCHIVE), "database", StandardCharsets.UTF_8);

        assertThrows(IOException.class, () -> store.publish(id, staging, world));

        assertFalse(Files.exists(root.resolve(id.toString())), "A rejected archive was published");
        assertFalse(Files.exists(staging), "The rejected staging directory remained");
        assertTrue(store.completed().isEmpty(), "A rejected archive was listed as completed");
    }

    @Test
    @DisplayName("Ignores directories without both expected archives")
    void ignoresIncompletePublishedDirectories() throws IOException {
        Path root = directory.resolve("backups");
        BackupStore store = new BackupStore(root, "server");
        UUID complete = UUID.randomUUID();
        UUID incomplete = UUID.randomUUID();
        UUID foreign = UUID.randomUUID();
        Files.createDirectories(root.resolve(complete.toString()));
        Files.writeString(root.resolve(complete.toString()).resolve("world.zip"), "zip", StandardCharsets.UTF_8);
        Files.writeString(root.resolve(complete.toString()).resolve(BackupStore.DATABASE_ARCHIVE),
                "database", StandardCharsets.UTF_8);
        Files.writeString(root.resolve(complete.toString()).resolve("server.name"), "server", StandardCharsets.UTF_8);
        Files.createDirectories(root.resolve(incomplete.toString()));
        Files.writeString(root.resolve(incomplete.toString()).resolve("world.zip"), "zip", StandardCharsets.UTF_8);
        Files.createDirectories(root.resolve(foreign.toString()));
        Files.writeString(root.resolve(foreign.toString()).resolve("world.zip"), "zip", StandardCharsets.UTF_8);
        Files.writeString(root.resolve(foreign.toString()).resolve(BackupStore.DATABASE_ARCHIVE),
                "database", StandardCharsets.UTF_8);
        Files.writeString(root.resolve(foreign.toString()).resolve("server.name"), "other", StandardCharsets.UTF_8);

        assertEquals(List.of(complete), store.completed().stream().map(BackupStore.BackupRecord::id).toList());
    }

    private Path createWorld(String serverName) throws IOException {
        Path world = directory.resolve("world").resolve(serverName);
        Files.createDirectories(world);
        Files.writeString(world.resolve("map_t.bin"), "world", StandardCharsets.UTF_8);
        Files.writeString(world.resolve("players.db"), "players", StandardCharsets.UTF_8);
        return world;
    }

    private static void writeZip(Path archive, List<String> entries) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive))) {
            for (String entry : entries) {
                output.putNextEntry(new ZipEntry(entry));
                output.write(entry.getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
    }
}
