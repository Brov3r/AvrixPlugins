package io.github.brov3r.survivex.backup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Extracts the selected map chunks of a SurviveX world backup for an offline restore.
 * <p>
 * A backup is addressed either by a UUID directory that contains {@code world.zip} and a sibling
 * {@code server.name} file, or by a periodic, startup or version counter that maps to
 * {@code backups/<type>/backup_<N>.zip}. Only the requested {@code map/<x>/<y>.bin} entries are
 * copied. The destination is always derived from the requested chunk coordinates, never from the
 * archive entry name, so a malicious archive cannot choose a file-system location.
 * <p>
 * The whole archive is validated before anything is committed. Traversal names, absolute names,
 * filesystem links and reparse points, duplicate entries, missing chunks, empty or oversized chunks,
 * unsupported world versions, length mismatches and CRC mismatches refuse the job. Files are written
 * into a private staging directory that is atomically moved to {@code incoming} only after every
 * requested chunk passed validation, so a failed restore never exposes a partial set of chunks.
 */
final class ChunkSource {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChunkSource.class);

    private static final Pattern UUID_ID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern DRIVE_NAME = Pattern.compile("[A-Za-z]:");
    private static final Set<String> BACKUP_TYPES = Set.of("period", "startup", "version");
    private static final String SERVER_NAME_FILE = "server.name";
    private static final String WORLD_ARCHIVE = "world.zip";
    private static final String SAVES_PREFIX = "Saves/Multiplayer/";
    private static final String MAP_SEGMENT = "/map/";
    private static final String CHUNK_SUFFIX = ".bin";
    private static final int MAX_SERVER_NAME_BYTES = 1024;
    private static final int MAX_ENTRY_NAME_LENGTH = 1024;
    private static final int COPY_BUFFER_BYTES = 8192;

    static final int HEADER_SIZE = 17;
    static final int LENGTH_OFFSET = 5;
    static final int CRC_OFFSET = 9;
    static final int WORLD_VERSION = 251;
    static final int MAX_CHUNK_BYTES = 16 * 1024 * 1024;

    /**
     * Prevents instantiation of the static extraction entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private ChunkSource() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Extracts the requested chunks of a backup into {@code job/incoming/<x>/<y>.bin}.
     * <p>
     * The job directory must already exist and must not contain an {@code incoming} directory,
     * because a staged set is never overwritten. All requested chunks are located and every archive
     * entry is checked before one byte is written. Validation failures delete the private staging
     * directory, so the caller either receives the complete set or no {@code incoming} directory.
     * Leftovers inside the job directory are ignored.
     *
     * @param cache    root of the SurviveX cache that contains the backup archives
     * @param server   dedicated server name that the backup must belong to
     * @param backupId backup identifier, either a UUID or one of {@code period:N}, {@code startup:N}
     *                 and {@code version:N}
     * @param points   chunk coordinates to extract
     * @param job      existing restore job directory that receives the {@code incoming} directory
     * @throws IOException              if an argument is invalid, the archive is missing, unsafe or
     *                                  corrupt, a requested chunk is missing, or staging fails
     * @throws NullPointerException     if an argument is {@code null}
     */
    static void stage(Path cache, String server, String backupId, List<ChunkPoint> points, Path job)
            throws IOException {
        Objects.requireNonNull(cache, "Cache directory cannot be null");
        Objects.requireNonNull(server, "Server name cannot be null");
        Objects.requireNonNull(backupId, "Backup identifier cannot be null");
        Objects.requireNonNull(points, "Chunk points cannot be null");
        Objects.requireNonNull(job, "Job directory cannot be null");

        requireServerName(server);
        if (!validId(backupId)) {
            throw new IOException("Invalid backup identifier: " + backupId);
        }

        Path root = cache.toAbsolutePath().normalize();
        Path jobDirectory = job.toAbsolutePath().normalize();
        requireJobDirectory(jobDirectory);
        Path incoming = jobDirectory.resolve("incoming");
        if (Files.exists(incoming, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Restore job already has an incoming directory: " + jobDirectory);
        }

        Path archive = archivePath(root, backupId);
        requirePlainPath(archive);
        requireRegularFile(archive, "Backup archive");
        if (isUuid(backupId)) {
            requireServerNameFile(archive.getParent(), server);
        }

        Map<String, ChunkPoint> expected = expectedChunks(server, points);
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            Map<String, ZipEntry> selected = selectChunks(zip, expected.keySet(), archive);
            Path staging = Files.createTempDirectory(jobDirectory, ".incoming-");
            boolean committed = false;
            try {
                writeChunks(zip, selected, expected, staging);
                moveIntoPlace(staging, incoming);
                committed = true;
            } finally {
                if (!committed) {
                    deleteDirectory(staging);
                }
            }
        }
        LOGGER.info("Staged {} chunk(s) from backup '{}' into '{}'", expected.size(), backupId, incoming);
    }

    /**
     * Checks whether an identifier addresses a supported backup archive.
     * <p>
     * A valid identifier is either a canonical UUID or one of {@code period:N}, {@code startup:N}
     * and {@code version:N}, where {@code N} is a non-negative integer.
     *
     * @param id identifier to check, possibly {@code null}
     * @return {@code true} when the identifier addresses a supported backup
     */
    static boolean validId(String id) {
        if (id == null || id.isEmpty()) {
            return false;
        }
        if (isUuid(id)) {
            return true;
        }
        int separator = id.indexOf(':');
        if (separator <= 0 || separator != id.lastIndexOf(':') || separator == id.length() - 1) {
            return false;
        }
        if (!BACKUP_TYPES.contains(id.substring(0, separator))) {
            return false;
        }
        String number = id.substring(separator + 1);
        if (number.length() > 10) {
            return false;
        }
        for (int index = 0; index < number.length(); index++) {
            char character = number.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        try {
            return Integer.parseInt(number) >= 0;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    /**
     * Resolves the archive of a validated backup identifier below the cache root.
     *
     * @param root     normalized cache root
     * @param backupId validated backup identifier
     * @return absolute archive path
     */
    private static Path archivePath(Path root, String backupId) {
        Path backups = root.resolve("backups");
        if (isUuid(backupId)) {
            return backups.resolve("survivex").resolve(UUID.fromString(backupId).toString())
                    .resolve(WORLD_ARCHIVE);
        }
        int separator = backupId.indexOf(':');
        String type = backupId.substring(0, separator);
        int number = Integer.parseInt(backupId.substring(separator + 1));
        return backups.resolve(type).resolve("backup_" + number + ".zip");
    }

    /**
     * Checks whether an identifier has the canonical UUID text form.
     *
     * @param id identifier to check
     * @return {@code true} when the value is a canonical UUID
     */
    private static boolean isUuid(String id) {
        return UUID_ID.matcher(id).matches();
    }

    /**
     * Validates that a server name is one safe directory component and cannot alter the expected
     * archive entry path.
     *
     * @param server dedicated server name
     * @throws IOException if the name is empty, padded or contains a path separator
     */
    private static void requireServerName(String server) throws IOException {
        if (server.isEmpty() || !server.strip().equals(server) || server.endsWith(".")) {
            throw new IOException("Invalid server name: '" + server + "'");
        }
        if (server.equals(".") || server.equals("..")
                || server.indexOf('/') >= 0 || server.indexOf('\\') >= 0
                || server.indexOf(':') >= 0) {
            throw new IOException("Invalid server name: '" + server + "'");
        }
        for (int index = 0; index < server.length(); index++) {
            char character = server.charAt(index);
            if (character < 0x20 || character == 0x7f) {
                throw new IOException("Invalid server name: '" + server + "'");
            }
        }
    }

    /**
     * Verifies that the restore job directory exists and is a plain directory.
     *
     * @param job normalized job directory
     * @throws IOException if the directory is missing or is not a plain directory
     */
    private static void requireJobDirectory(Path job) throws IOException {
        requirePlainPath(job);
        if (!Files.isDirectory(job, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Restore job directory is missing: " + job);
        }
    }

    /**
     * Verifies that a path is a plain regular file.
     *
     * @param file archive file
     * @param kind description of the file used in error messages
     * @throws IOException if the file is missing, is not a regular file, or is a link
     */
    private static void requireRegularFile(Path file, String kind) throws IOException {
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(kind + " is missing or is not a regular file: " + file);
        }
    }

    /**
     * Reads the sibling server name of a UUID backup and verifies that it matches the running server.
     *
     * @param directory UUID backup directory
     * @param server    expected server name
     * @throws IOException if the file is missing, too large, or names another server
     */
    private static void requireServerNameFile(Path directory, String server) throws IOException {
        Path file = directory.resolve(SERVER_NAME_FILE);
        requirePlainPath(file);
        requireRegularFile(file, "Backup server name");
        long size = Files.size(file);
        if (size <= 0 || size > MAX_SERVER_NAME_BYTES) {
            throw new IOException("Backup server name has an invalid size (" + size + "): " + file);
        }
        String stored = Files.readString(file, StandardCharsets.UTF_8).strip();
        if (!stored.equals(server)) {
            throw new IOException("Backup belongs to server '" + stored + "', not '" + server + "'");
        }
    }

    /**
     * Builds the exact archive entry name of every requested chunk and rejects duplicate requests.
     *
     * @param server dedicated server name
     * @param points requested chunk coordinates
     * @return requested entry name to chunk point mapping
     * @throws IOException if a point is {@code null} or requested twice
     */
    private static Map<String, ChunkPoint> expectedChunks(String server, List<ChunkPoint> points)
            throws IOException {
        Map<String, ChunkPoint> expected = new HashMap<>();
        Set<ChunkPoint> unique = new HashSet<>();
        for (ChunkPoint point : points) {
            if (point == null) {
                throw new IOException("Chunk point list contains null");
            }
            if (!unique.add(point)) {
                throw new IOException("Chunk requested twice: " + point.x() + "," + point.y());
            }
            String name = SAVES_PREFIX + server + MAP_SEGMENT
                    + point.x() + "/" + point.y() + CHUNK_SUFFIX;
            expected.put(name, point);
        }
        return expected;
    }

    /**
     * Validates every archive entry and collects the requested chunks.
     * <p>
     * All entries are checked for unsafe names and duplicates, even when they are not requested. A
     * missing requested chunk refuses the job before any file is written.
     *
     * @param zip      open backup archive
     * @param expected requested entry names
     * @param archive  archive path used in error messages
     * @return requested entry name to archive entry mapping
     * @throws IOException if an entry is unsafe, duplicates another entry, or a chunk is missing
     */
    private static Map<String, ZipEntry> selectChunks(ZipFile zip, Set<String> expected, Path archive)
            throws IOException {
        Map<String, ZipEntry> selected = new HashMap<>();
        Set<String> files = new HashSet<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = normalizeEntryName(entry, archive);
            boolean directory = entry.isDirectory() || name.endsWith("/");
            if (directory) {
                continue;
            }
            if (!files.add(name)) {
                throw new IOException("Backup '" + archive + "' contains duplicate entry '" + name + "'");
            }
            if (expected.contains(name)) {
                selected.put(name, entry);
            }
        }
        for (String name : expected) {
            if (!selected.containsKey(name)) {
                throw new IOException("Backup '" + archive + "' is missing chunk '" + name + "'");
            }
        }
        return selected;
    }

    /**
     * Normalizes an entry name and rejects traversal, absolute paths and drive names.
     *
     * @param entry   archive entry
     * @param archive archive path used in error messages
     * @return entry name with forward slashes
     * @throws IOException if the name is empty, unsafe or contains a control character
     */
    private static String normalizeEntryName(ZipEntry entry, Path archive) throws IOException {
        String name = entry.getName();
        if (name == null || name.isEmpty() || name.length() > MAX_ENTRY_NAME_LENGTH
                || name.indexOf('\0') >= 0) {
            throw new IOException("Backup '" + archive + "' contains an invalid entry name");
        }
        for (int index = 0; index < name.length(); index++) {
            char character = name.charAt(index);
            if (character < 0x20 || character == 0x7f) {
                throw new IOException("Backup '" + archive + "' contains a control character in an entry name");
            }
        }
        String normalized = name.replace('\\', '/');
        if (normalized.startsWith("/") || DRIVE_NAME.matcher(normalized).lookingAt()) {
            throw new IOException("Backup '" + archive + "' contains an absolute entry '" + name + "'");
        }
        for (String segment : normalized.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new IOException("Backup '" + archive + "' contains a traversal entry '" + name + "'");
            }
        }
        return normalized;
    }

    /**
     * Reads, validates and writes every requested chunk into the staging directory.
     *
     * @param zip      open backup archive
     * @param selected selected archive entries by requested name
     * @param expected requested chunk points by requested name
     * @param staging  private staging directory
     * @throws IOException if a chunk is empty, oversized, corrupt or cannot be written
     */
    private static void writeChunks(ZipFile zip, Map<String, ZipEntry> selected,
            Map<String, ChunkPoint> expected, Path staging) throws IOException {
        for (Map.Entry<String, ChunkPoint> item : expected.entrySet()) {
            ChunkPoint point = item.getValue();
            byte[] bytes = readChunk(zip, selected.get(item.getKey()), item.getKey());
            validateChunk(bytes, point);
            Path target = staging.resolve(Integer.toString(point.x()))
                    .resolve(Integer.toString(point.y()) + CHUNK_SUFFIX);
            Files.createDirectories(target.getParent());
            Files.write(target, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    }

    /**
     * Reads one archive entry with a hard size limit and verifies its archive-level CRC.
     *
     * @param zip   open backup archive
     * @param entry selected archive entry
     * @param name  normalized entry name used in error messages
     * @return uncompressed chunk bytes
     * @throws IOException if the entry is empty, oversized or fails its archive CRC
     */
    private static byte[] readChunk(ZipFile zip, ZipEntry entry, String name) throws IOException {
        long declared = entry.getSize();
        if (declared == 0) {
            throw new IOException("Backup chunk '" + name + "' is empty");
        }
        if (declared > MAX_CHUNK_BYTES) {
            throw new IOException("Backup chunk '" + name + "' is oversized");
        }
        int initialCapacity = declared > 0 ? (int) declared : COPY_BUFFER_BYTES;
        ByteArrayOutputStream output = new ByteArrayOutputStream(initialCapacity);
        try (InputStream input = zip.getInputStream(entry)) {
            byte[] buffer = new byte[COPY_BUFFER_BYTES];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (output.size() + read > MAX_CHUNK_BYTES) {
                    throw new IOException("Backup chunk '" + name + "' is oversized");
                }
                output.write(buffer, 0, read);
            }
        }
        byte[] bytes = output.toByteArray();
        if (bytes.length == 0) {
            throw new IOException("Backup chunk '" + name + "' is empty");
        }
        if (declared >= 0 && bytes.length != declared) {
            throw new IOException("Backup chunk '" + name + "' has an inconsistent archive size");
        }
        long storedCrc = entry.getCrc();
        if (storedCrc >= 0) {
            CRC32 crc = new CRC32();
            crc.update(bytes, 0, bytes.length);
            if (crc.getValue() != storedCrc) {
                throw new IOException("Backup chunk '" + name + "' has a corrupt archive CRC");
            }
        }
        return bytes;
    }

    /**
     * Validates the Build 42 chunk header, declared length and internal CRC.
     * <p>
     * The layout mirrors {@code IsoChunk.Save} and the checks mirror {@code IsoChunk.Load}: a
     * 17-byte header stores the debug flag, world version, total length and a CRC32 of everything
     * after the header. The game loader accepts world versions up to 251.
     *
     * @param bytes chunk bytes
     * @param point chunk coordinates used in error messages
     * @throws IOException if the chunk is empty, has an invalid header or fails length or CRC checks
     */
    private static void validateChunk(byte[] bytes, ChunkPoint point) throws IOException {
        String label = point.x() + "," + point.y();
        if (bytes.length <= HEADER_SIZE) {
            throw new IOException("Chunk " + label + " is empty");
        }
        ByteBuffer header = ByteBuffer.wrap(bytes);
        int debug = bytes[0] & 0xFF;
        if (debug > 1) {
            throw new IOException("Chunk " + label + " has an invalid debug flag");
        }
        int version = header.getInt(1);
        if (version < 1 || version > WORLD_VERSION) {
            throw new IOException("Chunk " + label + " has unsupported world version " + version);
        }
        int length = header.getInt(LENGTH_OFFSET);
        if (length != bytes.length) {
            throw new IOException("Chunk " + label + " declares length " + length
                    + " but has " + bytes.length);
        }
        long storedCrc = header.getLong(CRC_OFFSET);
        CRC32 crc = new CRC32();
        crc.update(bytes, HEADER_SIZE, bytes.length - HEADER_SIZE);
        if (storedCrc != crc.getValue()) {
            throw new IOException("Chunk " + label + " has a corrupt internal CRC");
        }
    }

    /**
     * Atomically moves the completed staging directory to the incoming directory.
     *
     * @param staging completed staging directory
     * @param incoming final incoming directory
     * @throws IOException if the move fails
     */
    private static void moveIntoPlace(Path staging, Path incoming) throws IOException {
        try {
            Files.move(staging, incoming, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(staging, incoming);
        }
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
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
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
     * Deletes a staging directory after a failed attempt.
     *
     * @param directory staging directory to remove
     */
    private static void deleteDirectory(Path directory) {
        try (Stream<Path> walk = Files.walk(directory)) {
            walk.sorted(Comparator.reverseOrder()).forEach(ChunkSource::deleteQuietly);
        } catch (IOException | UncheckedIOException failure) {
            LOGGER.debug("Could not clean staging directory '{}'", directory, failure);
        }
    }

    /**
     * Deletes one staging path without masking the original extraction failure.
     *
     * @param path path to remove
     */
    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            LOGGER.debug("Could not delete staging path '{}'", path, failure);
        }
    }
}
