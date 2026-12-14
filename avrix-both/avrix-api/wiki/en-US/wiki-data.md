[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Data API

# 🧩 Data API

`Data` (Avrix API `1.7.0+`, Avrix Loader `2.7.0+`) provides asynchronous, cached access to typed
key/value records per plugin. Each plugin gets an `avrix-storage.db` database inside its data directory.
Loading is explicit and asynchronous; synchronous getters only return records that are already in memory
and never perform I/O. Use [Database API](wiki-database.md) for direct SQL tables and
[Scheduler](wiki-scheduler.md) to hand results back to the game thread.

---

### 🚀 Quick start: load once, then use the cache

Call a `load*Async` method from the game thread, keep the returned `PersistentData` handle, and mutate it.
The future completes after the record is in the in-memory cache. Later synchronous getters return the same
handle without opening the database or reading SQLite.

```java
package com.example.visits;

import com.avrix.api.data.Data;
import com.avrix.api.data.DataKey;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import zombie.characters.IsoPlayer;

public final class VisitTracker {
    private static final Logger LOGGER = LoggerFactory.getLogger(VisitTracker.class);
    private static final DataKey<Long> LAST_SEEN = DataKey.of("lastSeen", Long.class);

    private final PluginData plugin;

    public VisitTracker(PluginData plugin) {
        this.plugin = plugin;
    }

    public void recordVisit(IsoPlayer player) {
        String username = player.getUsername();
        Data.loadPlayerAsync(plugin, username) // world and exact username captured here
                .thenAccept(data -> {
                    long total = data.increment("visits", 1L);
                    data.set(LAST_SEEN, System.currentTimeMillis());
                    Scheduler.get().runNextTick(this,
                            () -> LOGGER.info("Visit #{} for {}", total, username));
                })
                .exceptionally(failure -> {
                    LOGGER.warn("Could not load visits for {}", username, failure);
                    return null;
                });
    }
}
```

Callbacks may run on the data worker. `PersistentData` is thread-safe, but game objects are not; do
gameplay work only through `Scheduler.get().runNextTick(...)` or `runNextFrame(...)`. Never call `get()` or
`join()` in a callback or on the game/render thread. Update counters with `increment`; a read-plus-set
sequence loses concurrent updates.

### 🔑 Records and keys

`Data` captures the current world with `Core.gameSaveWorld()` on the calling thread. Use `load*Async` on the
game thread while the world and player are live; do not start the load later from a worker after a world
switch. A missing, blank or newline-containing world name throws `IllegalStateException` before a store is
created. Player usernames are exact and case-sensitive.

| Scope | Load / cached getter | Record key |
|:------|:---------------------|:-----------|
| Server | `loadServerAsync(plugin)` / `server(plugin)` | One record per plugin |
| World | `loadWorldAsync(plugin)` / `world(plugin)` | Current world name |
| Player | `loadPlayerAsync(plugin, player)` or `loadPlayerAsync(plugin, username)` / `player(plugin, player)` | World + exact username |
| Account | `loadAccountAsync(plugin, account)` / `account(plugin, account)` | Same player record as the account username; Steam and online IDs are not used |
| Faction | `loadFactionAsync(plugin, faction)` / `faction(plugin, faction)` | World + faction name |
| Custom | `loadCustomAsync(plugin, scope, id)` / `custom(plugin, scope, id)` | Plugin-namespaced custom scope + id |

World switching does not move data: the server record is global per plugin, while world, player, account
and faction records belong to the captured world. Faction names can be reused; a new faction with the same
name in the same world reads the existing record. Nothing is wiped automatically on load, world change,
faction recreation or shutdown. Use `remove(...)` or `clear()` when a reset is intended.

Custom scopes are namespaced by plugin identifier. Two plugins can use the same `scope` and `id` without
collision; within one plugin the supplied `scope` and `id` are kept exactly as given. Custom records are not
tied to the world automatically; include the world in the scope or id when the data is world-specific.

### 🧠 Values and typed keys

Supported values are `String`, `Boolean`, `Integer`, `Long`, `Float`, `Double` and `UUID`. Floats and
doubles must be finite. Primitives, collections, maps and Java serialization are not supported. Use wrapper
classes in `DataKey`.

`DataKey.of(name, type)` validates the name (non-blank, at most 256 characters) and the value type.
`get(key, fallback)` returns the fallback when the key is absent or the stored value is incompatible.
There is no numeric widening, narrowing or string conversion. The convenience getters (`getInt`,
`getLong`, `getDouble`, `getFloat`, `getBoolean`, `getString`, `getUuid`) use the same fallback rule.

```java
DataKey<UUID> OWNER = DataKey.of("owner", UUID.class);
UUID owner = data.get(OWNER, null);       // null when missing or not a UUID
data.set(OWNER, UUID.randomUUID());
boolean hasOwner = data.has("owner");
```

`set` validates the value and updates memory; it does not write SQLite. `setAsync` stores and then requests
a flush. `remove` and `clear` mark deletions in memory for the next flush.

### 💾 Writes, counters and durability

`set`, `remove`, `clear`, `increment` and `decrement` are in-memory operations that mark the record dirty.
They become durable only after a successful flush. Use `PersistentData.flushAsync()` or
`Data.flushAsync(plugin)` and await the returned future where blocking is allowed.

Counters have two modes:

- `increment(key, delta)` returns the new value immediately; the value is not yet confirmed on disk.
- `incrementAsync(key, delta)` increments and flushes, completing with the confirmed value.

The same applies to `setAsync`: its future completes after the change is flushed. A failed flush keeps the
dirty state in memory. Retry `flushAsync`; do **not** call `increment` again as a retry, because the store
writes the absolute in-memory value and a later flush will not apply the delta twice. A flush failure and a
retry therefore do not double-count an increment. Values are still lost if the process exits before a
successful flush.

```java
Data.loadCustomAsync(plugin, "rewards", "daily")
        .thenCompose(data -> data.incrementAsync("claims", 1L))
        .thenAccept(confirmed -> Scheduler.get().runNextTick(this,
                () -> LOGGER.info("Confirmed claims: {}", confirmed)))
        .exceptionally(failure -> {
            LOGGER.warn("Claim counter not confirmed; retry Data.flushAsync later", failure);
            return null;
        });
```

### ⚙️ Lifecycle, flushing and the storage file

`Data` lazily opens `avrix-storage.db` through `Databases.open(plugin, "avrix-storage")` on a virtual
thread. The open is single-flight per plugin. A failed lazy open is discarded, and the next load retries with
a fresh store.

The shared lifecycle listener is installed on first use and removed after the last store closes or fails.
It flushes:

- all stores when a native server save starts (`SERVER_SAVE_PHASE` `STARTED`);
- only stores that opted into player data on player disconnect;
- all stores on `SERVER_STOPPING`;
- all stores periodically through the shared `Scheduler` while at least one store is active (30 seconds
  by default).

On player connect, `Data` preloads the connecting player's record for stores that already loaded player or
account data (`Data.loadPlayerAsync` or `Data.loadAccountAsync`). The world and exact username are captured
at connect time. Other stores do not preload.

`Data.closeAsync(plugin)` stops new data work and flushes the store; it does not close the database handle.
A normal flush failure is surfaced through the returned future and is not retried. Closing retries only
`QUEUE_FULL` failures, for at most two seconds; any other failure is reported immediately.
`Data.shutdown()` is the Avrix API shutdown path and must not be called by plugins. When the plugin stops,
stop its producers (commands, events, scheduled tasks), then call `Databases.closeAll(plugin)`.
`Databases.closeAll` recognizes `avrix-storage.db`, flushes data before closing the handle and waits a bounded
time (two seconds) for releases.

```java
@Override
public void onShutdown() {
    // Stop producers first: unregister commands/events and cancel scheduled tasks.
    Databases.closeAll(plugin);
}
```

The same `avrix-storage.db` is shared by `Data`, the persistent scheduler and saved regions. Do not open it
with direct SQL, create a second writer for it, or close it separately while `Data` is using it. Use the
public `Data` API; the internal table and schema are not a stable direct-access contract.

### 📦 Cache limits and eviction

The in-memory cache holds at most 4096 records per plugin, counting loaded records and loads that are still
in progress, including player and account records. When full, the least recently used clean record is
evicted; its `PersistentData` handle becomes invalid and later access throws `IllegalStateException`. Load
the record again to get a fresh handle and reload it from SQLite. Dirty records and records that are still
loading are not evicted, so flush before the cache reaches the limit; if every cached record is dirty or
loading, the new load fails with `IllegalStateException`.

A single record can hold up to 100,000 dirty keys. `set`, `remove`, `clear` and counter changes count towards
the limit; exceeding it throws `IllegalStateException`. Flush regularly for records with many keys.

### 🧾 Errors and rules

- The synchronous getters (`server`, `world`, `player`, `account`, `faction`, `custom`) are cache-only. They
  throw `IllegalStateException` when the store is cold, still opening, closed or the record is not cached.
  They never open a database or query SQLite.
- Always load asynchronously first and wait for the future (or use its callback) before calling a getter.
  `Data.load*` validates arguments and the world before creating a store; database and load failures complete
  the returned future exceptionally.
- Do not access a `PersistentData` handle after cache eviction; reload through `Data` instead.
- Do not block the game or render thread. Use `Scheduler` for game-thread work and keep callbacks short.
- Do not call `Data.shutdown()`; it is the global API lifecycle fallback.
- Await `Data.flushAsync(plugin)` or `PersistentData.flushAsync()` when you need a durability checkpoint.
  The automatic lifecycle flushes are best-effort checkpoints, not a replacement for an explicit await.

### 🧭 Method reference

| Method | Returns | Description |
|:-------|:--------|:------------|
| `Data.loadCustomAsync(plugin, scope, id)` | `CompletableFuture<PersistentData>` | Loads a plugin-namespaced custom record. |
| `Data.loadServerAsync(plugin)` | `CompletableFuture<PersistentData>` | Loads the plugin-wide server record. |
| `Data.loadWorldAsync(plugin)` | `CompletableFuture<PersistentData>` | Loads the current world's record. |
| `Data.loadPlayerAsync(plugin, player)` / `(plugin, username)` | `CompletableFuture<PersistentData>` | Loads the world + exact-username player record. |
| `Data.loadAccountAsync(plugin, account)` | `CompletableFuture<PersistentData>` | Loads the player record linked by account username. |
| `Data.loadFactionAsync(plugin, faction)` | `CompletableFuture<PersistentData>` | Loads the world + faction-name record. |
| `Data.server(plugin)` / `world(plugin)` / `player(plugin, player)` / `account(plugin, account)` / `faction(plugin, faction)` / `custom(plugin, scope, id)` | `PersistentData` | Cache-only getters; throw `IllegalStateException` when cold. |
| `Data.flushAsync(plugin)` | `CompletableFuture<Void>` | Flushes all pending changes of the plugin's store. |
| `Data.closeAsync(plugin)` | `CompletableFuture<Void>` | Stops new work and flushes; does not close the database. |
| `PersistentData.set` / `set(DataKey, value)` | `void` | Writes in memory and marks the key dirty. |
| `PersistentData.get` / `getInt` / `getLong` / `getDouble` / `getFloat` / `getBoolean` / `getString` / `getUuid` | value | Reads memory, returning the fallback when absent or incompatible. |
| `PersistentData.has` / `keys` / `remove` / `clear` | various | Inspects or marks keys for deletion. |
| `PersistentData.increment` / `decrement` | `long` | Updates a counter in memory and returns the new value. |
| `PersistentData.incrementAsync` | `CompletableFuture<Long>` | Updates a counter and completes with the confirmed value after a flush. |
| `PersistentData.setAsync` | `CompletableFuture<Void>` | Stores a value and completes after the flush. |
| `PersistentData.flushAsync` | `CompletableFuture<Void>` | Flushes pending changes; retry on failure. |
