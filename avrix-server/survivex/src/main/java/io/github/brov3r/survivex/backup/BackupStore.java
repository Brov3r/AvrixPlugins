package io.github.brov3r.survivex.backup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Filesystem boundary that verifies and publishes finished backup directories.
 * <p>
 * Only relative names derived from the requested UUID and the fixed server name are used. A staging
 * directory is verified first and then renamed into place atomically, so a published UUID directory
 * always contains {@code world.zip}, {@code survivex.db} and the {@code server.name} marker used by
 * chunk restores. Incomplete, foreign or unsafe directories are ignored and are never listed as
 * usable backups.
 */
final class BackupStore {

    static final String DATABASE_ARCHIVE = "survivex.db";

    private static final Logger LOGGER = LoggerFactory.getLogger(BackupStore.class);
    private static final String WORLD_ARCHIVE = "world.zip";
    private static final String SERVER_NAME_FILE = "server.name";
    private static final String VANILLA_ARCHIVE = "backup_1.zip.tmp";
    private static final String SAVE_PREFIX = "Saves/Multiplayer/";
    private static final String WORLD_FILE = "map_t.bin";
    private static final String PLAYERS_FILE = "players.db";
    private static final int MAX_SERVER_NAME_BYTES = 1024;
    private static final int MAX_LISTED_BACKUPS = 20;
    private static final Pattern DRIVE_PREFIX = Pattern.compile("^[A-Za-z]:/.*");

    private final Path root;
    private final String serverName;
    private final String savePrefix;

    /**
     * Creates a store rooted at the SurviveX backup directory for one server.
     *
     * @param root       directory that holds published UUID directories
     * @param serverName server name used as the expected save subtree
     * @throws NullPointerException     if an argument is null
     * @throws IllegalArgumentException if the server name cannot be used in an archive entry
     */
    BackupStore(Path root, String serverName) {
        this.root = Objects.requireNonNull(root, "Backup root cannot be null").toAbsolutePath().normalize();
        this.serverName = requireSafeServerName(serverName);
        this.savePrefix = SAVE_PREFIX + this.serverName + "/";
    }

    /**
     * Creates an empty staging directory for one job.
     *
     * @param id job identifier that becomes the published directory name
     * @return created staging directory
     * @throws IOException if the root or the staging directory cannot be created safely
     */
    Path createStaging(UUID id) throws IOException {
        Path safeRoot = ensureRoot();
        Path staging = safeRoot.resolve("." + id + ".tmp").normalize();
        requireInsideRoot(staging, safeRoot);
        if (Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Backup staging directory already exists");
        }
        Files.createDirectory(staging);
        return staging;
    }

    /**
     * Verifies a completed staging directory and publishes it under the UUID name.
     * <p>
     * The vanilla archive is renamed to {@code world.zip} only after its save subtree and optional
     * player database were found. The whole directory is then moved atomically to its final name.
     * Any failure removes the staging directory and leaves no published partial backup.
     *
     * @param id             job identifier that becomes the published directory name
     * @param staging        staging directory created by {@link #createStaging(UUID)}
     * @param worldDirectory live multiplayer save directory used to determine expected entries
     * @throws IOException if verification or the atomic move fails
     */
    void publish(UUID id, Path staging, Path worldDirectory) throws IOException {
        Path safeRoot = ensureRoot();
        Path safeStaging = staging.toAbsolutePath().normalize();
        requireInsideRoot(safeStaging, safeRoot);
        requireDirectory(safeStaging, "Backup staging directory");
        Path target = safeRoot.resolve(id.toString()).normalize();
        requireInsideRoot(target, safeRoot);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Backup directory already exists");
        }

        try {
            verifyWorldDirectory(worldDirectory);
            Path vanillaArchive = safeStaging.resolve(VANILLA_ARCHIVE);
            verifyArchive(vanillaArchive, worldDirectory);
            requireRegularFile(safeStaging.resolve(DATABASE_ARCHIVE), "Database snapshot");
            Files.writeString(safeStaging.resolve(SERVER_NAME_FILE), serverName, StandardCharsets.UTF_8);
            Files.move(vanillaArchive, safeStaging.resolve(WORLD_ARCHIVE), StandardCopyOption.ATOMIC_MOVE);
            Files.move(safeStaging, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException ex) {
            discard(safeStaging);
            throw ex;
        }
    }

    /**
     * Removes one pending staging directory without touching published backups.
     *
     * @param staging staging directory to remove; values outside the root are ignored
     */
    void discard(Path staging) {
        if (staging == null) {
            return;
        }
        Path candidate = staging.toAbsolutePath().normalize();
        if (!candidate.startsWith(root) || candidate.equals(root)) {
            return;
        }
        try {
            deleteRecursively(candidate);
        } catch (IOException ex) {
            LOGGER.warn("Could not remove an incomplete backup directory", ex);
        }
    }

