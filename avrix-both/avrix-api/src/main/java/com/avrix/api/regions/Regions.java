package com.avrix.api.regions;

import com.avrix.plugins.PluginData;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Static facade for temporary and saved world regions of a plugin.
 *
 * <p>Every plugin has an identity-scoped registry with an in-memory index. Temporary regions exist
 * only in memory and are registered with {@link #register(PluginData, Region)}. Saved regions are
 * persisted in the plugin storage database with {@link #saveAsync(PluginData, Region)} and restored
 * explicitly with {@link #loadAsync(PluginData, String)}. The same world and identifier cannot be
 * temporary and saved at the same time. Cache lookups never block and never touch storage, so a
 * region becomes visible through them only after the operation that produced it completed.</p>
 *
 * <p>Database work is serialized per owner in invocation order and never blocks the caller. Closing
 * a plugin detaches its cache and abandons pending work without closing the shared database handle;
 * the database lifecycle closes the handle afterwards.</p>
 */
public final class Regions {

    private static final Map<PluginData, RegionRegistry> REGISTRIES = new IdentityHashMap<>();
    private static final Object REGISTRY_LOCK = new Object();

    private static volatile List<PluginData> ownerSnapshot = List.of();

    /**
     * Prevents instantiation of the static regions facade.
     *
     * @throws UnsupportedOperationException always
     */
    private Regions() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Registers or replaces a temporary region in the cache.
     * <p>
     * Temporary regions are not persisted and are removed by {@link #unregister(PluginData, String,
     * String)} or by closing the plugin owner. A key that is saved or is being saved is rejected.
     *
     * @param owner  plugin that owns the region
     * @param region region to register
     * @throws NullPointerException  if {@code owner} or {@code region} is null
     * @throws IllegalStateException if the same key is saved or is being saved
     */
    public static void register(PluginData owner, Region region) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(region, "region");
        stateFor(owner).register(region);
    }

    /**
     * Removes a temporary region from the cache.
     * <p>
     * Saved regions are not affected, and a key that is being saved is treated as saved. The method
     * does not touch storage.
     *
     * @param owner plugin that owns the region
     * @param world world that owns the region
     * @param id    identifier of the region
     * @return {@code true} if a temporary region was removed
     * @throws NullPointerException     if {@code owner}, {@code world} or {@code id} is null
     * @throws IllegalArgumentException if {@code world} or {@code id} is blank
     */
    public static boolean unregister(PluginData owner, String world, String id) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        String exactId = requireText(id, "id");
        RegionRegistry registry = state(owner);
        return registry != null && registry.unregister(exactWorld, exactId) != null;
    }

    /**
     * Persists a saved region and caches it after the write commits.
     * <p>
     * An existing saved region with the same key is replaced. The returned future completes
     * exceptionally when the key is currently temporary. The future is independent: cancelling it
     * does not cancel the queued write or its cache update.
     *
     * @param owner  plugin that owns the region
     * @param region region to save
     * @return a future completed when the region is cached as saved
     * @throws NullPointerException if {@code owner} or {@code region} is null
     */
    public static CompletableFuture<Void> saveAsync(PluginData owner, Region region) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(region, "region");
        return stateFor(owner).save(region);
    }

    /**
     * Removes a saved region from storage and from the cache when the delete commits.
     * <p>
     * A temporary region with the same key is not removed and yields a completed future with
     * {@code false}. The returned future is independent: cancelling it does not cancel the queued
     * delete or its cache update.
     *
     * @param owner plugin that owns the region
     * @param world world that owns the region
     * @param id    identifier of the region
     * @return a future completed with {@code true} when a stored row was removed
     * @throws NullPointerException     if {@code owner}, {@code world} or {@code id} is null
     * @throws IllegalArgumentException if {@code world} or {@code id} is blank
     */
    public static CompletableFuture<Boolean> removeAsync(PluginData owner, String world, String id) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        String exactId = requireText(id, "id");
        return stateFor(owner).remove(exactWorld, exactId);
    }

    /**
     * Loads every saved region of a world from storage and restores it in the cache.
     * <p>
     * Loading is explicit: saved regions are not restored automatically when the facade or the
     * plugin starts. The returned future completes exceptionally when a loaded key currently holds
     * a temporary region, so the two kinds never share a key. The future is independent: cancelling
     * it does not cancel the queued load or its cache update.
     *
     * @param owner plugin that owns the regions
     * @param world world whose saved regions are loaded
     * @return a future completed with the loaded regions
     * @throws NullPointerException     if {@code owner} or {@code world} is null
     * @throws IllegalArgumentException if {@code world} is blank
     */
    public static CompletableFuture<List<Region>> loadAsync(PluginData owner, String world) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        return stateFor(owner).load(exactWorld);
    }

    /**
     * Returns the cached region with the supplied key without blocking.
     *
     * @param owner plugin whose cache is queried
     * @param world world that owns the region
     * @param id    identifier of the region
     * @return the cached region, or an empty optional when it is absent
     * @throws NullPointerException     if {@code owner}, {@code world} or {@code id} is null
     * @throws IllegalArgumentException if {@code world} or {@code id} is blank
     */
    public static Optional<Region> get(PluginData owner, String world, String id) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        String exactId = requireText(id, "id");
        RegionRegistry registry = state(owner);
        return registry == null ? Optional.empty() : registry.get(exactWorld, exactId);
    }

    /**
     * Returns cached regions that contain a point without blocking.
     *
     * @param owner plugin whose cache is queried
     * @param world world to query
     * @param x     x coordinate
     * @param y     y coordinate
     * @param z     z coordinate
     * @return immutable list of matching regions
     * @throws NullPointerException     if {@code owner} or {@code world} is null
     * @throws IllegalArgumentException if {@code world} is blank
     */
    public static List<Region> at(PluginData owner, String world, float x, float y, float z) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        RegionRegistry registry = state(owner);
        return registry == null ? List.of() : registry.at(exactWorld, x, y, z);
    }

    /**
     * Returns cached regions that contain the current player position without blocking.
     * <p>
     * The world is read from {@link Core#gameSaveWorld()} and the position from the player on the
     * calling thread.
     *
     * @param owner  plugin whose cache is queried
     * @param player player whose position is used
     * @return immutable list of matching regions
     * @throws NullPointerException  if {@code owner} or {@code player} is null
     * @throws IllegalStateException if the current world name is unavailable or blank
     */
    public static List<Region> at(PluginData owner, IsoPlayer player) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(player, "player");
        String world = currentWorld();
        return at(owner, world, player.getX(), player.getY(), player.getZ());
    }

    /**
     * Returns cached regions whose shape overlaps the supplied shape without blocking.
     *
     * @param owner plugin whose cache is queried
     * @param world world to query
     * @param shape shape to test against cached regions
     * @return immutable list of matching regions
     * @throws NullPointerException     if {@code owner}, {@code world} or {@code shape} is null
     * @throws IllegalArgumentException if {@code world} is blank
     */
    public static List<Region> intersecting(PluginData owner, String world, RegionShape shape) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        Objects.requireNonNull(shape, "shape");
        RegionRegistry registry = state(owner);
        return registry == null ? List.of() : registry.intersecting(exactWorld, shape);
    }

    /**
     * Returns every cached region of a world without blocking.
     *
     * @param owner plugin whose cache is queried
     * @param world world to query
     * @return immutable list of regions in the world
     * @throws NullPointerException     if {@code owner} or {@code world} is null
     * @throws IllegalArgumentException if {@code world} is blank
     */
    public static List<Region> all(PluginData owner, String world) {
        Objects.requireNonNull(owner, "owner");
        String exactWorld = requireText(world, "world");
        RegionRegistry registry = state(owner);
        return registry == null ? List.of() : registry.all(exactWorld);
    }

    /**
     * Detaches the cache of one plugin and abandons its pending region work.
     * <p>
     * The shared database handle is not closed here; the database lifecycle owns it and closes it
     * after this method returns. The call is idempotent, and a later operation for the same owner
     * starts with an empty cache.
     *
     * @param plugin plugin whose regions are detached
     * @throws NullPointerException if {@code plugin} is null
     */
    public static void closeAll(PluginData plugin) {
        Objects.requireNonNull(plugin, "plugin");
        RegionRegistry registry;
        List<CompletableFuture<?>> abandoned = List.of();
        boolean active = false;
        synchronized (REGISTRY_LOCK) {
            registry = REGISTRIES.get(plugin);
            if (registry != null) {
                active = registry.hasRegions();
                abandoned = registry.detach();
                REGISTRIES.remove(plugin);
            }
            if (active) {
                refreshOwnersLocked();
            }
        }
        if (registry != null) {
            registry.failDetached(abandoned);
        }
    }

    /**
     * Detaches the caches of every plugin and abandons all pending region work.
     * <p>
     * The shared database handles are not closed here. The call is idempotent and leaves every
     * plugin owner without cached regions; a later operation starts with a fresh empty cache.
     */
    public static void shutdown() {
        List<RegionRegistry> registries;
        List<Runnable> completions = new ArrayList<>();
        synchronized (REGISTRY_LOCK) {
            registries = new ArrayList<>(REGISTRIES.values());
            for (RegionRegistry registry : registries) {
                List<CompletableFuture<?>> abandoned = registry.detach();
                completions.add(() -> registry.failDetached(abandoned));
            }
            REGISTRIES.clear();
            ownerSnapshot = List.of();
        }
        for (Runnable completion : completions) {
            completion.run();
        }
    }

    /**
     * Returns the cached immutable snapshot of owners with at least one cached region.
     * <p>
     * The snapshot is replaced only when the set of active owners changes, so a call allocates
     * nothing and is safe for frequent tracker polling.
     *
     * @return immutable list of owners with cached regions
     */
    static List<PluginData> owners() {
        return ownerSnapshot;
    }

    /**
     * Rebuilds the active owner snapshot after a registry changed its content.
     */
    static void refreshOwners() {
        synchronized (REGISTRY_LOCK) {
            refreshOwnersLocked();
        }
    }

    private static void refreshOwnersLocked() {
        List<PluginData> active = new ArrayList<>();
        for (Map.Entry<PluginData, RegionRegistry> entry : REGISTRIES.entrySet()) {
            if (entry.getValue().hasRegions()) {
                active.add(entry.getKey());
            }
        }
        if (active.isEmpty()) {
            if (!ownerSnapshot.isEmpty()) {
                ownerSnapshot = List.of();
            }
            return;
        }
        if (!sameOwners(active)) {
            ownerSnapshot = List.copyOf(active);
        }
    }

    private static boolean sameOwners(List<PluginData> active) {
        if (active.size() != ownerSnapshot.size()) {
            return false;
        }
        for (int index = 0; index < active.size(); index++) {
            if (active.get(index) != ownerSnapshot.get(index)) {
                return false;
            }
        }
        return true;
    }

    private static RegionRegistry stateFor(PluginData owner) {
        synchronized (REGISTRY_LOCK) {
            RegionRegistry registry = REGISTRIES.get(owner);
            if (registry == null) {
                registry = new RegionRegistry(owner);
                REGISTRIES.put(owner, registry);
            }
            return registry;
        }
    }

    private static RegionRegistry state(PluginData owner) {
        synchronized (REGISTRY_LOCK) {
            return REGISTRIES.get(owner);
        }
    }

    private static String currentWorld() {
        String world = Core.gameSaveWorld();
        if (world == null) {
            throw new IllegalStateException("The current world name is unavailable: "
                    + "load a world before querying regions for a player");
        }
        if (world.isBlank()) {
            throw new IllegalStateException("The current world name is blank: "
                    + "load a world before querying regions for a player");
        }
        return world;
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name + " cannot be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " cannot be blank");
        }
        return value;
    }
}
