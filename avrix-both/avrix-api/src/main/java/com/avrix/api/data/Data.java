package com.avrix.api.data;

import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.DatabaseRuntime;
import com.avrix.api.database.Databases;
import com.avrix.api.database.GameAccount;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Provides asynchronous, cached access to persistent plugin data.
 * <p>
 * Each plugin owns one lazy database opened on a virtual thread through
 * {@link DatabaseRuntime#openStorage(PluginData, AtomicBoolean)}. Loads are single-flight per plugin
 * and return a future; synchronous getters never block and only expose a value that is already
 * cached. Callers must load data asynchronously before reading it from the cache.
 * <p>
 * Built-in scopes are shared by every plugin and keyed by the current world where applicable. A
 * blank or missing world name is rejected before a store is created. Custom scopes are namespaced
 * by plugin identifier so they cannot collide with built-in or other custom records.
 * <p>
 * A failed lazy database open is discarded, so the next load retries with a fresh store.
 */
public final class Data {

    private static final Logger LOGGER = LoggerFactory.getLogger(Data.class);

    private static final String KEY_SEPARATOR = "\n";
    private static final String CUSTOM_SCOPE_PREFIX = "custom:";
    private static final String SERVER_SCOPE = "server";
    private static final String SERVER_ID = "server";
    private static final String WORLD_SCOPE = "world";
    private static final String PLAYER_SCOPE = "player";
    private static final String FACTION_SCOPE = "faction";
    private static final long SHUTDOWN_TIMEOUT_SECONDS = 2L;

    private static final Executor OFF_THREAD = task -> Thread.ofVirtual()
            .name("avrix-data-open")
            .start(task);
    private static final Map<PluginData, Store> STORES = new IdentityHashMap<>();

    private static volatile boolean shuttingDown;

    /**
     * Prevents instantiation of the static data facade.
     *
     * @throws UnsupportedOperationException always
     */
    private Data() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Loads a custom record for the plugin asynchronously.
     * <p>
     * The scope is namespaced by the plugin identifier, so custom names cannot collide with
     * built-in scopes or with another plugin's custom scopes.
     *
     * @param plugin plugin that owns the record
     * @param scope  custom scope name, preserved exactly as supplied
     * @param id     record identifier inside the custom scope, preserved exactly as supplied
     * @return a future completed with the record, or completed exceptionally when loading fails
     * @throws NullPointerException     if {@code plugin}, {@code scope} or {@code id} is null
     * @throws IllegalArgumentException if {@code scope} or {@code id} is blank
     * @throws IllegalStateException    if the runtime is shutting down
     */
    public static CompletableFuture<PersistentData> loadCustomAsync(PluginData plugin, String scope, String id) {
        requirePlugin(plugin);
        String customScope = customScope(plugin, requireText(scope, "scope"));
        String customId = requireText(id, "id");
        return storeFor(plugin).load(customScope, customId);
    }

    /**
     * Loads the plugin's server-wide record asynchronously.
     *
     * @param plugin plugin that owns the record
     * @return a future completed with the server record, or completed exceptionally when loading fails
     * @throws NullPointerException  if {@code plugin} is null
     * @throws IllegalStateException if the runtime is shutting down
     */
    public static CompletableFuture<PersistentData> loadServerAsync(PluginData plugin) {
        requirePlugin(plugin);
        return storeFor(plugin).load(SERVER_SCOPE, SERVER_ID);
    }

    /**
     * Loads the current world's record asynchronously.
     * <p>
     * The world name is captured and validated from {@link Core#gameSaveWorld()} on the calling
     * thread before a store is created.
     *
     * @param plugin plugin that owns the record
     * @return a future completed with the world record, or completed exceptionally when loading fails
     * @throws NullPointerException  if {@code plugin} is null
     * @throws IllegalStateException if the runtime is shutting down, or the current world name is
     *                               unavailable, blank or contains the reserved key separator
     */
    public static CompletableFuture<PersistentData> loadWorldAsync(PluginData plugin) {
        requirePlugin(plugin);
        String world = currentWorld();
        return storeFor(plugin).load(WORLD_SCOPE, world);
    }

    /**
     * Loads a player's record in the current world asynchronously.
     * <p>
     * The exact username is kept as supplied. The world name is captured and validated from
     * {@link Core#gameSaveWorld()} on the calling thread before a store is created.
     *
     * @param plugin   plugin that owns the record
     * @param username exact username of the player; the value is not normalized
     * @return a future completed with the player record, or completed exceptionally when loading fails
     * @throws NullPointerException     if {@code plugin} or {@code username} is null
     * @throws IllegalArgumentException if {@code username} is blank
     * @throws IllegalStateException    if the runtime is shutting down, or the current world name is
     *                                  unavailable, blank or contains the reserved key separator
     */
    public static CompletableFuture<PersistentData> loadPlayerAsync(PluginData plugin, String username) {
        requirePlugin(plugin);
        String exactUsername = requireText(username, "username");
        String world = currentWorld();
        return storeFor(plugin).loadPlayer(playerId(world, exactUsername));
    }

    /**
     * Loads a player's record in the current world asynchronously.
     * <p>
     * The username is read from the player without normalization, and the world name is captured from
     * {@link Core#gameSaveWorld()} on the calling thread.
     *
     * @param plugin plugin that owns the record
     * @param player player whose username identifies the record
     * @return a future completed with the player record, or completed exceptionally when loading fails
     * @throws NullPointerException     if {@code plugin} or {@code player} is null, or the player has no username
     * @throws IllegalArgumentException if the player's username is blank
     * @throws IllegalStateException    if the runtime is shutting down, or the current world name is
     *                                  unavailable, blank or contains the reserved key separator
     */
    public static CompletableFuture<PersistentData> loadPlayerAsync(PluginData plugin, IsoPlayer player) {
        requirePlugin(plugin);
        Objects.requireNonNull(player, "player");
        return loadPlayerAsync(plugin, player.getUsername());
    }

    /**
     * Loads an account's record asynchronously.
     * <p>
     * Account data is linked to the account username and therefore shares the player record for that
     * exact username in the current world. Steam identifiers and online identifiers are not used,
     * and the world is captured and validated from {@link Core#gameSaveWorld()} on the calling thread.
     *
     * @param plugin  plugin that owns the record
     * @param account account whose username identifies the record
     * @return a future completed with the account record, or completed exceptionally when loading fails
     * @throws NullPointerException     if {@code plugin} or {@code account} is null, or the account has no username
     * @throws IllegalArgumentException if the account username is blank
     * @throws IllegalStateException    if the runtime is shutting down, or the current world name is
     *                                  unavailable, blank or contains the reserved key separator
     */
    public static CompletableFuture<PersistentData> loadAccountAsync(PluginData plugin, GameAccount account) {
        requirePlugin(plugin);
        Objects.requireNonNull(account, "account");
        return loadPlayerAsync(plugin, account.username());
    }

    /**
     * Loads a faction's record in the current world asynchronously.
     * <p>
     * The world name is captured and validated from {@link Core#gameSaveWorld()} on the calling
     * thread before a store is created. The record is keyed by the faction name.
     *
     * @param plugin  plugin that owns the record
     * @param faction faction whose name identifies the record
     * @return a future completed with the faction record, or completed exceptionally when loading fails
     * @throws NullPointerException     if {@code plugin} or {@code faction} is null, or the faction has no name
     * @throws IllegalArgumentException if the faction name is blank
     * @throws IllegalStateException    if the runtime is shutting down, or the current world name is
     *                                  unavailable, blank or contains the reserved key separator
     */
    public static CompletableFuture<PersistentData> loadFactionAsync(PluginData plugin, Faction faction) {
        requirePlugin(plugin);
        Objects.requireNonNull(faction, "faction");
        String name = requireText(faction.getName(), "faction name");
        String world = currentWorld();
        return storeFor(plugin).load(FACTION_SCOPE, scopedId(world, name));
    }

    /**
     * Returns the cached custom record for the plugin without blocking.
     *
     * @param plugin plugin that owns the record
     * @param scope  custom scope name used when the record was loaded
     * @param id     record identifier used when the record was loaded
     * @return the cached record
     * @throws NullPointerException     if {@code plugin}, {@code scope} or {@code id} is null
     * @throws IllegalArgumentException if {@code scope} or {@code id} is blank
     * @throws IllegalStateException    if no cached record exists for the supplied scope and identifier
     */
    public static PersistentData custom(PluginData plugin, String scope, String id) {
        requirePlugin(plugin);
        String customScope = customScope(plugin, requireText(scope, "scope"));
        String customId = requireText(id, "id");
        return cached(plugin, customScope, customId,
                () -> "custom data in scope '" + scope + "' with id '" + id + "'");
    }

    /**
     * Returns the cached server-wide record for the plugin without blocking.
     *
     * @param plugin plugin that owns the record
     * @return the cached server record
     * @throws NullPointerException  if {@code plugin} is null
     * @throws IllegalStateException if no cached server record exists
     */
    public static PersistentData server(PluginData plugin) {
        requirePlugin(plugin);
        return cached(plugin, SERVER_SCOPE, SERVER_ID, () -> "server data");
    }

    /**
     * Returns the cached record for the current world without blocking.
     * <p>
     * The world name is read from {@link Core#gameSaveWorld()} on the calling thread, so a different
     * current world yields a different cache entry.
     *
     * @param plugin plugin that owns the record
     * @return the cached world record
     * @throws NullPointerException  if {@code plugin} is null
     * @throws IllegalStateException if the current world name is unavailable, blank or contains the
     *                               reserved key separator, or no cached record exists for the world
     */
    public static PersistentData world(PluginData plugin) {
        requirePlugin(plugin);
        String world = currentWorld();
        return cached(plugin, WORLD_SCOPE, world, () -> "world data for world '" + world + "'");
    }

    /**
     * Returns the cached record for a player in the current world without blocking.
     *
     * @param plugin plugin that owns the record
     * @param player player whose exact username identifies the record
     * @return the cached player record
     * @throws NullPointerException     if {@code plugin} or {@code player} is null, or the player has no username
     * @throws IllegalArgumentException if the player's username is blank
     * @throws IllegalStateException    if the current world name is unavailable, blank or contains the
     *                                  reserved key separator, or no cached player record exists
     */
    public static PersistentData player(PluginData plugin, IsoPlayer player) {
        requirePlugin(plugin);
        Objects.requireNonNull(player, "player");
        return cachedPlayer(plugin, requireText(player.getUsername(), "username"), "player");
    }

    /**
     * Returns the cached record for an account without blocking.
     * <p>
     * The lookup uses the account username and therefore resolves the same player record as
     * {@link #player(PluginData, IsoPlayer)} for that username in the current world.
     *
     * @param plugin  plugin that owns the record
     * @param account account whose username identifies the record
     * @return the cached account record
     * @throws NullPointerException     if {@code plugin} or {@code account} is null, or the account has no username
     * @throws IllegalArgumentException if the account username is blank
     * @throws IllegalStateException    if the current world name is unavailable, blank or contains the
     *                                  reserved key separator, or no cached account record exists
     */
    public static PersistentData account(PluginData plugin, GameAccount account) {
        requirePlugin(plugin);
        Objects.requireNonNull(account, "account");
        return cachedPlayer(plugin, requireText(account.username(), "account username"), "account");
    }

    /**
     * Returns the cached record for a faction in the current world without blocking.
     *
     * @param plugin  plugin that owns the record
     * @param faction faction whose name identifies the record
     * @return the cached faction record
     * @throws NullPointerException     if {@code plugin} or {@code faction} is null, or the faction has no name
     * @throws IllegalArgumentException if the faction name is blank
     * @throws IllegalStateException    if the current world name is unavailable, blank or contains the
     *                                  reserved key separator, or no cached faction record exists
     */
    public static PersistentData faction(PluginData plugin, Faction faction) {
        requirePlugin(plugin);
        Objects.requireNonNull(faction, "faction");
        String name = requireText(faction.getName(), "faction name");
        String world = currentWorld();
        return cached(plugin, FACTION_SCOPE, scopedId(world, name),
                () -> "faction data for faction '" + name + "' in world '" + world + "'");
    }

    /**
     * Flushes pending writes for the plugin without blocking.
     * <p>
     * Does nothing when the plugin has not used any data API yet. The returned future completes when
     * the store has flushed, so the plugin can close its database afterwards.
     *
     * @param plugin plugin whose data is flushed
     * @return a future completed when the flush finishes, or completed exceptionally on failure
     * @throws NullPointerException if {@code plugin} is null
     */
    public static CompletableFuture<Void> flushAsync(PluginData plugin) {
        requirePlugin(plugin);
        Store store;
        synchronized (STORES) {
            store = STORES.get(plugin);
        }
        return store == null ? CompletableFuture.completedFuture(null) : store.flushAsync();
    }

    /**
     * Stops new data work for the plugin and closes its store after flushing.
     * <p>
     * The database handle opened through {@link Databases} is not closed here: the owning plugin is
     * expected to call {@link Databases#closeAll(PluginData)} after this future completes. A later
     * load for the same plugin descriptor opens a fresh store. The returned future is a copy, so a
     * caller that cancels it does not suppress the store cleanup or the underlying close. The request
     * is also honored during {@link #shutdown()}: the store stays registered until its close future
     * completes, so a later database close is chained after the final flush.
     *
     * @param plugin plugin whose data is closed
     * @return a future completed when the store closes, or completed exceptionally on failure
     * @throws NullPointerException if {@code plugin} is null
     */
    public static CompletableFuture<Void> closeAsync(PluginData plugin) {
        requirePlugin(plugin);
        Store store;
        synchronized (STORES) {
            store = STORES.get(plugin);
            if (store == null && STORES.isEmpty()) {
                DataLifecycle.deactivate();
            }
        }
        if (store == null) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> closing = store.closeAsync().whenComplete((ignored, error) -> {
            synchronized (STORES) {
                if (STORES.get(plugin) == store) {
                    STORES.remove(plugin);
                }
                if (STORES.isEmpty()) {
                    DataLifecycle.deactivate();
                }
            }
        });
        return closing.copy();
    }

    /**
     * Cancels stores whose database is still opening when their owner starts closing.
     * <p>
     * This is an internal lifecycle hook called by {@link Databases} and is not intended for plugins.
     * A {@code null} owner selects every store, otherwise only the store of that exact plugin instance
     * is selected. A store whose open already completed is left untouched, because the database layer
     * closes its handle through {@link Databases#closeAll(PluginData)}. A store whose open is still
     * pending fails with the supplied failure and is discarded, so the next load opens a fresh store.
     *
     * @param owner   exact plugin whose pending store is cancelled, or {@code null} to cancel all stores
     * @param failure failure that completes the pending open
     * @throws NullPointerException if {@code failure} is null
     */
    public static void cancelPendingOpens(PluginData owner, DatabaseException failure) {
        Objects.requireNonNull(failure, "failure");
        List<Store> stores = new ArrayList<>();
        synchronized (STORES) {
            for (Map.Entry<PluginData, Store> entry : STORES.entrySet()) {
                if (owner == null || entry.getKey() == owner) {
                    stores.add(entry.getValue());
                }
            }
        }
        for (Store store : stores) {
            store.cancelPendingOpen(failure);
        }
    }

    /**
     * Stops new data work, closes every open store concurrently and waits up to two seconds.
     * <p>
     * Called during Avrix API shutdown after the shared scheduler stops. Every store is closed at the
     * same time and stays registered until its close future completes, so a timeout or interruption
     * cannot hide a pending final flush: the following {@link Databases#shutdown()} step chains the
     * database close on that same future instead of closing the file under running writes.
     */
    public static void shutdown() {
        List<PluginData> owners;
        synchronized (STORES) {
            shuttingDown = true;
            owners = new ArrayList<>(STORES.keySet());
            DataLifecycle.deactivate();
        }
        if (owners.isEmpty()) {
            return;
        }
        List<CompletableFuture<Void>> closing = new ArrayList<>(owners.size());
        for (PluginData owner : owners) {
            closing.add(closeAsync(owner));
        }
        CompletableFuture<Void> drained = CompletableFuture.allOf(
                closing.toArray(CompletableFuture<?>[]::new));
        try {
            drained.get(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Interrupted while closing persistent data", e);
        } catch (TimeoutException e) {
            LOGGER.warn("Persistent data did not finish closing within {} seconds", SHUTDOWN_TIMEOUT_SECONDS);
        } catch (ExecutionException e) {
            LOGGER.warn("Persistent data failed to close", unwrap(e));
        }
    }

    static void flushAllAsync() {
        for (Store store : activeStores()) {
            store.flushAsync().whenComplete((ignored, error) -> logFlushFailure(store, error));
        }
    }

    static void flushPlayersAsync() {
        for (Store store : activeStores()) {
            store.flushPlayerDataAsync().whenComplete((ignored, error) -> logFlushFailure(store, error));
        }
    }

    static void preloadPlayer(String world, String username) {
        if (!isUsableWorld(world) || username == null || username.isBlank()) {
            return;
        }
        String id = playerId(world, username);
        for (Store store : activeStores()) {
            store.preloadPlayer(id);
        }
    }

    private static Store storeFor(PluginData plugin) {
        synchronized (STORES) {
            if (shuttingDown) {
                throw new IllegalStateException("Persistent data is shutting down and accepts no new work");
            }
            Store store = STORES.get(plugin);
            if (store == null) {
                Store created = new Store(plugin);
                STORES.put(plugin, created);
                DataLifecycle.activate();
                created.whenOpenFails(() -> discard(plugin, created));
                store = created;
            }
            return store;
        }
    }

    private static void discard(PluginData plugin, Store store) {
        synchronized (STORES) {
            if (STORES.get(plugin) == store) {
                STORES.remove(plugin);
            }
            if (STORES.isEmpty()) {
                DataLifecycle.deactivate();
            }
        }
    }

    private static PersistentData cachedPlayer(PluginData plugin, String username, String kind) {
        String world = currentWorld();
        return cached(plugin, PLAYER_SCOPE, playerId(world, username),
                () -> kind + " data for '" + username + "' in world '" + world + "'");
    }

    private static PersistentData cached(PluginData plugin, String scope, String id,
            Supplier<String> description) {
        Store store;
        synchronized (STORES) {
            store = STORES.get(plugin);
        }
        if (store == null) {
            throw new IllegalStateException("No cached " + description.get() + " for plugin '" + plugin.id()
                    + "': load the data asynchronously before reading the cache");
        }
        return store.cached(scope, id, description);
    }

    private static List<Store> activeStores() {
        synchronized (STORES) {
            return new ArrayList<>(STORES.values());
        }
    }

    private static String customScope(PluginData plugin, String scope) {
        return CUSTOM_SCOPE_PREFIX + plugin.id() + KEY_SEPARATOR + scope;
    }

    private static String playerId(String world, String username) {
        return scopedId(world, username);
    }

    private static String scopedId(String world, String name) {
        return world + KEY_SEPARATOR + name;
    }

    private static String currentWorld() {
        String world = Core.gameSaveWorld();
        if (world == null) {
            throw new IllegalStateException("The current world name is unavailable: "
                    + "load a world before using world, player, account or faction data");
        }
        if (world.isBlank()) {
            throw new IllegalStateException("The current world name is blank: "
                    + "load a world before using world, player, account or faction data");
        }
        if (world.contains(KEY_SEPARATOR)) {
            throw new IllegalStateException("The current world name contains the reserved persistent data "
                    + "key separator and cannot be used as a data scope");
        }
        return world;
    }

    private static boolean isUsableWorld(String world) {
        return world != null && !world.isBlank() && !world.contains(KEY_SEPARATOR);
    }

    private static void logFlushFailure(Store store, Throwable error) {
        if (error != null) {
            LOGGER.warn("Failed to flush persistent data for plugin '{}'", store.plugin.id(), unwrap(error));
        }
    }

    private static PluginData requirePlugin(PluginData plugin) {
        return Objects.requireNonNull(plugin, "plugin");
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name + " cannot be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " cannot be blank");
        }
        return value;
    }

    private static Throwable unwrap(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }

    private static final class Store {

        private final PluginData plugin;
        private final CompletableFuture<DataStore> opening;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Object closingLock = new Object();
        private volatile boolean playerData;
        private CompletableFuture<Void> closing;

        private Store(PluginData plugin) {
            this.plugin = plugin;
            this.opening = CompletableFuture.supplyAsync(
                    () -> new DataStore(DatabaseRuntime.openStorage(plugin, closed)), OFF_THREAD);
        }

        private void cancelPendingOpen(DatabaseException failure) {
            if (opening.completeExceptionally(failure)) {
                closed.set(true);
            }
        }

        private void whenOpenFails(Runnable cleanup) {
            opening.whenComplete((store, error) -> {
                if (error != null) {
                    cleanup.run();
                }
            });
        }

        private CompletableFuture<PersistentData> load(String scope, String id) {
            if (closed.get() || shuttingDown) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Persistent data for plugin '" + plugin.id() + "' no longer accepts new work"));
            }
            return opening.thenCompose(store -> store.load(scope, id));
        }

        private CompletableFuture<PersistentData> loadPlayer(String id) {
            playerData = true;
            return load(PLAYER_SCOPE, id);
        }

        private void preloadPlayer(String id) {
            if (closed.get() || shuttingDown || !playerData) {
                return;
            }
            load(PLAYER_SCOPE, id).whenComplete((data, error) -> {
                if (error != null) {
                    LOGGER.warn("Failed to preload persistent player data for plugin '{}'",
                            plugin.id(), unwrap(error));
                }
            });
        }

        private PersistentData cached(String scope, String id, Supplier<String> description) {
            if (closed.get()) {
                throw new IllegalStateException("Persistent data for plugin '" + plugin.id() + "' is closed");
            }
            if (opening.isCompletedExceptionally()) {
                throw new IllegalStateException("Persistent data for plugin '" + plugin.id()
                        + "' could not be opened", opening.exceptionNow());
            }
            DataStore store = opening.getNow(null);
            if (store == null) {
                throw new IllegalStateException("Persistent data for plugin '" + plugin.id()
                        + "' is still opening: load the data asynchronously and wait for the future first");
            }
            PersistentData data = store.cached(scope, id);
            if (data == null) {
                throw new IllegalStateException("No cached " + description.get() + " for plugin '" + plugin.id()
                        + "': load the data asynchronously before reading the cache");
            }
            return data;
        }

        private CompletableFuture<Void> flushPlayerDataAsync() {
            return playerData ? flushAsync() : CompletableFuture.completedFuture(null);
        }

        private CompletableFuture<Void> flushAsync() {
            if (closed.get()) {
                return closeAsync().copy();
            }
            return opening.thenCompose(DataStore::flushAsync);
        }

        private CompletableFuture<Void> closeAsync() {
            synchronized (closingLock) {
                if (closing == null) {
                    closed.set(true);
                    closing = opening.thenCompose(DataStore::closeAsync);
                }
                return closing;
            }
        }
    }
}
