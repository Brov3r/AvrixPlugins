package com.avrix.api.regions;

import com.avrix.api.database.DatabaseRuntime;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.PluginData;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Mutable region state of one plugin: an in-memory index, saved keys and a serialized write queue.
 *
 * <p>The instance is owned by {@link Regions} and is used by identity. Temporary registrations live
 * only in the index; saved registrations are persisted through {@link RegionStore} and are tracked
 * in a separate key set. A key cannot be temporary and saved at the same time. Database operations
 * are executed one at a time in submission order through a bounded queue and never run while the
 * state lock is held. Tracker changes only enqueue work and are submitted while holding the state
 * lock, so synchronous registrations and removals cannot reorder lifecycle events.</p>
 */
final class RegionRegistry {

    private static final int MAX_PENDING = 64;

    private final PluginData owner;
    private final Object lock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Set<Key> saved = new HashSet<>();
    private final Map<Key, Integer> pendingSaves = new HashMap<>();
    private final ArrayDeque<Queued<?>> queue = new ArrayDeque<>();

    private volatile boolean hasRegions;

    private RegionIndex index = new RegionIndex();
    private CompletableFuture<RegionStore> opening;
    private Queued<?> active;
    private boolean running;

    /**
     * Creates an empty registry for one plugin.
     *
     * @param owner plugin that owns the regions
     * @throws NullPointerException if {@code owner} is null
     */
    RegionRegistry(PluginData owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    /**
     * Registers or replaces a temporary region and returns the region it replaced.
     *
     * @param region region to register
     * @return the previously cached region with the same world and identifier, or {@code null}
     * @throws IllegalStateException if the registry is closed or the key is saved or being saved
     */
    Region register(Region region) {
        Key key = Key.of(region);
        Region before;
        boolean changed;
        boolean ownerChanged;
        synchronized (lock) {
            ensureOpenLocked();
            if (saved.contains(key) || pendingSaves.containsKey(key)) {
                throw new IllegalStateException("Region " + key + " is saved and cannot be temporary");
            }
            before = index.put(region);
            changed = !Objects.equals(before, region);
            ownerChanged = updateHasRegionsLocked();
            if (changed) {
                RegionTracker.changed(owner, before, region, hasRegions);
            }
        }
        if (ownerChanged) {
            Regions.refreshOwners();
        }
        return before;
    }

    /**
     * Removes a temporary region.
     *
     * @param world world that owns the region
     * @param id    identifier of the region
     * @return the removed region, or {@code null} when it was absent or saved
     */
    Region unregister(String world, String id) {
        Key key = new Key(world, id);
        Region before;
        boolean ownerChanged = false;
        synchronized (lock) {
            if (closed.get() || saved.contains(key) || pendingSaves.containsKey(key)) {
                return null;
            }
            before = index.remove(world, id);
            if (before == null) {
                return null;
            }
            ownerChanged = updateHasRegionsLocked();
            RegionTracker.changed(owner, before, null, hasRegions);
        }
        if (ownerChanged) {
            Regions.refreshOwners();
        }
        return before;
    }

    /**
     * Persists a saved region and updates the cache when the write commits.
     *
     * @param region region to persist
     * @return a future completed when the region is cached as saved
     */
    CompletableFuture<Void> save(Region region) {
        Key key = Key.of(region);
        synchronized (lock) {
            if (closed.get()) {
                return CompletableFuture.failedFuture(closedException());
            }
            Region existing = index.get(key.world(), key.id());
            if (existing != null && !saved.contains(key)) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Region " + key + " is temporary and cannot be saved"));
            }
            pendingSaves.merge(key, 1, Integer::sum);
        }
        return enqueue(store -> store.save(region).thenApply(ignored -> applySaved(region, key)),
                () -> releasePendingSave(key));
    }

    /**
     * Removes a saved region from storage and from the cache when the delete commits.
     *
     * @param world world that owns the region
     * @param id    identifier of the region
     * @return a future completed with {@code true} when a stored row was removed
     */
    CompletableFuture<Boolean> remove(String world, String id) {
        Key key = new Key(world, id);
        synchronized (lock) {
            if (closed.get()) {
                return CompletableFuture.failedFuture(closedException());
            }
            Region existing = index.get(world, id);
            if (existing != null && !saved.contains(key) && !pendingSaves.containsKey(key)) {
                return CompletableFuture.completedFuture(false);
            }
        }
        return enqueue(store -> store.remove(world, id)
                .thenApply(removed -> applyRemoved(world, id, key, removed)), null);
    }

    /**
     * Loads every saved region of a world and merges it into the cache.
     *
     * @param world world whose saved regions are restored
     * @return a future completed with the loaded regions
     */
    CompletableFuture<List<Region>> load(String world) {
        return enqueue(store -> store.load(world).thenApply(rows -> applyLoaded(rows)), null);
    }

    /**
     * Returns the cached region with the supplied key.
     *
     * @param world world that owns the region
     * @param id    identifier of the region
     * @return the cached region, or an empty optional when it is absent
     */
    Optional<Region> get(String world, String id) {
        synchronized (lock) {
            return Optional.ofNullable(index.get(world, id));
        }
    }

