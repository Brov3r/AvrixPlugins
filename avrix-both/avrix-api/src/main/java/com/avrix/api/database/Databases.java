package com.avrix.api.database;

import com.avrix.api.data.Data;
import com.avrix.api.regions.Regions;
import com.avrix.api.scheduler.SchedulerRuntime;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opens named SQLite databases inside a plugin data directory and owns their lifecycle.
 *
 * <p>Handles are shared per file: opening the same name for the same plugin returns the same
 * instance until the handle is released, while another plugin or other options for the same file
 * are rejected. Concurrent opens of one file share a single JDBC open, and the registry lock is only
 * held for short registry mutations: never during a data directory lookup, a JDBC open, a close wait,
 * an open result wait or while a registered database runs statements. Opening requires Avrix Loader 2.7.0 or newer for
 * {@link PluginData#getDataDirectory()}; an older loader reports {@link DatabaseError#UNAVAILABLE}
 * instead of falling back to the working directory.</p>
 */
public final class Databases {

    private static final Logger LOGGER = LoggerFactory.getLogger(Databases.class);

    private static final Map<Path, Entry> REGISTRY = new HashMap<>();
    private static final Map<Path, Opening> PENDING = new HashMap<>();
    private static final Map<Path, SqliteDatabase> DRAINING = new HashMap<>();
    private static final Set<Resolution> RESOLVING = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Object REGISTRY_LOCK = new Object();
    private static final long RELEASE_BUDGET_MILLIS = 2_000L;
    private static final long RELEASE_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(RELEASE_BUDGET_MILLIS);
    private static final String SUFFIX = ".db";
    private static final Path DATA_FILE = Path.of("avrix-storage.db");

    /**
     * Prevents instantiation of the static registry facade.
     *
     * @throws UnsupportedOperationException always
     */
    private Databases() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Opens or reuses a database file in the plugin data directory with default options.
     * The name is validated before the data directory is touched and receives a {@code .db} suffix
     * when it is missing.
     *
     * @param plugin plugin that owns the database and its data directory
     * @param name   safe file base name, with or without the {@code .db} suffix
     * @return the shared handle for the file
     * @throws NullPointerException     if {@code plugin} or {@code name} is null
     * @throws IllegalArgumentException if the name is blank or is not a safe ASCII base name of
     *                                  letters, digits, underscores and hyphens
     * @throws IllegalStateException    if the file is open for another plugin, with other options or
     *                                  is still closing
     * @throws DatabaseException        with {@link DatabaseError#UNAVAILABLE} if the loader has no
     *                                  data directory, an older loader lacks the accessor, the
     *                                  directory cannot be created or the file is a symbolic link
     */
    public static SqliteDatabase open(PluginData plugin, String name) {
        return open(plugin, name, DatabaseOptions.defaults());
    }

    /**
     * Opens or reuses a database file in the plugin data directory.
     * The name is validated before the data directory is touched. The directory is created when
     * missing and resolved through {@code toRealPath()} so the registry key is the real file
     * location. Concurrent calls for the same file and options share one JDBC open: the first caller
     * creates the handle outside the registry lock and other callers wait for its result. The
     * accessor {@link PluginData#getDataDirectory()} requires Avrix Loader 2.7.0 or newer; there is
     * no fallback to the working directory.
     *
     * @param plugin  plugin that owns the database and its data directory
     * @param name    safe file base name, with or without the {@code .db} suffix
     * @param options queue capacity and busy timeout used when a handle is created
     * @return the shared handle for the file
     * @throws NullPointerException     if {@code plugin}, {@code name} or {@code options} is null
     * @throws IllegalArgumentException if the name is blank or is not a safe ASCII base name of
     *                                  letters, digits, underscores and hyphens
     * @throws IllegalStateException    if the file is open or opening for another plugin, with other
     *                                  options, or is still closing
     * @throws DatabaseException        with {@link DatabaseError#UNAVAILABLE} if the loader has no
     *                                  data directory, an older loader lacks the accessor, the
     *                                  directory cannot be created or the file is a symbolic link;
     *                                  with {@link DatabaseError#CLOSED} when a close starts while
     *                                  the file is opening
     */
    public static SqliteDatabase open(PluginData plugin, String name, DatabaseOptions options) {
        return open(plugin, name, options, null);
    }

    /**
     * Opens or reuses a database file and rejects the open when the owner already requested a close.
     * The close flag is checked under the registry lock before a registered or pending open is reused,
     * so a closing owner cannot adopt a handle.
     *
     * @param plugin     plugin that owns the database and its data directory
     * @param name       safe file base name, with or without the {@code .db} suffix
     * @param options    queue capacity and busy timeout used when a handle is created
     * @param closedFlag owner close flag, or {@code null} when the caller has no close state
     * @return the shared handle for the file
     */
    static SqliteDatabase open(PluginData plugin, String name, DatabaseOptions options, AtomicBoolean closedFlag) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(options, "options");
        String fileName = databaseFileName(name);
        // The token is registered before the directory is touched, so a close that runs while the
        // lookup is blocked can invalidate this open instead of letting it register afterwards.
        Resolution resolution = trackResolution(plugin);
        try {
            Path file = resolveFile(dataDirectory(plugin), fileName);
            return register(resolution, file, plugin, options, closedFlag);
        } finally {
            forgetResolution(resolution);
        }
    }

    /**
     * Registers the resolved file and returns the shared handle.
     * The cancellation check and the pending reservation happen in one registry lock scope, so a
     * close either invalidates this open before the handoff or sees its pending entry afterwards.
     *
     * @param resolution token registered before the data directory was resolved
     * @param file       real file location of the requested database
     * @param plugin     plugin that owns the database
     * @param options    queue capacity and busy timeout used when a handle is created
     * @param closedFlag owner close flag, or {@code null} when the caller has no close state
     * @return the shared handle for the file
     */
    private static SqliteDatabase register(Resolution resolution, Path file, PluginData plugin,
            DatabaseOptions options, AtomicBoolean closedFlag) {
        Opening opening;
        boolean creator;
        synchronized (REGISTRY_LOCK) {
            if (resolution.cancelled) {
                throw closedWhileClosing(file);
            }
            if (closedFlag != null && closedFlag.get()) {
                throw closedWhileClosing(file);
            }
            Entry existing = REGISTRY.get(file);
            if (existing != null) {
                if (!existing.database().isReleased()) {
                    if (!existing.database().isOpen()) {
                        throw new IllegalStateException("SQLite database " + file + " is still closing");
                    }
                    if (existing.owner() != plugin || !existing.options().equals(options)) {
                        throw new IllegalStateException("SQLite database " + file
                                + " is already open for another plugin or with other options");
                    }
                    return existing.database();
                }
                REGISTRY.remove(file);
            }
            SqliteDatabase draining = DRAINING.get(file);
            if (draining != null) {
                if (!draining.isReleased()) {
                    throw closedWhileClosing(file);
                }
                DRAINING.remove(file);
            }
            Opening current = PENDING.get(file);
            if (current == null) {
                opening = new Opening(file, plugin, options);
                PENDING.put(file, opening);
                creator = true;
            } else {
                if (current.cancelled) {
                    throw closedWhileClosing(file);
                }
                if (current.owner != plugin || !current.options.equals(options)) {
                    throw new IllegalStateException("SQLite database " + file
                            + " is already opening for another plugin or with other options");
                }
                opening = current;
                creator = false;
            }
        }
        return creator ? create(opening) : await(opening);
    }

    private static SqliteDatabase create(Opening opening) {
        Path file = opening.file;
        SqliteDatabase database;
        try {
            database = SqliteDatabase.open(file, opening.options);
        } catch (RuntimeException | Error e) {
            synchronized (REGISTRY_LOCK) {
                if (PENDING.get(file) == opening) {
                    PENDING.remove(file);
                }
            }
            opening.result.completeExceptionally(e);
            throw e;
        }
        boolean cancelled;
        synchronized (REGISTRY_LOCK) {
            if (PENDING.get(file) == opening) {
                PENDING.remove(file);
            }
            cancelled = opening.cancelled;
            if (cancelled) {
                DRAINING.put(file, database);
            } else {
                Entry entry = new Entry(file, opening.owner, opening.options, database);
                REGISTRY.put(file, entry);
                database.whenReleased(() -> unregister(entry));
            }
        }
        if (cancelled) {
            database.closeAsync();
            database.whenReleased(() -> forgetDraining(file, database));
            throw closedWhileClosing(file);
        }
        opening.result.complete(database);
        return database;
    }

    private static SqliteDatabase await(Opening opening) {
        try {
            return opening.result.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    private static Resolution trackResolution(PluginData owner) {
        Resolution resolution = new Resolution(owner);
        synchronized (REGISTRY_LOCK) {
            RESOLVING.add(resolution);
        }
        return resolution;
    }

    private static void forgetResolution(Resolution resolution) {
        synchronized (REGISTRY_LOCK) {
            RESOLVING.remove(resolution);
        }
    }

    /**
     * Cancels in-progress opens of the owner and returns the registered handles to close.
     * The resolution tokens, pending reservations and the registered snapshot are read in one
     * registry lock scope, so an open that is blocked on its data directory is invalidated before it
     * can register a handle and no handle registered before this call is missed.
     *
     * @param owner plugin whose opens are cancelled, or {@code null} for every plugin
     * @return handles registered for the owner at the time of the cancellation
     */
    private static List<Entry> cancelPending(PluginData owner) {
        String closing = owner == null
                ? "Persistent data for all plugins is closing"
                : "Persistent data for plugin '" + owner.id() + "' is closing";
        // Cancel data stores before the registry lock: completing the open future runs continuations
        // that call back into the data layer, and one blocked on its data directory has no pending
        // opening yet, so its resolution token is the only state this call can invalidate.
        Data.cancelPendingOpens(owner, new DatabaseException(DatabaseError.CLOSED, closing));
        List<Opening> cancelled = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        synchronized (REGISTRY_LOCK) {
            for (Resolution resolution : RESOLVING) {
                if (owner == null || resolution.owner == owner) {
                    resolution.cancelled = true;
                }
            }
            for (Opening opening : PENDING.values()) {
                if (!opening.cancelled && (owner == null || opening.owner == owner)) {
                    opening.cancelled = true;
                    cancelled.add(opening);
                }
            }
            for (Entry entry : REGISTRY.values()) {
                if (owner == null || entry.owner() == owner) {
                    entries.add(entry);
                }
            }
        }
        for (Opening opening : cancelled) {
            opening.result.completeExceptionally(closedWhileClosing(opening.file));
        }
        return entries;
    }

    private static DatabaseException closedWhileClosing(Path file) {
        return new DatabaseException(DatabaseError.CLOSED, "SQLite database " + file + " is closing");
    }

    private static void forgetDraining(Path file, SqliteDatabase database) {
        synchronized (REGISTRY_LOCK) {
            if (DRAINING.get(file) == database) {
                DRAINING.remove(file);
            }
        }
    }

    /**
     * Starts closing every database owned by the plugin and waits a bounded time for their release.
     * Owners are matched by plugin identity, not equality. An open that is still in progress for the
     * plugin is cancelled without waiting: its waiters fail with {@link DatabaseError#CLOSED}, an
     * opener still resolving the data directory cannot register a handle afterwards, and a handle
     * whose open completes after the cancellation is discarded. When the plugin owns the managed
     * persistent data store, its data is first flushed and closed through
     * {@link Data#closeAsync(PluginData)} and only then is the store handle requested to close;
     * every other handle is requested to close immediately. The plugin's persistent scheduler is
     * detached and stopped before in-progress opens are cancelled, so no durable task is dispatched
     * against a closing handle. Region caches of the plugin are detached as well, so no later spatial
     * query can serve entries that belong to the closed storage file. The call is idempotent, never
     * waits while holding the registry lock and skips waiting on threads that cannot safely block.
     *
     * @param plugin plugin whose databases are closed
     * @throws NullPointerException if {@code plugin} is null
     */
    public static void closeAll(PluginData plugin) {
        Objects.requireNonNull(plugin, "plugin");
        SchedulerRuntime.closePersistent(plugin);
        Regions.closeAll(plugin);
        close(cancelPending(plugin));
    }

    /**
     * Closes every database opened through this class and both game database slots.
     * This is a lifecycle fallback for stopping producers before plugin shutdown: persistent schedulers
     * are detached without permanently stopping the shared scheduler, in-progress opens are cancelled
     * in the same way as by {@link #closeAll}, persistent data of every owner with a managed data store
     * is flushed and closed through {@link Data#closeAsync(PluginData)} before that store is released,
     * the call is idempotent, never waits while holding the registry lock and waits a bounded time for
     * all releases. Region caches are detached before the handles close. A repeated request is safe
     * after {@link Data#shutdown()} because closing the data of an owner is idempotent.
     */
    public static void shutdown() {
        SchedulerRuntime.closeAllPersistent();
        Regions.shutdown();
        close(cancelPending(null));
        DatabaseRuntime.shutdown();
    }

    /**
     * Returns the shared game database facade.
     * The first access lazily opens the database synchronously with the path registered by
     * {@link DatabaseRuntime#serverReady}.
     *
     * @return the game database facade for the current server world
     * @throws DatabaseException with {@link DatabaseError#UNAVAILABLE} if the game database was not
     *                           registered, was closed or cannot be opened
     */
    public static GameDatabase game() {
        return DatabaseRuntime.game();
    }

    /**
     * Returns the shared players database facade.
     * The first access lazily opens the database synchronously with the path registered by
     * {@link DatabaseRuntime#playersReady(Path)}.
     *
     * @return the players database facade
     * @throws DatabaseException with {@link DatabaseError#UNAVAILABLE} if the players database was
     *                           not registered, was closed or cannot be opened
     */
    public static GameDatabase players() {
        return DatabaseRuntime.players();
    }

    private static Path dataDirectory(PluginData plugin) {
        Optional<Path> directory;
        try {
            directory = plugin.getDataDirectory();
        } catch (NoSuchMethodError e) {
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Plugin data directories require Avrix Loader 2.7.0 or newer", e);
        } catch (UncheckedIOException e) {
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Failed to create the plugin data directory", e);
        }
        if (directory == null || directory.isEmpty()) {
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Plugin has no data directory; Avrix Loader 2.7.0 or newer is required");
        }
        return directory.get();
    }

    private static Path resolveFile(Path directory, String fileName) {
        try {
            Files.createDirectories(directory);
            Path file = directory.toRealPath().resolve(fileName);
            if (Files.isSymbolicLink(file)) {
                throw new DatabaseException(DatabaseError.UNAVAILABLE,
                        "Refusing to open symbolic link " + file);
            }
            return file;
        } catch (IOException e) {
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Failed to prepare the plugin data directory " + directory, e);
        }
    }

    private static String databaseFileName(String name) {
        Objects.requireNonNull(name, "name");
        String base = name;
        if (base.length() > SUFFIX.length() && base.regionMatches(true, base.length() - SUFFIX.length(),
                SUFFIX, 0, SUFFIX.length())) {
            base = base.substring(0, base.length() - SUFFIX.length());
        }
        if (!isSafeName(base)) {
            throw new IllegalArgumentException("Database name must be a safe ASCII base name of letters, "
                    + "digits, underscores and hyphens with an optional .db suffix but was \"" + name + "\"");
        }
        return base + SUFFIX;
    }

    private static boolean isSafeName(String base) {
        if (base.isEmpty()) {
            return false;
        }
        for (int index = 0; index < base.length(); index++) {
            char symbol = base.charAt(index);
            if (!(symbol >= 'a' && symbol <= 'z') && !(symbol >= 'A' && symbol <= 'Z')
                    && !(symbol >= '0' && symbol <= '9') && symbol != '_' && symbol != '-') {
                return false;
            }
        }
        return true;
    }

    private static void close(List<Entry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        List<Release> releases = new ArrayList<>(entries.size());
        List<Entry> dataEntries = new ArrayList<>();
        for (Entry entry : entries) {
            // Compare resolved paths, not names: on a case-insensitive file system an earlier direct
            // open may have registered the managed store under a different letter case.
            if (DATA_FILE.equals(entry.file().getFileName())) {
                dataEntries.add(entry);
            } else {
                releases.add(new Release(entry.database(), entry.database().closeAsync()));
            }
        }
        for (Entry entry : dataEntries) {
            releases.add(dataRelease(entry));
        }
        awaitReleases(releases);
    }

    /**
     * Flushes and closes the persistent data of the owner through {@link Data#closeAsync(PluginData)},
     * then requests the close of the managed data store handle. A failed flush is logged with its
     * cause and does not keep the handle open.
     *
     * @param entry registered handle of the managed persistent data store
     * @return the handle together with the future that completes after its release
     */
    private static Release dataRelease(Entry entry) {
        SqliteDatabase database = entry.database();
        CompletableFuture<Void> flushed;
        try {
            flushed = Data.closeAsync(entry.owner());
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to flush persistent data before closing SQLite database {}",
                    entry.file(), e);
            flushed = CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> handled = flushed.handle((ignored, failure) -> {
            if (failure != null) {
                LOGGER.warn("Failed to flush persistent data before closing SQLite database {}",
                        entry.file(), failure);
            }
            return null;
        });
        return new Release(database, handled.thenCompose(ignored -> database.closeAsync()));
    }

    /**
     * Requests an asynchronous close for every handle, then waits for all releases in one budget.
     * Waiting is skipped on threads that cannot block, and every timeout, failed release or
     * interruption is logged instead of being swallowed.
     *
     * @param databases handles to close; the list may be empty
     */
    static void closeDatabases(List<SqliteDatabase> databases) {
        if (databases.isEmpty()) {
            return;
        }
        List<Release> releases = new ArrayList<>(databases.size());
        for (SqliteDatabase database : databases) {
            releases.add(new Release(database, database.closeAsync()));
        }
        awaitReleases(releases);
    }

    /**
     * Waits for every requested release in one shared budget without holding the registry lock.
     * Waiting is skipped on threads that cannot block, and every timeout, failed release or
     * interruption is logged instead of being swallowed.
     *
     * @param releases handles together with the futures that complete when they are released
     */
    private static void awaitReleases(List<Release> releases) {
        long deadline = System.nanoTime() + RELEASE_BUDGET_NANOS;
        for (Release release : releases) {
            if (!release.database().canAwaitClose()) {
                continue;
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                LOGGER.warn("Timed out after {} ms while closing SQLite databases", RELEASE_BUDGET_MILLIS);
                return;
            }
            try {
                release.future().get(remaining, TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                LOGGER.warn("Timed out after {} ms while closing SQLite databases",
                        RELEASE_BUDGET_MILLIS, e);
                return;
            } catch (ExecutionException e) {
                LOGGER.warn("Failed to release SQLite database", e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.warn("Interrupted while waiting for SQLite databases to close", e);
                return;
            }
        }
    }

    private static void unregister(Entry entry) {
        synchronized (REGISTRY_LOCK) {
            if (REGISTRY.get(entry.file()) == entry) {
                REGISTRY.remove(entry.file());
            }
        }
    }

    /**
     * Token of one open that is still resolving its data directory before it reaches the registry.
     */
    private static final class Resolution {

        private final PluginData owner;
        private boolean cancelled;

        private Resolution(PluginData owner) {
            this.owner = owner;
        }
    }

    /**
     * Reservation for one in-progress open shared by concurrent callers.
     */
    private static final class Opening {

        private final Path file;
        private final PluginData owner;
        private final DatabaseOptions options;
        private final CompletableFuture<SqliteDatabase> result = new CompletableFuture<>();
        private boolean cancelled;

        private Opening(Path file, PluginData owner, DatabaseOptions options) {
            this.file = file;
            this.owner = owner;
            this.options = options;
        }
    }

    /**
     * Registered handle together with the owner and options it was opened with.
     */
    private record Entry(Path file, PluginData owner, DatabaseOptions options, SqliteDatabase database) {
    }

    /**
     * Handle together with the future that completes when the handle is released.
     */
    private record Release(SqliteDatabase database, CompletableFuture<Void> future) {
    }
}
