package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies backup identifier handling and archive extraction of selected map chunks.
 */
class ChunkSourceTest {

    private static final String SERVER = "Alpha";

    @Test
    void validIdAcceptsOnlyUuidAndKnownBackupTypes() {
        assertTrue(ChunkSource.validId(UUID.randomUUID().toString()));
        assertTrue(ChunkSource.validId("0F8FAD5B-D9CB-469F-A165-70867728950E"));
        assertTrue(ChunkSource.validId("period:0"));
        assertTrue(ChunkSource.validId("startup:42"));
        assertTrue(ChunkSource.validId("version:7"));
        assertFalse(ChunkSource.validId(null));
        assertFalse(ChunkSource.validId(""));
        assertFalse(ChunkSource.validId("period"));
        assertFalse(ChunkSource.validId("period:"));
        assertFalse(ChunkSource.validId("period:-1"));
        assertFalse(ChunkSource.validId("period:1.5"));
        assertFalse(ChunkSource.validId("other:1"));
        assertFalse(ChunkSource.validId("period:1:2"));
        assertFalse(ChunkSource.validId("period:2147483648"));
        assertFalse(ChunkSource.validId("0f8fad5b-d9cb-469f-a165-70867728950"));
    }

    @Test
    void stagesUuidBackupChunksIntoIncoming(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        String id = UUID.randomUUID().toString();
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("survivex").resolve(id));
        Files.writeString(backup.resolve("server.name"), SERVER + "\n");
        byte[] first = chunk(48);
        byte[] second = chunk(24);
        writeZip(backup.resolve("world.zip"),
                ZipItem.file(chunkName(SERVER, 0, 0), first),
                ZipItem.file(chunkName(SERVER, 1, -2), second),
                ZipItem.file(chunkName(SERVER, 9, 9), chunk(8)),
                ZipItem.file(chunkName("Other", 0, 0), chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));

        ChunkSource.stage(cache, SERVER, id.toUpperCase(Locale.ROOT),
                List.of(new ChunkPoint(0, 0), new ChunkPoint(1, -2)), job);