    /**
     * Returns cached regions that contain a point.
     *
     * @param world world to query
     * @param x     x coordinate
     * @param y     y coordinate
     * @param z     z coordinate
     * @return immutable list of matching regions
     */
    List<Region> at(String world, float x, float y, float z) {
        synchronized (lock) {
            return List.copyOf(index.at(world, x, y, z));
        }
    }

    /**
     * Returns cached regions whose shape overlaps another shape.
     *
     * @param world world to query
     * @param shape shape to test against
     * @return immutable list of matching regions
     */
    List<Region> intersecting(String world, RegionShape shape) {
        synchronized (lock) {
            return List.copyOf(index.intersecting(world, shape));
        }
    }

    /**
     * Returns every cached region of a world.
     *
     * @param world world to query
     * @return immutable list of regions in the world
     */
    List<Region> all(String world) {
        synchronized (lock) {
            return List.copyOf(index.all(world));
        }
    }

    /**
     * Reports whether the cache currently holds at least one region.
     *
     * @return {@code true} when any cached region exists
     */
    boolean hasRegions() {
        return hasRegions;
    }

    /**
     * Detaches the cache, closes the tracker and collects abandoned operation futures without
     * closing the database. The call is idempotent.
     *
     * @return futures of operations that will never run or report a result
     */
    List<CompletableFuture<?>> detach() {
        List<CompletableFuture<?>> abandoned = new ArrayList<>();
        synchronized (lock) {
            if (!closed.compareAndSet(false, true)) {
                return List.of();
            }
            RegionTracker.close(owner);
            for (Queued<?> task : queue) {
                abandoned.add(task.result);
            }
            queue.clear();
            if (active != null) {
                abandoned.add(active.result);
                active = null;
            }
            index = new RegionIndex();
            saved.clear();
            pendingSaves.clear();
            hasRegions = false;
            opening = null;
            running = false;
        }
        return abandoned;
    }

    /**
     * Completes abandoned operation futures exceptionally outside the registry lock.
     * <p>
     * The abandoned list is already capped by the operation queue, so every future is completed on its
     * own short-lived virtual thread. A user callback that blocks one future therefore cannot delay the
     * others and cannot make the closing caller hang.
     *
     * @param abandoned futures returned by {@link #detach()}
     */
    void failDetached(List<CompletableFuture<?>> abandoned) {
        if (abandoned.isEmpty()) {
            return;
        }
        IllegalStateException failure = closedException();
        for (CompletableFuture<?> future : abandoned) {
            Thread.ofVirtual().name("avrix-regions-detached")
                    .start(() -> future.completeExceptionally(failure));
        }
    }

    private Void applySaved(Region region, Key key) {
        Region before;
        boolean ownerChanged;
        synchronized (lock) {
            ensureOpenLocked();
            before = index.put(region);
            saved.add(key);
            ownerChanged = updateHasRegionsLocked();
            if (!Objects.equals(before, region)) {
                RegionTracker.changed(owner, before, region, hasRegions);
            }
        }
        if (ownerChanged) {
            Regions.refreshOwners();
        }
        return null;
    }

    private boolean applyRemoved(String world, String id, Key key, boolean removed) {
        Region before;
        boolean ownerChanged = false;
        synchronized (lock) {
            ensureOpenLocked();
            before = index.get(world, id);
            if (before != null && saved.remove(key)) {
                index.remove(world, id);
                ownerChanged = updateHasRegionsLocked();
                RegionTracker.changed(owner, before, null, hasRegions);
            }
        }
        if (ownerChanged) {
            Regions.refreshOwners();
        }
        return removed;
    }

    private List<Region> applyLoaded(List<Region> rows) {
        List<Region> loaded = rows == null ? List.of() : rows;
        List<Change> changes = new ArrayList<>();
        boolean ownerChanged;
        synchronized (lock) {
            ensureOpenLocked();
            for (Region region : loaded) {
                Key key = Key.of(region);
                Region existing = index.get(key.world(), key.id());
                if (existing != null && !saved.contains(key)) {
                    throw new IllegalStateException("Loaded region " + key
                            + " conflicts with a temporary region");
                }
            }
            for (Region region : loaded) {
                Key key = Key.of(region);
                Region before = index.put(region);
                saved.add(key);
                if (!Objects.equals(before, region)) {
                    changes.add(new Change(before, region));
                }
            }
            ownerChanged = updateHasRegionsLocked();
            for (Change change : changes) {
                RegionTracker.changed(owner, change.before(), change.after(), hasRegions);
            }
        }
        if (ownerChanged) {
            Regions.refreshOwners();
        }
        return List.copyOf(loaded);
    }

