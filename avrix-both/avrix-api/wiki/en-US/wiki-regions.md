[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Regions

# 🗺️ Regions

`Regions` (Avrix API `1.7.0+`, Avrix Loader `2.7.0+`) keeps world-scoped areas in memory and, when asked,
in the plugin's `avrix-storage.db`. A `Region` is immutable: a world name, an id, a shape, a priority and
typed data. Queries are synchronous and cache-only; saving and loading are explicit and asynchronous.
Regions never block movement and never check permissions.

---

### 🚀 Quick start: define, save and query

```java
package com.example.zones;

import com.avrix.api.regions.Cuboid;
import com.avrix.api.regions.Region;
import com.avrix.api.regions.Regions;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

public final class SafeZones {
    private static final Logger LOGGER = LoggerFactory.getLogger(SafeZones.class);

    private final PluginData plugin;
    private final String world;

    public SafeZones(PluginData plugin, String world) {
        this.plugin = plugin;
        this.world = world;
    }

    public void install() {
        Region spawn = new Region(
                world,
                "spawn-safe",
                new Cuboid(1000f, 1000f, 0f, 1100f, 1100f, 3f),
                10,
                Map.of());
        Regions.saveAsync(plugin, spawn) // durable; cached after the write
                .exceptionally(failure -> {
                    LOGGER.warn("Could not save region {}", spawn.id(), failure);
                    return null;
                });
    }

    public boolean isInsideSpawn(float x, float y, float z) {
        return Regions.get(plugin, world, "spawn-safe")
                .map(region -> region.contains(x, y, z))
                .orElse(false);
    }
}
```

`saveAsync` persists the region and caches it when the write completes; use `Regions.register` instead for
a temporary zone that should disappear on restart. A key cannot be temporary and saved at the same time.
On a later start the cache is empty until `Regions.loadAsync(plugin, world)` restores the saved records for
that world.

`world` is the value of `Core.gameSaveWorld()`, read on the game thread while a world is active. It is the
save name, not the map name: `Muldraugh, KY` is a map and is not a substitute. Capture it once
(`String world = Core.gameSaveWorld();`) and pass it into your classes; never read `Core` from a database
callback. Save names can be reused after a wipe, so a new save with the same name sees the old saved
regions when you call `loadAsync`.

### 📐 The Region model

Create a region with a world, an id, a shape, a priority and an optional data map. The four-argument
constructor uses an empty map:

```java
Region spawn = new Region(world, "spawn-safe", box, 10); // world captured above
```

World and id must be non-blank. Shape bounds must be finite and ordered, and data keys and values follow
the same rules as the Data API; the data map is copied into an unmodifiable map.

The world and id inside the `Region` are the lookup key together with the owning plugin. Regions with the
same world and id are replaced on upsert; different ids are independent. `priority` is an ordering weight:
queries return higher priorities first, and ties are broken by `id`. The record accessors are `world()`,
`id()`, `shape()`, `priority()` and `data()`.

`withData` returns a new instance and leaves the original unchanged; it requires a value of the key's type.
`get` returns the fallback when the key is missing or the stored value has an incompatible type, with no
numeric conversion:

```java
private static final DataKey<String> LABEL = DataKey.of("label", String.class);

Region labelled = spawn.withData(LABEL, "Spawn safe zone");
String label = labelled.get(LABEL, "unnamed");
```

Use the [Data API](wiki-data.md#-values-and-typed-keys) value types (`String`, `Boolean`, `Integer`, `Long`,
`Float`, `Double`, `UUID`) for anything you intend to save, so the region can be restored later. `withData`
only changes the object in memory; register or save the returned instance to publish the change.

### 🧱 Shapes

Shapes implement `RegionShape`, which has `contains(x, y, z)` and `intersects(other)`. All coordinates and
sizes are floats.

| Shape | Constructor | Area |
|:------|:------------|:-----|
| `Cuboid` | `new Cuboid(minX, minY, minZ, maxX, maxY, maxZ)` | Axis-aligned box. |
| `Cylinder` | `new Cylinder(centerX, centerY, radius, minZ, maxZ)` | Vertical cylinder centered on `(centerX, centerY)`. |
| `Polygon` | `new Polygon(points, minZ, maxZ)` | 2D outline of `Point(x, y)` vertices, extruded between the z bounds. |

```java
RegionShape box = new Cuboid(100f, 100f, 0f, 200f, 200f, 4f);
RegionShape well = new Cylinder(150f, 150f, 25f, 0f, 3f);
RegionShape yard = new Polygon(List.of(
        new Point(0f, 0f), new Point(80f, 0f), new Point(40f, 60f)), 0f, 2f);
```

`contains` is inclusive: a point on a face, rim or polygon edge is inside. `intersects` is inclusive as
well: two shapes intersect when their z ranges overlap and their horizontal cross-sections overlap or touch.
`Region.contains(x, y, z)` delegates to its shape. `Cuboid` bounds must be finite and ordered, a `Cylinder`
radius must be positive, and a `Polygon` needs 3 to 1024 distinct vertices forming a simple, non-zero area.

### 💾 Temporary and saved regions

| Call | Cache | Disk | Use |
|:-----|:------|:-----|:----|
| `Regions.register(owner, region)` | Temporary upsert | No | Runtime zones that should disappear on restart; a saved key is rejected. |
| `Regions.unregister(owner, world, id)` | Removes temporary | No | Drops a temporary registration; returns whether one was cached. |
| `Regions.saveAsync(owner, region)` | Saved upsert | Yes | Durable zones, including edits to an already saved region; a temporary key is rejected. |
| `Regions.removeAsync(owner, world, id)` | Removes saved copy | Yes | Deletes a saved record; completes with `false` if it did not exist. |
| `Regions.loadAsync(owner, world)` | Restores saved | Read | Explicit restore of the world's saved regions after start. |

`unregister` never deletes a saved record, and `removeAsync` never removes a temporary registration. A key
cannot be temporary and saved at the same time: `register` throws `IllegalStateException` for a saved or
saving key, `saveAsync` completes exceptionally for a temporary key, and `loadAsync` fails when a saved
record conflicts with a temporary region. `loadAsync` merges the world's saved records into the cache and
leaves unrelated temporary regions in place.

Saving and loading are asynchronous, and a callback may run on a database worker rather than on the game
thread. Do not touch game objects in a callback; use `Scheduler.get().runNextTick(...)` to return to the
game thread. Never call `get()` or `join()` on the game thread. A failure completes the future exceptionally:

```java
Regions.loadAsync(plugin, world)
        .thenAccept(restored -> LOGGER.info("Restored {} regions", restored.size()))
        .exceptionally(failure -> {
            LOGGER.warn("Could not load regions", failure);
            return null;
        });
```

Call `loadAsync` only when the world is available. Load each world separately; regions saved for another
world are not restored by that call.

### 🔎 Query the cache

These static methods read memory only. They never open SQLite and return empty results for worlds or ids
that are not registered, saved or loaded:

| Method | Returns | Matches |
|:-------|:--------|:--------|
| `Regions.get(owner, world, id)` | `Optional<Region>` | One region by world and id. |
| `Regions.at(owner, world, x, y, z)` | `List<Region>` | Regions whose shape contains the point. |
| `Regions.at(owner, player)` | `List<Region>` | Regions containing the player; world comes from `Core.gameSaveWorld()`. |
| `Regions.intersecting(owner, world, shape)` | `List<Region>` | Regions whose shape intersects the given shape. |
| `Regions.all(owner, world)` | `List<Region>` | Every cached region in the world, higher priority first, then by id. |

`at(owner, player)` must be called on the game thread, while the player and world are live. Every
list-returning query uses the same order: descending priority, then id. Queries never block and never
perform I/O.

### 🔔 Events

Subscribe through `EventManager` with the constants from `AvrixEvents`:

| Event | Handler arguments |
|:------|:------------------|
| `AvrixEvents.REGION_CREATED` | `(PluginData owner, Region region)` |
| `AvrixEvents.REGION_CHANGED` | `(PluginData owner, Region before, Region after)` |
| `AvrixEvents.REGION_REMOVED` | `(PluginData owner, Region region)` |
| `AvrixEvents.REGION_ENTER` | `(PluginData owner, Region region, IsoPlayer player)` |
| `AvrixEvents.REGION_LEAVE` | `(PluginData owner, Region region, IsoPlayer player)` |

Region tracking runs in a task that repeats about every 100 ms on a game tick. Changes made through the
region calls are queued, and one of the tracker's next passes publishes them on a game tick, on the game
thread. That is not guaranteed to be the very next game tick, and the pass may run while the call that
queued the change is still executing, so do not assume the event arrives after that call returns. `created`
and `removed` carry an immutable snapshot; `changed` carries the previous and the new snapshot. By the time
a handler runs, the cache may have changed again.

`REGION_CREATED` fires when `register`, `saveAsync` or `loadAsync` adds a region; `REGION_CHANGED` fires when
a different definition replaces it (an identical replacement is ignored); `REGION_REMOVED` fires on
`unregister` or `removeAsync`. Restoring saved regions with `loadAsync` also reports created or changed
notifications.

Enter and leave are detected by sampling each online player's server position about every 100 ms while an
enter or leave listener is registered. A crossing that starts and ends between two samples, such as a
teleport or a very fast pass, can produce no event. Updating a region definition does not make players who
are still inside leave and re-enter. Treat these notifications as hints, not as an audit trail or a
complete movement log. They cannot be cancelled and do not influence the game.

Every listener receives events for every plugin, so compare the event owner with your stored `plugin` and
ignore what is not yours:

```java
@SubscribeEvent(AvrixEvents.REGION_ENTER)
private void onRegionEnter(PluginData owner, Region region, IsoPlayer player) {
    if (owner != this.plugin) {
        return; // region owned by another plugin
    }
    LOGGER.info("{} entered {}", player.getUsername(), region.id());
}

@SubscribeEvent(AvrixEvents.REGION_CHANGED)
private void onRegionChanged(PluginData owner, Region before, Region after) {
    if (owner != this.plugin) {
        return;
    }
    LOGGER.info("Region {} priority {} -> {}", after.id(), before.priority(), after.priority());
}
```

Register the listener with `EventManager.register(plugin, this)` and remove it with
`EventManager.unregisterAll(plugin)`; see [Game events](wiki-events.md). Handlers already run on the game
thread, so keep them short. Move blocking work to a separate worker and return results with
`Scheduler.get().runNextTick(...)`; see [Scheduler](wiki-scheduler.md) for game-thread scheduling.

### 🛑 Lifecycle and shutdown

Saved regions share `avrix-storage.db` with `Data` and the persistent scheduler. Do not open that file with
direct SQL or close it on your own. On shutdown, stop your producers and unregister listeners;
`Databases.closeAll(plugin)` also detaches the plugin's region cache, so a separate `Regions.closeAll` is
redundant here:

```java
@Override
public void onShutdown() {
    EventManager.unregisterAll(plugin);
    Databases.closeAll(plugin); // also detaches the region cache
}
```

`Databases.closeAll(plugin)` drops cached regions, queued notifications and enter/leave tracking, then
closes the handles. `Regions.closeAll(plugin)` only detaches the same in-memory state and is useful when you
want that without closing databases. Neither call deletes saved records. Abandoned queued or active work
completes exceptionally: each future fails independently on its own thread, so one blocked callback delays
neither the others nor the closing caller. Queued notifications are dropped for good: a change queued before
the close is never published, even when the same `PluginData` registers regions again. Detaching does not stop
SQL that has already started, so an in-flight write can still commit and a failed future is not proof that
nothing was written. Let pending `saveAsync` calls finish before closing.

### 🧾 Rules

- **Owner isolation.** Regions belong to the plugin passed as `owner`. Every call includes it, and events
  expose it; ignore events whose owner is not yours.
- **No permissions.** `Regions` never checks roles or permissions and never refuses a lookup. Enforce access
  in your own commands and listeners; see [Roles and permissions](wiki-permissions.md).
- **No blocking.** Regions do not stop movement, damage or building, and listeners cannot veto anything.
  Implement restrictions in your own game event handlers.
- **Cache only.** Lookups see what was registered, saved or loaded in this process. After a restart, call
  `loadAsync` for each world you need before relying on saved regions.
- **Save world.** Read `Core.gameSaveWorld()` on the game thread while the world is active and pass it on; it
  is a save name, not a map name, and it can be reused after a wipe.
- **No blocking calls.** Do not wait on `saveAsync`, `removeAsync` or `loadAsync` from the game thread; use
  callbacks or `thenAccept`, and use the [Scheduler](wiki-scheduler.md) to return results to the game thread.
- **No direct storage access.** Use the public API; the table layout behind `avrix-storage.db` is not a
  stable contract.