    /**
     * Lists published backups whose UUID directory contains both expected regular files.
     *
     * @return immutable list ordered from newest to oldest, at most twenty entries
     * @throws IOException if the backup root cannot be read
     */
    List<BackupRecord> completed() throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Backup root is not a safe directory");
        }

        List<BackupRecord> records = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(root)) {
            for (Path entry : entries) {
                if (Files.isSymbolicLink(entry) || !Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                UUID id = parseId(entry.getFileName().toString());
                if (id == null) {
                    continue;
                }
                Path worldArchive = entry.resolve(WORLD_ARCHIVE);
                Path databaseArchive = entry.resolve(DATABASE_ARCHIVE);
                if (!isRegularFile(worldArchive) || !isRegularFile(databaseArchive)
                        || !belongsToServer(entry.resolve(SERVER_NAME_FILE))) {
                    continue;
                }
                long modifiedAt = Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toMillis();
                records.add(new BackupRecord(id, entry, modifiedAt));
            }
        }
        records.sort(Comparator.comparingLong(BackupRecord::modifiedAt)
                .reversed()
                .thenComparing(record -> record.id().toString()));
        if (records.size() > MAX_LISTED_BACKUPS) {
            return List.copyOf(records.subList(0, MAX_LISTED_BACKUPS));
        }
        return List.copyOf(records);
    }

    private Path ensureRoot() throws IOException {
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            requireDirectory(root, "Backup root");
            return root;
        }
        Files.createDirectories(root);
        requireDirectory(root, "Backup root");
        return root;
    }

    private static void requireDirectory(Path path, String label) throws IOException {
        if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(label + " is not a safe directory");
        }
    }

    private static void requireRegularFile(Path path, String label) throws IOException {
        if (!isRegularFile(path)) {
            throw new IOException(label + " is missing or is not a regular file");
        }
    }

    private static boolean isRegularFile(Path path) {
        return !Files.isSymbolicLink(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    private static void requireInsideRoot(Path path, Path safeRoot) throws IOException {
        if (!path.startsWith(safeRoot) || path.equals(safeRoot)) {
            throw new IOException("Path escapes the backup root");
        }
    }

    private boolean belongsToServer(Path file) {
        if (!isRegularFile(file)) {
            return false;
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > MAX_SERVER_NAME_BYTES) {
                return false;
            }
            return serverName.equals(Files.readString(file, StandardCharsets.UTF_8).strip());
        } catch (IOException ex) {
            LOGGER.warn("Could not read a backup server marker", ex);
            return false;
        }
    }

    private static String requireSafeServerName(String value) {
        Objects.requireNonNull(value, "Server name cannot be null");
        if (value.isBlank()
                || value.contains("/")
                || value.contains("\\")
                || value.contains("..")
                || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Server name cannot be used in a backup path");
        }
        return value;
    }

    private void verifyWorldDirectory(Path worldDirectory) throws IOException {
        Path directory = Objects.requireNonNull(worldDirectory, "World directory cannot be null")
                .toAbsolutePath()
                .normalize();
        requireDirectory(directory, "World save directory");
        requireRegularFile(directory.resolve(WORLD_FILE), "World save file");
        Path players = directory.resolve(PLAYERS_FILE);
        if (Files.exists(players, LinkOption.NOFOLLOW_LINKS) && !isRegularFile(players)) {
            throw new IOException("Player database is not a safe regular file");
        }
    }

    private void verifyArchive(Path archive, Path worldDirectory) throws IOException {
        requireRegularFile(archive, "Vanilla backup archive");
        boolean hasWorldFile = false;
        boolean hasPlayersFile = false;
        boolean hasSaveEntry = false;

        try (ZipFile zip = new ZipFile(archive.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = normalizeEntry(entry.getName());
                if (name.isEmpty() || name.endsWith("/")) {
                    continue;
                }
                if (name.startsWith(savePrefix)) {
                    hasSaveEntry = true;
                    hasWorldFile |= (savePrefix + WORLD_FILE).equals(name);
                    hasPlayersFile |= (savePrefix + PLAYERS_FILE).equals(name);
                }
            }
        }

        if (!hasSaveEntry) {
            throw new IOException("Vanilla archive contains no world save files");
        }
        if (!hasWorldFile) {
            throw new IOException("Vanilla archive does not contain the world save file");
        }
        Path players = Objects.requireNonNull(worldDirectory, "World directory cannot be null")
                .resolve(PLAYERS_FILE);
        if (Files.isRegularFile(players, LinkOption.NOFOLLOW_LINKS) && !hasPlayersFile) {
            throw new IOException("Vanilla archive does not contain the player database");
        }
    }

    private static String normalizeEntry(String raw) throws IOException {
        String name = raw.replace('\\', '/');
        while (name.startsWith("./")) {
            name = name.substring(2);
        }
        if (name.isEmpty() || name.startsWith("/") || DRIVE_PREFIX.matcher(name).matches()) {
            throw new IOException("Vanilla archive contains an unsafe entry name");
        }
        for (String segment : name.split("/", -1)) {
            if ("..".equals(segment)) {
                throw new IOException("Vanilla archive contains a parent path entry");
            }
        }
        return name;
    }

    private static UUID parseId(String value) {
        try {
            UUID id = UUID.fromString(value.toLowerCase(Locale.ROOT));
            return id.toString().equals(value.toLowerCase(Locale.ROOT)) ? id : null;
        } catch (IllegalArgumentException expected) {
            return null;
        }
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            /**
             * Deletes one file or symbolic link without following the link.
             *
             * @param file  visited file or link
             * @param attrs attributes of the visited entry
             * @return continuation of the directory walk
             * @throws IOException if the entry cannot be deleted
             */
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            /**
             * Deletes a directory after all its entries were visited.
             *
             * @param directory directory that was fully visited
             * @param error     traversal error for this directory, or {@code null}
             * @return continuation of the directory walk
             * @throws IOException if the entry cannot be deleted or the traversal error is non-null
             */
            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                if (error != null) {
                    throw error;
                }
                Files.deleteIfExists(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Published backup directory found on disk.
     *
     * @param id         backup identifier
     * @param directory  directory that holds the verified archives
     * @param modifiedAt directory modification time in milliseconds
     */
    record BackupRecord(UUID id, Path directory, long modifiedAt) {
    }
}