        Path incoming = job.resolve("incoming");
        assertArrayEquals(first, Files.readAllBytes(incoming.resolve("0").resolve("0.bin")));
        assertArrayEquals(second, Files.readAllBytes(incoming.resolve("1").resolve("-2.bin")));
        assertFalse(Files.exists(incoming.resolve("9")));
    }

    @Test
    void publishesStagesAndAppliesUuidBackupEndToEnd(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path world = Files.createDirectories(root.resolve("world"));
        Files.writeString(world.resolve("map_t.bin"), "map");
        byte[] currentPlayers = "current-players".getBytes(StandardCharsets.UTF_8);
        Files.write(world.resolve("players.db"), currentPlayers);
        byte[] originalChunk = chunk(16);
        byte[] otherWorldChunk = chunk(20);
        Path requested = world.resolve("map").resolve("0").resolve("0.bin");
        Path other = world.resolve("map").resolve("1").resolve("1.bin");
        Files.createDirectories(requested.getParent());
        Files.createDirectories(other.getParent());
        Files.write(requested, originalChunk);
        Files.write(other, otherWorldChunk);

        UUID id = UUID.randomUUID();
        BackupStore store = new BackupStore(cache.resolve("backups").resolve("survivex"), SERVER);
        Path staging = store.createStaging(id);
        byte[] backupChunk = chunk(32);
        byte[] otherBackupChunk = chunk(28);
        writeZip(staging.resolve("backup_1.zip.tmp"),
                ZipItem.file("Saves/Multiplayer/" + SERVER + "/map_t.bin",
                        "map".getBytes(StandardCharsets.UTF_8)),
                ZipItem.file("Saves/Multiplayer/" + SERVER + "/players.db",
                        "backup-players".getBytes(StandardCharsets.UTF_8)),
                ZipItem.file(chunkName(SERVER, 0, 0), backupChunk),
                ZipItem.file(chunkName(SERVER, 1, 1), otherBackupChunk));
        Files.writeString(staging.resolve("survivex.db"), "database");
        store.publish(id, staging, world);

        Path job = Files.createDirectory(root.resolve("job"));
        List<ChunkPoint> points = List.of(new ChunkPoint(0, 0));
        ChunkSource.stage(cache, SERVER, id.toString(), points, job);
        assertArrayEquals(originalChunk, Files.readAllBytes(requested));
        ChunkFiles.apply(world, job, points, true);

        assertArrayEquals(backupChunk, Files.readAllBytes(requested));
        assertArrayEquals(otherWorldChunk, Files.readAllBytes(other));
        assertArrayEquals(currentPlayers, Files.readAllBytes(world.resolve("players.db")));
        assertArrayEquals(originalChunk,
                Files.readAllBytes(job.resolve("original").resolve("0").resolve("0.bin")));
        assertFalse(Files.exists(job.resolve("incoming").resolve("1")));
    }

    @Test
    void stagesCounterBackupWithBackslashEntries(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("startup"));
        byte[] data = chunk(40);
        writeZip(backup.resolve("backup_4.zip"),
                ZipItem.file("Saves\\Multiplayer\\" + SERVER + "\\map\\3\\5.bin", data));
        Path job = Files.createDirectory(root.resolve("job"));

        ChunkSource.stage(cache, SERVER, "startup:4", List.of(new ChunkPoint(3, 5)), job);

        Path staged = job.resolve("incoming").resolve("3").resolve("5.bin");
        assertArrayEquals(data, Files.readAllBytes(staged));
    }

    @Test
    void missingChunkRefusesTheWholeJob(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        writeZip(backup.resolve("backup_1.zip"), ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0), new ChunkPoint(1, 1)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    @Test
    void missingArchiveIsRefused(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "version:2",
                List.of(new ChunkPoint(0, 0)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    @Test
    void uuidBackupRequiresMatchingServerName(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        String id = UUID.randomUUID().toString();
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("survivex").resolve(id));
        writeZip(backup.resolve("world.zip"), ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, id,
                List.of(new ChunkPoint(0, 0)), job));

        Files.writeString(backup.resolve("server.name"), "Beta");
        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, id,
                List.of(new ChunkPoint(0, 0)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    @Test
    void corruptInternalCrcIsRefused(@TempDir Path root) throws IOException {
        byte[] data = chunk(32);
        data[ChunkSource.HEADER_SIZE] ^= 0x01;

        assertRefused(root, data);
    }

    @Test
    void declaredLengthMismatchIsRefused(@TempDir Path root) throws IOException {
        byte[] data = chunk(16);
        ByteBuffer.wrap(data).putInt(ChunkSource.LENGTH_OFFSET, data.length + 1);

        assertRefused(root, data);
    }

    @Test
    void unsupportedWorldVersionIsRefused(@TempDir Path root) throws IOException {
        byte[] data = chunk(16);
        ByteBuffer.wrap(data).putInt(1, ChunkSource.WORLD_VERSION + 1);

        assertRefused(root, data);
    }

    @Test
    void zeroLengthChunkIsRefused(@TempDir Path root) throws IOException {
        assertRefused(root, new byte[0]);
    }

    @Test
    void headerOnlyChunkIsRefused(@TempDir Path root) throws IOException {
        assertRefused(root, chunk(0));
    }

    @Test
    void oversizedChunkIsRefused(@TempDir Path root) throws IOException {
        assertRefused(root, new byte[ChunkSource.MAX_CHUNK_BYTES + 1]);
    }

    @Test
    void duplicateArchiveEntriesAreRefused(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        String name = chunkName(SERVER, 0, 0);
        writeZip(backup.resolve("backup_1.zip"),
                ZipItem.file(name, chunk(8)),
                ZipItem.file(name.replace('/', '\\'), chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    @Test
    void traversalEntryIsRefused(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        writeZip(backup.resolve("backup_1.zip"),
                ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)),
                ZipItem.file("../escape.bin", chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    @Test
    void symbolicLinkArchiveIsRefused(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path real = root.resolve("real.zip");
        writeZip(real, ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        Path archive = backup.resolve("backup_1.zip");
        try {
            Files.createSymbolicLink(archive, real);
        } catch (UnsupportedOperationException | IOException failure) {
            Assumptions.assumeTrue(false, "Symbolic links are not supported: " + failure.getMessage());
        }
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0)), job));
    }

    @Test
    void symbolicLinkBackupDirectoryIsRefused(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        String id = UUID.randomUUID().toString();
        Path outside = Files.createDirectories(root.resolve("outside"));
        Files.writeString(outside.resolve("server.name"), SERVER);
        writeZip(outside.resolve("world.zip"), ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("survivex"));
        try {
            Files.createSymbolicLink(backup.resolve(id), outside);
        } catch (UnsupportedOperationException | IOException failure) {
            Assumptions.assumeTrue(false, "Symbolic links are not supported: " + failure.getMessage());
        }
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, id,
                List.of(new ChunkPoint(0, 0)), job));
    }

    @Test
    void existingIncomingDirectoryIsNotOverwritten(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        writeZip(backup.resolve("backup_1.zip"), ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));
        Path incoming = Files.createDirectories(job.resolve("incoming"));
        Files.writeString(incoming.resolve("keep.txt"), "keep");

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0)), job));
        assertEquals("keep", Files.readString(incoming.resolve("keep.txt")));
    }

    @Test
    void duplicateRequestedPointIsRefused(@TempDir Path root) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        writeZip(backup.resolve("backup_1.zip"), ZipItem.file(chunkName(SERVER, 0, 0), chunk(8)));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0), new ChunkPoint(0, 0)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    /**
     * Writes one valid or invalid chunk into a counter backup and asserts that staging is refused.
     *
     * @param root temporary test root
     * @param data chunk bytes placed into the archive
     * @throws IOException if the fixture cannot be created
     */
    private static void assertRefused(Path root, byte[] data) throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        Path backup = Files.createDirectories(cache.resolve("backups").resolve("period"));
        writeZip(backup.resolve("backup_1.zip"), ZipItem.file(chunkName(SERVER, 0, 0), data));
        Path job = Files.createDirectory(root.resolve("job"));

        assertThrows(IOException.class, () -> ChunkSource.stage(cache, SERVER, "period:1",
                List.of(new ChunkPoint(0, 0)), job));
        assertFalse(Files.exists(job.resolve("incoming")));
    }

    /**
     * Builds a chunk whose header passes the Build 42 checks and whose body has the given size.
     *
     * @param bodySize number of bytes after the 17-byte header
     * @return chunk bytes with a valid version, length and internal CRC
     */
    private static byte[] chunk(int bodySize) {
        byte[] bytes = new byte[ChunkSource.HEADER_SIZE + bodySize];
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        buffer.putInt(1, ChunkSource.WORLD_VERSION);
        buffer.putInt(ChunkSource.LENGTH_OFFSET, bytes.length);
        CRC32 crc = new CRC32();
        crc.update(bytes, ChunkSource.HEADER_SIZE, bodySize);
        buffer.putLong(ChunkSource.CRC_OFFSET, crc.getValue());
        return bytes;
    }

    /**
     * Builds the exact archive entry name of a map chunk.
     *
     * @param server server directory name
     * @param x      chunk X coordinate
     * @param y      chunk Y coordinate
     * @return forward-slash archive entry name
     */
    private static String chunkName(String server, int x, int y) {
        return "Saves/Multiplayer/" + server + "/map/" + x + "/" + y + ".bin";
    }

    /**
     * Writes a ZIP archive with the given entries.
     *
     * @param file  archive file
     * @param items entries to write
     * @throws IOException if the archive cannot be written
     */
    private static void writeZip(Path file, ZipItem... items) throws IOException {
        Files.createDirectories(file.getParent());
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(file))) {
            for (ZipItem item : items) {
                ZipEntry entry = new ZipEntry(item.name());
                output.putNextEntry(entry);
                output.write(item.data());
                output.closeEntry();
            }
        }
    }

    /**
     * One entry of a test archive.
     *
     * @param name entry name
     * @param data uncompressed bytes
     */
    private record ZipItem(String name, byte[] data) {

        /**
         * Creates a regular file entry.
         *
         * @param name entry name
         * @param data uncompressed bytes
         * @return regular entry
         */
        static ZipItem file(String name, byte[] data) {
            return new ZipItem(name, data);
        }
    }
}
