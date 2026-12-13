package com.avrix.api.database;

import com.avrix.plugins.PluginData;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Internal lifecycle bridge for the game, players and persistent storage databases used by mixins,
 * permission helpers and the persistent scheduler.
 *
 * <p>The runtime only remembers database paths: a handle is opened lazily and synchronously on the
 * first access to a slot, so readiness hooks never perform IO. Slots are independent and can be
 * closed separately; before registration and after a close, access fails with
 * {@link DatabaseError#UNAVAILABLE}. A handle replaced by a new registration is closed without
 * blocking the hook, and reopening a file that is still draining fails fast instead of starting a
 * second writer.</p>
 */
public final class DatabaseRuntime {

    private static final Slot GAME = new Slot("Game");
    private static final Slot PLAYERS = new Slot("Players");
    private static final Object LIFECYCLE_LOCK = new Object();
    private static final String STORAGE_DATABASE = "avrix-storage";

    private static boolean stopping;

    /**
     * Prevents instantiation of the static runtime facade.
     *
     * @throws UnsupportedOperationException always
     */
    private DatabaseRuntime() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Opens the shared persistent storage database for a plugin with an owner close flag.
     * This is an internal bridge for the persistent scheduler and saved regions: the flag is checked
     * under the database registry lock before a registered or pending handle is reused, so an owner
     * that is closing cannot adopt a handle for new work.
     *
     * @param owner      plugin that owns the database and its data directory
     * @param closedFlag flag set by the owner when it stops accepting new work
     * @return the shared handle for the plugin storage database
     * @throws NullPointerException  if {@code owner} or {@code closedFlag} is null
     * @throws IllegalStateException if the file is open for another plugin or with other options
     * @throws DatabaseException     with {@link DatabaseError#CLOSED} when the owner is closing, or
     *                               with {@link DatabaseError#UNAVAILABLE} when the data directory
     *                               is unavailable
     */
    public static SqliteDatabase openStorage(PluginData owner, AtomicBoolean closedFlag) {
        Objects.requireNonNull(closedFlag, "closedFlag");
        return Databases.open(owner, STORAGE_DATABASE, DatabaseOptions.defaults(), closedFlag);
    }

    /**
     * Opens an existing SQLite file read-write without creating it or changing its settings.
     * The connection uses read-write open mode, applies only the given busy timeout and touches no
     * journal mode or other PRAGMAs.
     *
     * @param file              existing regular file to open
     * @param busyTimeoutMillis non-negative time a statement waits for a locked database
     * @return an open JDBC connection owned by the caller
     * @throws NullPointerException     if {@code file} is null
     * @throws IllegalArgumentException if {@code busyTimeoutMillis} is negative
     * @throws SQLException             if the path is not a regular file or the driver cannot open it
     */
    public static Connection openExisting(Path file, int busyTimeoutMillis) throws SQLException {
        Objects.requireNonNull(file, "file");
        if (busyTimeoutMillis < 0) {
            throw new IllegalArgumentException("busyTimeoutMillis must not be negative but was "
                    + busyTimeoutMillis);
        }
        if (!Files.isRegularFile(file)) {
            throw new SQLException("SQLite database " + file + " is not a regular file");
        }
        Properties properties = new Properties();
        properties.setProperty("open_mode", "2");
        properties.setProperty("busy_timeout", Integer.toString(busyTimeoutMillis));
        String url = "jdbc:sqlite:" + file.toAbsolutePath().toUri() + "?mode=rw";
        return DriverManager.getConnection(url, properties);
    }

    /**
     * Executes an update on a borrowed connection with positional parameters.
     * The caller owns the connection and is responsible for its lock, transaction and lifetime: this
     * method never closes, commits, rolls back or changes it. A null parameter array means no
     * parameters.
     *
     * @param connection borrowed connection that stays owned by the caller
     * @param sql        statement to execute
     * @param parameters values bound to the statement placeholders, in order
     * @return the number of rows changed by the statement
     * @throws NullPointerException if {@code connection} or {@code sql} is null
     * @throws SQLException         if the statement fails
     */
    public static int executeUpdate(Connection connection, String sql, Object... parameters) throws SQLException {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(sql, "sql");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            SqliteDatabase.bind(statement, parameters);
            return statement.executeUpdate();
        }
    }

    /**
     * Registers the game database path for the current server world.
     * The hook only records the path and the world supplier; the database is opened lazily on the
     * first {@link #game()} access. A previously opened handle is closed without blocking. This is
     * the only call that resets the stopping state for a new world.
     *
     * @param file  existing game database file
     * @param world supplier of the current world name used by the game database facade
     * @throws NullPointerException if {@code file} or {@code world} is null
     */
    public static void serverReady(Path file, Supplier<String> world) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(world, "world");
        synchronized (LIFECYCLE_LOCK) {
            stopping = false;
            GAME.arm(file, world);
        }
    }

    /**
     * Registers the players database path for the current server.
     * The hook only records the path; the database is opened lazily on the first {@link #players()}
     * access. A previously opened handle is closed without blocking. A registration that arrives
     * while the server is stopping is ignored, so a final save cannot lazily reopen the file.
     *
     * @param file existing players database file
     * @throws NullPointerException if {@code file} is null
     */
    public static void playersReady(Path file) {
        Objects.requireNonNull(file, "file");
        synchronized (LIFECYCLE_LOCK) {
            if (stopping) {
                return;
            }
            PLAYERS.arm(file, null);
        }
    }

    /**
     * Marks the running server session as stopping and starts closing both slots.
     * The mixin calls this before the final save: under the shared lifecycle lock the runtime stops
     * accepting a players registration, detaches both slots and requests their release, then waits
     * outside the lock for a bounded time. When that budget expires, already accepted tasks may keep
     * running until the worker finishes and the connection is released afterwards. The stopping
     * state is reset only by {@link #serverReady}.
     */
    public static void beginServerStop() {
        List<SqliteDatabase> databases;
        synchronized (LIFECYCLE_LOCK) {
            stopping = true;
            databases = detachBoth();
        }
        Databases.closeDatabases(databases);
    }

    /**
     * Requests the close of the game database and waits a bounded time for its release.
     * After this call the game slot rejects access until it is registered again; the players slot is
     * not affected.
     */
    public static void closeServer() {
        Databases.closeDatabases(GAME.detach());
    }

    /**
     * Requests the close of the players database and waits a bounded time for its release.
     * After this call the players slot rejects access until it is registered again; the game slot is
     * not affected.
     */
    public static void closePlayers() {
        Databases.closeDatabases(PLAYERS.detach());
    }

    /**
     * Requests the close of both slots before waiting a bounded time for their release.
     * This is ordinary cleanup that leaves the stopping state untouched; the call is idempotent and
     * accepted tasks may keep running when the wait budget expires.
     */
    public static void shutdown() {
        Databases.closeDatabases(detachBoth());
    }

    private static List<SqliteDatabase> detachBoth() {
        List<SqliteDatabase> databases = new ArrayList<>(2);
        databases.addAll(GAME.detach());
        databases.addAll(PLAYERS.detach());
        return databases;
    }

    /**
     * Returns the game database facade, opening the registered file on first access.
     *
     * @return the game database facade for the current server world
     * @throws DatabaseException with {@link DatabaseError#UNAVAILABLE} if the slot is not ready, is
     *                           closed or the file cannot be opened
     */
    static GameDatabase game() {
        return GAME.access();
    }

    /**
     * Returns the players database facade, opening the registered file on first access.
     *
     * @return the players database facade
     * @throws DatabaseException with {@link DatabaseError#UNAVAILABLE} if the slot is not ready, is
     *                           closed or the file cannot be opened
     */
    static GameDatabase players() {
        return PLAYERS.access();
    }

    /**
     * One lazily opened database slot with its own registration and draining state.
     */
    private static final class Slot {

        private final String label;
        private final Map<Path, SqliteDatabase> draining = new HashMap<>();
        private Path path;
        private Supplier<String> world;
        private GameDatabase facade;
        private SqliteDatabase handle;

        private Slot(String label) {
            this.label = label;
        }

        private synchronized void arm(Path file, Supplier<String> newWorld) {
            retire();
            path = file.toAbsolutePath().normalize();
            world = newWorld;
        }

        private synchronized GameDatabase access() {
            if (path == null) {
                throw unavailable();
            }
            if (facade != null && handle.isOpen()) {
                return facade;
            }
            retire();
            SqliteDatabase blocker = draining.get(path);
            if (blocker != null) {
                if (!blocker.isReleased()) {
                    throw new DatabaseException(DatabaseError.UNAVAILABLE,
                            label + " database " + path + " is still closing");
                }
                draining.remove(path);
            }
            SqliteDatabase opened = SqliteDatabase.openExisting(path);
            handle = opened;
            facade = new GameDatabase(opened, world);
            return facade;
        }

        private synchronized List<SqliteDatabase> detach() {
            retire();
            path = null;
            world = null;
            return new ArrayList<>(draining.values());
        }

        private void retire() {
            SqliteDatabase retired = handle;
            if (retired == null) {
                return;
            }
            facade = null;
            handle = null;
            Path retiredPath = path;
            if (retiredPath != null) {
                draining.put(retiredPath, retired);
            }
            retired.closeAsync();
            retired.whenReleased(() -> forget(retiredPath, retired));
        }

        private synchronized void forget(Path file, SqliteDatabase database) {
            if (file != null && draining.get(file) == database) {
                draining.remove(file);
            }
        }

        private DatabaseException unavailable() {
            return new DatabaseException(DatabaseError.UNAVAILABLE,
                    label + " database is not available before readiness or after close");
        }
    }
}
