package io.github.brov3r.survivex.world;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.ZomboidFileSystem;
import zombie.network.GameServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Moves a dedicated save folder to a backup when a scheduled world wipe becomes due.
 * <p>
 * A wipe is requested by writing a small handoff file under {@code Saves/SurviveX}. The file belongs
 * to one server and contains only the operation identifier, the due instant and the state, never a
 * player or installation path. The world itself is never deleted: the whole {@code Saves/Multiplayer}
 * save folder is moved to a separate {@code Saves/SurviveX/backups} folder on the next server launch.
 * <p>
 * The operation is one-shot and crash-safe. A due operation is either moved exactly once or marked
 * completed after verifying the backup that already exists. A completed operation stays in place
 * until the caller acknowledges it after its own database reset, so later launches cannot move a
 * freshly created world again. Missing or ambiguous states, symlinks, junctions and path escapes are
 * refused instead of modifying the file system.
 */
public final class WipeArchive {

    private static final Logger LOGGER = LoggerFactory.getLogger(WipeArchive.class);
    private static final Object LOCK = new Object();
    private static final String MARKER_DIRECTORY = "SurviveX";
    private static final String BACKUP_DIRECTORY = "backups";
    private static final String STATE_SCHEDULED = "scheduled";
    private static final String STATE_COMPLETED = "completed";
    private static final long MAX_MARKER_BYTES = 4096L;
    private static final Set<String> WINDOWS_RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    private final Path saves;
    private final String server;
    private final Path multiplayer;
    private final Path world;
    private final Path markerDirectory;
    private final Path marker;
    private final Path backups;

    /**
     * Creates an archive for one server inside the given save root.
     *
     * @param saves  save root that contains the {@code Multiplayer} and {@code SurviveX} folders
     * @param server dedicated server name, which is also the direct world folder name
     * @throws NullPointerException     if the save root is {@code null}
     * @throws IllegalArgumentException if the server name is not a safe single directory name
     */
    WipeArchive(Path saves, String server) {
        this.saves = Objects.requireNonNull(saves, "Saves directory cannot be null")
                .toAbsolutePath().normalize();
        this.server = requireSafeServerName(server);
        this.multiplayer = this.saves.resolve("Multiplayer").normalize();
        this.world = this.multiplayer.resolve(this.server).normalize();
        if (!this.world.getParent().equals(this.multiplayer) || !this.world.startsWith(this.saves)) {
            throw new IllegalArgumentException("Server name escapes the Multiplayer save directory: " + server);
        }
        this.markerDirectory = this.saves.resolve(MARKER_DIRECTORY).normalize();
        this.backups = this.markerDirectory.resolve(BACKUP_DIRECTORY).normalize();
        this.marker = this.markerDirectory
                .resolve("wipe-" + markerId(this.server) + ".properties")
                .normalize();
    }

    /**
     * Applies a due world wipe during dedicated server startup.
     * <p>
     * The save directory and server name are read from the running game. The method is called before
     * the world version check, after the cache directory and the server name have been parsed, so a
     * due move happens before any world file is loaded. A failure is thrown out of the startup path
     * instead of allowing the server to continue with a half-applied wipe.
     *
     * @throws UncheckedIOException    if the handoff file or the world move cannot be processed
     * @throws IllegalStateException   if the handoff or the world state is too ambiguous to continue
     * @throws IllegalArgumentException if the parsed server name is not a safe directory name
     */
    public static void beforeLoad() {
        Path saveRoot = Path.of(ZomboidFileSystem.instance.getSaveDir());
        try {
            new WipeArchive(saveRoot, GameServer.serverName).applyDue();
        } catch (IOException failure) {
            LOGGER.error("Could not apply the scheduled SurviveX world wipe", failure);
            throw new UncheckedIOException("Could not apply the scheduled SurviveX world wipe", failure);
        } catch (RuntimeException failure) {
            LOGGER.error("Refusing to start because the SurviveX wipe state is unsafe", failure);
            throw failure;
        }
    }