    private <T> CompletableFuture<T> enqueue(Function<RegionStore, CompletableFuture<T>> operation,
                                             Runnable afterCompletion) {
        Queued<T> task = new Queued<>(operation);
        if (afterCompletion != null) {
            task.result.whenComplete((value, failure) -> afterCompletion.run());
        }
        IllegalStateException rejection;
        boolean start = false;
        synchronized (lock) {
            if (closed.get()) {
                rejection = closedException();
            } else if (queue.size() >= MAX_PENDING) {
                rejection = new IllegalStateException(
                        "Region operation queue for plugin '" + owner.id() + "' is full");
            } else {
                rejection = null;
                queue.addLast(task);
                if (!running) {
                    running = true;
                    start = true;
                }
            }
        }
        if (rejection != null) {
            task.result.completeExceptionally(rejection);
        } else if (start) {
            drain();
        }
        return task.result.copy();
    }

    private void drain() {
        Queued<?> task;
        synchronized (lock) {
            if (closed.get()) {
                running = false;
                active = null;
                return;
            }
            task = queue.pollFirst();
            if (task == null) {
                running = false;
                active = null;
                return;
            }
            active = task;
        }
        run(task);
    }

    private <T> void run(Queued<T> task) {
        CompletableFuture<RegionStore> open = openStore();
        open.whenComplete((store, openFailure) -> {
            if (openFailure != null) {
                fail(task, openFailure);
                return;
            }
            if (closed.get()) {
                fail(task, closedException());
                return;
            }
            CompletableFuture<T> operation;
            try {
                operation = task.operation.apply(store);
            } catch (VirtualMachineError fatal) {
                throw fatal;
            } catch (Throwable failure) {
                fail(task, failure);
                return;
            }
            if (operation == null) {
                fail(task, new IllegalStateException("A region store operation returned no future"));
                return;
            }
            operation.whenComplete((value, failure) -> {
                if (failure != null) {
                    fail(task, failure);
                } else {
                    complete(task, value);
                }
            });
        });
    }

    private CompletableFuture<RegionStore> openStore() {
        synchronized (lock) {
            if (closed.get()) {
                return CompletableFuture.failedFuture(closedException());
            }
            if (opening != null) {
                return opening;
            }
            CompletableFuture<RegionStore> created = new CompletableFuture<>();
            opening = created;
            try {
                Thread.ofVirtual().name("avrix-regions-open").start(() -> open(created));
            } catch (VirtualMachineError fatal) {
                throw fatal;
            } catch (Throwable failure) {
                if (opening == created) {
                    opening = null;
                }
                created.completeExceptionally(failure);
            }
            return created;
        }
    }

    private void open(CompletableFuture<RegionStore> target) {
        try {
            if (closed.get()) {
                failOpen(target, closedException());
                return;
            }
            SqliteDatabase database = DatabaseRuntime.openStorage(owner, closed);
            if (closed.get()) {
                failOpen(target, closedException());
                return;
            }
            RegionStore store = new RegionStore(database);
            if (closed.get()) {
                failOpen(target, closedException());
                return;
            }
            target.complete(store);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            failOpen(target, failure);
        }
    }

    private void failOpen(CompletableFuture<RegionStore> target, Throwable failure) {
        synchronized (lock) {
            if (opening == target) {
                opening = null;
            }
        }
        target.completeExceptionally(failure);
    }

    private <T> void complete(Queued<T> task, T value) {
        try {
            task.result.complete(value);
        } finally {
            finish(task);
        }
    }

    private void fail(Queued<?> task, Throwable failure) {
        try {
            task.result.completeExceptionally(unwrap(failure));
        } finally {
            finish(task);
        }
    }

    private void finish(Queued<?> task) {
        synchronized (lock) {
            if (active == task) {
                active = null;
            }
        }
        drain();
    }

    private void releasePendingSave(Key key) {
        synchronized (lock) {
            Integer count = pendingSaves.get(key);
            if (count == null) {
                return;
            }
            if (count <= 1) {
                pendingSaves.remove(key);
            } else {
                pendingSaves.put(key, count - 1);
            }
        }
    }

    private boolean updateHasRegionsLocked() {
        boolean current = !index.isEmpty();
        if (current == hasRegions) {
            return false;
        }
        hasRegions = current;
        return true;
    }

    private void ensureOpenLocked() {
        if (closed.get()) {
            throw closedException();
        }
    }

    private IllegalStateException closedException() {
        return new IllegalStateException("Regions for plugin '" + owner.id() + "' are closed");
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /**
     * World and identifier that form the region key.
     *
     * @param world world identifier
     * @param id    region identifier inside the world
     */
    private record Key(String world, String id) {

        private static Key of(Region region) {
            return new Key(region.world(), region.id());
        }
    }

    /**
     * Region change reported to the tracker.
     *
     * @param before cached region before the change, or {@code null}
     * @param after  cached region after the change, or {@code null}
     */
    private record Change(Region before, Region after) {
    }

    /**
     * One queued store operation with the future that reports its completion.
     *
     * @param <T> result type of the operation
     */
    private static final class Queued<T> {

        private final Function<RegionStore, CompletableFuture<T>> operation;
        private final CompletableFuture<T> result = new CompletableFuture<>();

        private Queued(Function<RegionStore, CompletableFuture<T>> operation) {
            this.operation = operation;
        }
    }
}