    /**
     * Stores a one-shot wipe request for this server.
     * <p>
     * An existing handoff, including a completed one that has not been acknowledged, is never
     * overwritten. The caller is expected to pass a fresh operation identifier and the instant at
     * which the wipe may run.
     *
     * @param id  unique operation identifier
     * @param due instant at which the wipe may run
     * @throws IOException          if the handoff file cannot be written or one already exists
     * @throws NullPointerException if an argument is {@code null}
     */
    void schedule(UUID id, Instant due) throws IOException {
        Objects.requireNonNull(id, "Wipe operation id cannot be null");
        Objects.requireNonNull(due, "Wipe due instant cannot be null");
        synchronized (LOCK) {
            requireSavesDirectory();
            if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(marker)) {
                throw new IOException("A SurviveX wipe handoff already exists for server '" + server + "'");
            }
            writeMarker(new Marker(id, due, false), false);
        }
    }

    /**
     * Cancels a scheduled wipe without touching any world or backup folder.
     *
     * @return {@code true} if a scheduled handoff was removed, {@code false} if there was nothing to cancel
     * @throws IOException if the handoff file is malformed or cannot be removed
     */
    boolean cancel() throws IOException {
        synchronized (LOCK) {
            Optional<Marker> current = readMarker();
            if (current.isEmpty() || current.get().completed()) {
                return false;
            }
            Files.deleteIfExists(marker);
            return true;
        }
    }

    /**
     * Reports the currently scheduled wipe, if any.
     *
     * @return scheduled plan, or empty when no wipe is scheduled
     * @throws IOException if the handoff file is malformed or cannot be read
     */
    Optional<Plan> pending() throws IOException {
        synchronized (LOCK) {
            return readMarker()
                    .filter(current -> !current.completed())
                    .map(current -> new Plan(current.id(), current.due()));
        }
    }

    /**
     * Reports the operation whose world has already been moved to a backup but not acknowledged yet.
     * <p>
     * A completed handoff is returned only while its derived backup still exists as a plain directory.
     * This prevents a stale marker from triggering a database reset after the backup was removed or
     * replaced. Missing, linked or non-directory backups are reported as failures instead of being
     * silently ignored.
     *
     * @return completed operation identifier, or empty when no move is waiting for acknowledgement
     * @throws IOException if the handoff file is malformed, cannot be read or its backup is not a plain directory
     */
    Optional<UUID> completed() throws IOException {
        synchronized (LOCK) {
            Optional<Marker> current = readMarker()
                    .filter(Marker::completed);
            if (current.isEmpty()) {
                return Optional.empty();
            }
            UUID id = current.get().id();
            Path backup = backupPath(id);
            requirePlainPath(backup);
            if (!Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Completed SurviveX wipe has no verified backup directory at " + backup);
            }
            return Optional.of(id);
        }
    }

    /**
     * Acknowledges a completed wipe after the caller has reset its own state.
     * <p>
     * Only the matching completed operation removes the handoff file. A pending operation, a different
     * identifier and an already removed file are left untouched, which keeps the call idempotent.
     *
     * @param id operation identifier that was completed and reset
     * @throws IOException          if the handoff file is malformed or cannot be removed
     * @throws NullPointerException if the identifier is {@code null}
     */
    void acknowledge(UUID id) throws IOException {
        Objects.requireNonNull(id, "Wipe operation id cannot be null");
        synchronized (LOCK) {
            Optional<Marker> current = readMarker();
            if (current.isEmpty()) {
                return;
            }
            Marker markerData = current.get();
            if (!markerData.completed()) {
                LOGGER.warn("Ignoring acknowledgement for pending SurviveX wipe '{}'", id);
                return;
            }
            if (!markerData.id().equals(id)) {
                LOGGER.warn("Ignoring acknowledgement for a different SurviveX wipe '{}'; completed operation is '{}'",
                        id, markerData.id());
                return;
            }
            Files.deleteIfExists(marker);
        }
    }

    /**
     * Applies the stored handoff when it is due.
     * <p>
     * The method does nothing when no handoff exists, when it is not due or when it is already
     * completed. A due move verifies that the world and its ancestors are plain directories, moves
     * the world into the derived backup folder without overwriting anything, verifies the result and
     * then records the completed state atomically.
     *
     * @throws IOException          if the handoff is malformed or the move cannot be verified
     * @throws IllegalStateException if the world and backup state is ambiguous
     */
    void applyDue() throws IOException {
        synchronized (LOCK) {
            if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            Marker current = readMarker()
                    .orElseThrow(() -> new IOException("SurviveX wipe handoff disappeared during processing"));
            if (current.completed() || Instant.now().isBefore(current.due())) {
                return;
            }

            requireSavesDirectory();
            Path backup = backupPath(current.id());
            boolean worldExists = Files.exists(world, LinkOption.NOFOLLOW_LINKS);
            boolean backupExists = Files.exists(backup, LinkOption.NOFOLLOW_LINKS);
            if (worldExists) {
                moveWorld(current, backup, backupExists);
            } else {
                recordExistingBackup(current, backup, backupExists);
            }
        }
    }

    /**
     * Moves the world folder to the derived backup folder and records the completed state.
     *
     * @param current      scheduled handoff being applied
     * @param backup       derived backup folder
     * @param backupExists whether the backup folder already exists
     * @throws IOException if the move or its verification fails
     */
    private void moveWorld(Marker current, Path backup, boolean backupExists) throws IOException {
        requirePlainPath(world);
        if (Files.isSymbolicLink(world) || !Files.isDirectory(world, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Refusing to move a world that is not a plain directory: " + world);
        }
        if (backupExists) {
            throw new IllegalStateException("Refusing to overwrite an existing wipe backup at " + backup);
        }
        Files.createDirectories(backups);
        requirePlainPath(backups);
        Files.move(world, backup);
        if (Files.exists(world, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Wipe backup verification failed after moving '" + world + "' to '" + backup + "'");
        }
        requirePlainPath(backup);
        writeMarker(new Marker(current.id(), current.due(), true), true);
        LOGGER.info("Moved world '{}' to wipe backup '{}'", world, backup);
    }

    /**
     * Records the completed state when the world is already gone and a verified backup exists.
     *
     * @param current      scheduled handoff being applied
     * @param backup       derived backup folder
     * @param backupExists whether the backup folder already exists
     * @throws IOException if no verified backup exists or it is not a plain directory
     */
    private void recordExistingBackup(Marker current, Path backup, boolean backupExists) throws IOException {
        if (!backupExists) {
            throw new IllegalStateException("Scheduled wipe has neither a world nor a backup: " + world);
        }
        requirePlainPath(backup);
        if (!Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Existing wipe backup is not a plain directory: " + backup);
        }
        writeMarker(new Marker(current.id(), current.due(), true), true);
        LOGGER.warn("Scheduled wipe was already moved to '{}'; recording completion without another move", backup);
    }

    /**
     * Builds the backup folder of one operation and verifies that it stays a direct child of the backup root.
     *
     * @param id operation identifier
     * @return normalized backup folder
     */
    private Path backupPath(UUID id) {
        Path backup = backups.resolve(server + "-backup-" + id).normalize();
        if (!backup.getParent().equals(backups) || !backup.startsWith(backups)) {
            throw new IllegalStateException("Derived wipe backup escapes the backup directory: " + backup);
        }
        return backup;
    }

    /**
     * Reads and validates the handoff file of this server.
     *
     * @return parsed handoff, or empty when no handoff exists
     * @throws IOException if the handoff is not a small regular file or cannot be parsed
     */
    private Optional<Marker> readMarker() throws IOException {
        if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        requirePlainPath(marker);
        if (Files.isSymbolicLink(marker) || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("SurviveX wipe handoff is not a regular file: " + marker);
        }
        long size = Files.size(marker);
        if (size <= 0 || size > MAX_MARKER_BYTES) {
            throw new IOException("SurviveX wipe handoff has an invalid size (" + size + "): " + marker);
        }
        Map<String, String> values = new HashMap<>();
        List<String> lines = Files.readAllLines(marker, StandardCharsets.UTF_8);
        for (String rawLine : lines) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int separator = line.indexOf('=');
            if (separator <= 0) {
                throw malformedMarker("missing key/value separator");
            }
            String key = line.substring(0, separator).strip();
            String value = line.substring(separator + 1).strip();
            if (key.isEmpty() || value.isEmpty() || values.putIfAbsent(key, value) != null) {
                throw malformedMarker("invalid or duplicate key");
            }
        }
        UUID id = parseUuid(values.get("operation"));
        Instant due = parseInstant(values.get("due"));
        boolean completed = parseState(values.get("state"));
        return Optional.of(new Marker(id, due, completed));
    }

    /**
     * Atomically writes the handoff file, optionally replacing the previous state.
     *
     * @param markerData handoff state to persist
     * @param replace    whether an existing handoff may be replaced
     * @throws IOException if the directory or file cannot be written
     */
    private void writeMarker(Marker markerData, boolean replace) throws IOException {
        requirePlainPath(markerDirectory);
        Files.createDirectories(markerDirectory);
        requirePlainPath(markerDirectory);
        Path temporary = Files.createTempFile(markerDirectory, ".wipe-", ".tmp");
        try {
            String text = "operation=" + markerData.id() + "\n"
                    + "due=" + markerData.due() + "\n"
                    + "state=" + (markerData.completed() ? STATE_COMPLETED : STATE_SCHEDULED) + "\n";
            Files.writeString(temporary, text, StandardCharsets.UTF_8,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            moveMarkerIntoPlace(temporary, replace);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Moves the temporary handoff file into its final name.
     *
     * @param temporary temporary file created in the marker directory
     * @param replace   whether an existing handoff may be replaced
     * @throws IOException if the move fails
     */
    private void moveMarkerIntoPlace(Path temporary, boolean replace) throws IOException {
        try {
            if (replace) {
                Files.move(temporary, marker,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(temporary, marker, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (AtomicMoveNotSupportedException failure) {
            if (replace) {
                Files.move(temporary, marker, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(temporary, marker);
            }
        }
    }

    /**
     * Verifies that the save root exists and is a plain directory.
     *
     * @throws IOException if the save root is missing or is not a plain directory
     */
    private void requireSavesDirectory() throws IOException {
        requirePlainPath(saves);
        if (!Files.isDirectory(saves, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Save directory does not exist: " + saves);
        }
    }

    /**
     * Verifies that no existing component of the path is a symbolic link, junction or other reparse point.
     * <p>
     * Existing components are resolved to their real path. A different real path means that the
     * component points somewhere else, so the operation is refused instead of following it.
     *
     * @param path path whose existing ancestors must be plain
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
     * Validates that a server name is one direct, safe folder name.
     *
     * @param server raw dedicated server name
     * @return the same server name after validation
     * @throws IllegalArgumentException if the name is empty, reserved or could escape the save folder
     */
    private static String requireSafeServerName(String server) {
        if (server == null || server.isEmpty()) {
            throw new IllegalArgumentException("Server name cannot be empty");
        }
        if (!server.strip().equals(server) || server.endsWith(".")) {
            throw new IllegalArgumentException(
                    "Server name must not have leading or trailing whitespace or a trailing dot");
        }
        if (server.equals(".") || server.equals("..")) {
            throw new IllegalArgumentException("Server name cannot be a relative directory marker");
        }
        if (server.indexOf('/') >= 0 || server.indexOf('\\') >= 0 || server.indexOf(':') >= 0) {
            throw new IllegalArgumentException("Server name cannot contain a path separator or a drive specifier");
        }
        for (int index = 0; index < server.length(); index++) {
            char character = server.charAt(index);
            if (character < 0x20 || character == 0x7f) {
                throw new IllegalArgumentException("Server name cannot contain control characters");
            }
        }
        try {
            Path path = Path.of(server);
            if (path.getNameCount() != 1 || !path.getFileName().toString().equals(server)) {
                throw new IllegalArgumentException("Server name must be a single directory name");
            }
        } catch (InvalidPathException failure) {
            throw new IllegalArgumentException("Server name is not a valid directory name", failure);
        }
        String baseName = server;
        int dot = baseName.indexOf('.');
        if (dot >= 0) {
            baseName = baseName.substring(0, dot);
        }
        if (WINDOWS_RESERVED_NAMES.contains(baseName.toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Server name is a reserved Windows device name");
        }
        return server;
    }

    /**
     * Parses the operation identifier from the handoff file.
     *
     * @param value raw value, possibly {@code null}
     * @return parsed identifier
     * @throws IOException if the value is missing or not a UUID
     */
    private UUID parseUuid(String value) throws IOException {
        if (value == null) {
            throw malformedMarker("missing operation identifier");
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException failure) {
            throw malformedMarker("invalid operation identifier");
        }
    }

    /**
     * Parses the due instant from the handoff file.
     *
     * @param value raw value, possibly {@code null}
     * @return parsed instant
     * @throws IOException if the value is missing or not an ISO instant
     */
    private Instant parseInstant(String value) throws IOException {
        if (value == null) {
            throw malformedMarker("missing due instant");
        }
        try {
            return Instant.parse(value);
        } catch (RuntimeException failure) {
            throw malformedMarker("invalid due instant");
        }
    }

    /**
     * Parses the state from the handoff file.
     *
     * @param value raw value, possibly {@code null}
     * @return {@code true} for a completed move, {@code false} for a scheduled one
     * @throws IOException if the value is missing or not a known state
     */
    private boolean parseState(String value) throws IOException {
        if (STATE_COMPLETED.equals(value)) {
            return true;
        }
        if (STATE_SCHEDULED.equals(value)) {
            return false;
        }
        throw malformedMarker("unknown state");
    }

    /**
     * Builds the error used for any unreadable handoff content.
     *
     * @param reason short description of the parsing problem
     * @return exception describing the malformed handoff
     */
    private IOException malformedMarker(String reason) {
        return new IOException("Malformed SurviveX wipe handoff (" + reason + "): " + marker);
    }

    /**
     * Derives a stable, file-system-safe identifier for the handoff of one server.
     *
     * @param server dedicated server name
     * @return stable UUID text used in the handoff file name
     */
    private static String markerId(String server) {
        return UUID.nameUUIDFromBytes(("survivex-wipe:" + server).getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * A scheduled world wipe read from the handoff file.
     *
     * @param id  unique operation identifier
     * @param due instant at which the wipe may run
     */
    public record Plan(UUID id, Instant due) {
    }

    /**
     * Internal handoff state, including whether the world has already been moved.
     *
     * @param id        unique operation identifier
     * @param due       instant at which the wipe may run
     * @param completed whether the world has already been moved to the backup
     */
    private record Marker(UUID id, Instant due, boolean completed) {
    }
}
