[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Game Events

## 🏃 Game Events

### 👋 Log Player Joins on the Server

Use `JoinLogPlugin` as your plugin's entry point. In `onInitialize`, pass `PluginData` as the first argument
to `register` so it owns the subscriptions. Pass the same object to `unregisterAll` in `onShutdown` to remove
all subscriptions for that owner.

```java
package com.example.plugin;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

public final class JoinLogPlugin implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(JoinLogPlugin.class);
    private PluginData owner;

    @Override
    public void onInitialize(PluginData pluginData) {
        owner = pluginData;
        EventManager.register(owner, this);
    }

    @Override
    public void onShutdown() {
        EventManager.unregisterAll(owner);
    }

    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    private void onPlayerConnected(IsoPlayer player) {
        LOGGER.info("Player {} joined the world", player.getUsername());
    }
}
```

When `Alice` enters the world on the dedicated server, the log shows `Player Alice joined the world`.
If you do not need a shared owner, use `register(listener)` and
`unregister(listener)` with the same listener instance.

---

### 🔌 Track a session or explain why it ended

On a dedicated server, one UDP connection can carry several local players. Keep per-player state separate from
connection state:

- **Per player:** start tracking at `Avrix_PlayerConnected`, when the character is in the world. Remove that
  character's state at `Avrix_PlayerDisconnect` (`IsoPlayer`, `IConnection`), before the game removes it.
- **Per connection:** `Avrix_ClientConnect` (`UdpConnection`, `ServerWorldDatabase.LogonResult`) fires once a server
  slot has been assigned, before the character joins the world. Release connection-wide state at
  `Avrix_ClientDisconnect` (`UdpConnection`, `String reason`), before connection cleanup.

For an admin log or a dashboard, subscribe where the decision is made:

| What you want to count | Event and context |
|:-----------------------|:------------------|
| An administrative kick | `Avrix_PlayerKicked` → `PlayerKickedEvent`. Record `targetUsername()` as the selected target and use `affectedSlots()` to see who shares the connection. For example, kicking Alice may also disconnect Bob on the same connection. Count one kick and let the disconnect events handle cleanup. |
| An early refusal | `Avrix_ConnectionRejected` → `ConnectionRejectedEvent`. Group known admission failures, such as a full or closed server, by `reason()` and `scope()`. `LOCAL_SLOT` can mean a temporary ban blocked a second local player while the primary player stayed online. Some low-level failures never reach the observed admission paths. |
| The server closing an admitted connection | `Avrix_ServerDisconnectRequested` → `ServerDisconnectRequestedEvent`. The observed server-close path reports `SERVER_CLOSED` and the affected slots. Use this decision for audit; use `Avrix_ClientDisconnect` for cleanup. |

These three records are in `com.avrix.api.network`. They describe a refusal or disconnect request without
confirming that a connection was cleaned up. A ban that kicks an online player can also produce `Avrix_PlayerKicked`;
the record does not say which command or action caused the kick. Requests observed off the server thread are
queued for delivery there. For client-side status use the native connection events below; for wire-level diagnostics
see [Inspect native packets](wiki-network.md#-inspect-native-packets).

### 🔎 Observe chat, PvP deaths, inventory, and engines

**Count routed chat without collecting conversation text.** Use `Avrix_ChatMessageRouted` with
`com.avrix.api.chat.ChatMessageRouted` and group by `source()` and `channel()`. The server has run its routing code;
client receipt is unknown. A player's `author()` and `text()` are only available for `general`, `say`, and `shout`;
restricted channels such as whispers and faction chat provide neither. Server announcements have their own source.
For a metadata-only listener and the routes it covers, see [commands and routed chat](wiki-commands.md#watch-chat).

**Record who the game attributed a death to.** For a PvP log on the server, or attribution in single-player, use
`Avrix_PlayerDeathAttributed`. Its second argument can be `null` or a non-player character. Skip self-attribution
and animals for this log. Use `OnPlayerDeath` for a local death screen or `OnCharacterDeath` for a general death
reaction; using both notifications for the same counter can count a death twice. Attribution alone says nothing
about who dealt the most damage or whether a kill should earn a reward.

Add these methods to a registered listener with an SLF4J `LOGGER`, importing `zombie.characters.IsoPlayer`,
`zombie.characters.IsoGameCharacter`, `zombie.characters.animals.IsoAnimal`, and
`com.avrix.api.events.ItemTransferEvent`:

```java
@SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
private void onDeathAttributed(IsoPlayer victim, IsoGameCharacter killer) {
    if (killer instanceof IsoPlayer attacker && attacker != victim && !(attacker instanceof IsoAnimal)) {
        LOGGER.info("PvP death: victim={}, attributedTo={}", victim.getUsername(), attacker.getUsername());
    }
}

@SubscribeEvent(AvrixEvents.ITEM_TRANSFERRED)
private void onItemTransferred(ItemTransferEvent transfer) {
    LOGGER.debug("Item {} moved by {}: {} -> {}", transfer.itemId(), transfer.player().getUsername(),
            transfer.source().type(), transfer.destination().type());
}
```

**Audit a completed item move.** `Avrix_ItemTransferred` checks the result of an ordinary Java inventory
transaction on the server: the item left its source and ended up at its destination. Use the two endpoints to
distinguish a pickup from a move between containers. A floor endpoint can have a square and no container; both
references, when present, are live game objects. Copy the values you need before handing work to another thread.
Use `OnProcessTransaction` to react to the relevant Lua transaction; Lua-handled moves and direct inventory edits
are outside the scope of `Avrix_ItemTransferred`.

**Count actual engine starts.** Subscribe to `Avrix_VehicleEngineStateChanged` with `BaseVehicle`,
`BaseVehicle.engineStateTypes previous`, `BaseVehicle.engineStateTypes current`, and
`VehicleEngineStateChangeReason` (vehicle types are in `zombie.vehicles`). Count transitions into `Running` rather
than attempts in `Starting`. The reason can be `null`, so use the states to detect the transition itself. This runs
on the server and in single-player; it does not report engine state updates received by a multiplayer client.

<a name="group-changes"></a>

### 🏘️ Refresh a map or roster after a group changes

On a dedicated server, `Avrix_SafehouseChanged` passes one `SafehouseChange` and `Avrix_FactionChanged` passes
one `FactionChange` (both in `com.avrix.api.events`). The handlers run on the next game tick. Use the immutable
snapshots captured at the change: the live group may have changed again by the time the handler runs.

On creation `previous()` is `null`; on removal `current()` is `null`, including a safehouse expiring from inactivity
(`EXPIRED`). Updates carry both snapshots. `actor()` is the initiating username when known and `null` otherwise;
the owner in the snapshot is a separate field. `members()` excludes the owner. The events cover observed game and
utility operations that change registry state; they are neither an initial roster nor confirmation of a disk save.

For example, update a map index by safehouse ID and log faction renames with the initiator if known. Add the
following to a registered listener with an SLF4J `LOGGER` and import `SafehouseChange`, `FactionChange`,
`java.util.Map`, and `java.util.HashMap`. If the map needs to include existing safehouses, seed it from the
registry on the game thread before relying on changes.

```java
private final Map<Integer, SafehouseChange.Snapshot> mapSafehouses = new HashMap<>();

@SubscribeEvent(AvrixEvents.SAFEHOUSE_CHANGED)
private void onSafehouseChanged(SafehouseChange change) {
    if (change.current() == null) {
        mapSafehouses.remove(change.previous().onlineId());
    } else {
        mapSafehouses.put(change.current().onlineId(), change.current());
    }
}

@SubscribeEvent(AvrixEvents.FACTION_CHANGED)
private void onFactionChanged(FactionChange change) {
    var before = change.previous();
    var after = change.current();
    if (before != null && after != null && !before.name().equals(after.name())) {
        LOGGER.info("Faction renamed: {} -> {} (by {})", before.name(), after.name(),
                change.actor() == null ? "unknown" : change.actor());
    }
}
```

See [safehouse and faction management](wiki-utils.md#manage-groups) for making changes and checking ownership.

### 💾 Measure server saves and prepare for shutdown

- **Measure save time on the server.** `Avrix_ServerSavePhase` sends `ServerSavePhaseEvent` from
  `com.avrix.api.events`. `STARTED` has zero elapsed time; `RETURNED` carries `elapsedNanos()` and only arrives
  after a normal return. Separate regular saves (`shutdown() == false`, for example autosave or `/save`) from the
  final save (`true`); the flag does not distinguish an autosave from `/save`. If the save call throws, there
  is no `RETURNED`. A normal return measures the call; individual writes may still have failed or be pending.
  For a client pause indicator, use `OnServerStartSaving` and `OnServerFinishSaving`. Those cover only saves that
  pause multiplayer clients.
- **Stop accepting new work before the final save.** `Avrix_ServerStopping` takes no arguments. A normal `/quit`
  publishes once on the server thread just before JVM shutdown begins. If that path is bypassed, the game's shutdown
  hook can publish it before the final save; final save phases also run on that hook. A tick scheduled from either
  callback may never run. Set your plugin's stopping flag or take a small in-memory snapshot in the callback itself.
  The hook can race with plugin `onShutdown`, so keep cleanup safe in either order. Forced process termination may
  skip the notification entirely.
- **Refresh a cache that depends on native server options.** `Avrix_ServerOptionsReloaded` takes no arguments
  and follows a normal return from `/reloadoptions`. Read the specific settings your plugin needs. Initial server
  option loading and plugin YAML reloads use different paths; set up the initial cache separately.

For example, log slow saves alongside their `shutdown()` flag so a slow final save doesn't skew a routine-save
metric. Import `com.avrix.api.events.ServerSavePhaseEvent` and `java.util.concurrent.TimeUnit`:

```java
@SubscribeEvent(AvrixEvents.SERVER_SAVE_PHASE)
private void onSavePhase(ServerSavePhaseEvent save) {
    if (save.phase() == ServerSavePhaseEvent.Phase.RETURNED) {
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(save.elapsedNanos());
        if (elapsedMillis >= 2_000) {
            LOGGER.warn("Slow server save: durationMs={}, shutdown={}", elapsedMillis, save.shutdown());
        }
    }
}
```

### 🔄 Keep plugin state up to date

| Task | Signal to use |
|:-----|:--------------|
| Rebuild a settings cache after a YAML reload | `Avrix_PluginConfigReloaded` gives you the plugin ID and relative file path. Filter on both and reread the loaded config; initialize the cache separately on first load. See [configuration cache example](wiki-config.md#-refreshing-a-plugin-cache). |
| Continue after queued Lua loads | `Avrix_LuaScriptLoadsFinished` gives you the VM generation, environment name, and counts of successful and failed requests. Match your environment and check failures before continuing. See [queued Lua loads](wiki-lua.md#run-java-code-when-queued-loads-finish). |
| Invalidate translated labels | `Avrix_TranslationsUpdated` gives you the active language code after translation tables are updated. Clear cached labels and look them up again when needed. See [caching labels](wiki-localization.md#-caching-labels). |
| Keep a HUD in place when the overlay changes | Use `Avrix_OverlayAvailabilityChanged` to react to overlay availability and generation changes; use `Avrix_OverlayResized` with `Viewport` to update layout. See [the HUD example on the overlay page](wiki-ui.md) for both listener signatures. |
| Refresh access or audit what changed | Use `Avrix_PlayerRoleAssigned` for an online player's role, `Avrix_PermissionGranted` and `Avrix_PermissionRevoked` for direct grants, or `Avrix_RoleDefinitionsChanged` for the registry. Read `PlayerRoleChange`, `PermissionChange`, or `RoleDefinitionsChange` from `PermissionEvents` when the source or persistence matters. See [logging permission changes](wiki-permissions.md#change-log). |
| Record the expiry of a temporary ban or mute | `Avrix_TemporarySanctionExpired` gives you a `TemporarySanctionExpired` from `com.avrix.api.utils` once removal of the expired record is saved. Compare `expiresAt()` and `processedAt()` to distinguish the deadline from cleanup. `targetId()` for an IP ban is an opaque alias. This does not report manual removal or mean a separate sanction has ended. See [temporary bans and mutes](wiki-utils.md#-temporary-bans-and-mutes). |

### 🗺️ React to region changes

On a dedicated server, subscribe with the constants in `AvrixEvents`. All five events pass the owning
`PluginData` first:

| Event | Handler arguments |
|:------|:------------------|
| `AvrixEvents.REGION_CREATED` | `(PluginData owner, Region region)` |
| `AvrixEvents.REGION_CHANGED` | `(PluginData owner, Region before, Region after)` |
| `AvrixEvents.REGION_REMOVED` | `(PluginData owner, Region region)` |
| `AvrixEvents.REGION_ENTER` | `(PluginData owner, Region region, IsoPlayer player)` |
| `AvrixEvents.REGION_LEAVE` | `(PluginData owner, Region region, IsoPlayer player)` |

Every listener receives regions of every plugin, so compare `owner` with your own `PluginData` and ignore what is
not yours. The region tracker runs about every 100 ms on a game tick: queued notifications are published by one
of its next passes, not necessarily the next tick and possibly while the queuing call is still running. Enter
and leave are sampled at the same cadence, so a teleport can produce none. See [regions](wiki-regions.md) for
registration, saving, querying, and the full event rules.

### 🧭 Choose a native event for your game mode

| Use case | String name | Where and when it fires |
|:---------|:------------|:------------------------|
| Client connection status | `OnConnected`, `OnConnectFailed`, `OnDisconnect` | PZ, multiplayer client: `OnConnected` fires before the character enters the world; `OnDisconnect` covers only some exit paths. |
| Client player list | `OnMiniScoreboardUpdate` | PZ, multiplayer client: refresh the list when a player character is added or removed. |
| Player spawn or character creation | `OnCreatePlayer`, `OnNewGame` | PZ: local player spawn, including single-player, and new character creation, respectively. On a dedicated server, `OnNewGame` passes `null` for the grid square and fires before the profile is saved. |
| Death | `OnPlayerDeath`, `OnCharacterDeath` | PZ: `OnPlayerDeath` is for the local player. On a dedicated server, use `OnCharacterDeath` and check for `IsoPlayer` while excluding `IsoAnimal`. |
| Main menu and game HUD | `OnMainMenuEnter`, `OnCreateUI`, `OnGameStart`, `OnPreUIDraw`, `OnPostUIDraw` | PZ, client/single-player: menu entry, HUD initialization, game state entry, and UI drawing. On a multiplayer client, `OnGameStart` fires before the player join request. For [Avrix overlay](wiki-ui.md) widgets, use `AvrixUi.add` or `AvrixUi.run`. |
| Chat window and messages | `OnChatWindowInit`, `OnSetDefaultTab`, `OnAddMessage` | PZ, client: multiplayer chat window initialization, default tab setup, and adding a message to the UI. `OnAddMessage` does not cover incoming messages on the server. |
| Game boot and server startup | `OnGameBoot`, `OnServerStarted` | PZ: `OnGameBoot` fires on both sides; `OnServerStarted` fires on the dedicated server after UDP starts. |
| Ticks and game actions | `OnTick`, `OnTickEvenPaused`, `OnProcessAction`, `OnProcessTransaction` | PZ: the server can skip `OnTick` under `PauseEmpty`; `OnTickEvenPaused` fires before the pause check. Actions and transactions cover specific operations such as building, moving, and rotating objects. |

`DefaultEvents` also includes these native names:

| Name | Arguments and purpose |
|:-----|:----------------------|
| `LogLevelPerk` | `(IsoGameCharacter, PerkFactory.Perk, int level, boolean)` — a level change while loading XP; the last argument is `false` at the confirmed call site. |
| `OnTileObjectAdded` | `(IsoGridSquare, String spriteName)` — the client receives a packet reporting a tile object addition. |
| `OnElectricityChanged` | No arguments — an electricity supply change, including generator state or the world power grid. |
| `OnExitVehicle` | `(IsoGameCharacter)` — for example, a forced exit during teleportation. This event does not cover every vehicle exit. |

---

### ✍️ Names, Arguments, and Listener Order

- **Name.** Pass a string literal (`"OnCreatePlayer"`) or a string constant (`AvrixEvents.PLAYER_CONNECTED`) to
  `@SubscribeEvent`. Case matters. `com.avrix.api.events.AvrixEvents` holds the names with the `Avrix_` prefix.
  `DefaultEvents` is the PZ reference: use `.getName()` in regular Java code, and a compile-time constant in the
  annotation. You can subscribe by name even if a native event is missing from `DefaultEvents`.
- **Arguments.** Use the order in the reference. `Avrix_PlayerConnected` passes an `IsoPlayer` and a `UdpConnection`;
  the example only needs the first argument. For `OnCreatePlayer`, declare `int playerIndex, IsoPlayer player`
  because the index comes first. Extra event arguments are ignored. Missing arguments get `null` for reference
  types or the default value for a primitive. You can receive Lua numbers as Java numeric primitives.
- **Priority.** Keep the default `0` if order does not matter. To write the log after listeners with the default
  priority, set `value = AvrixEvents.PLAYER_CONNECTED, priority = EventManager.PRIORITY_LOW` in the annotation.
  Higher numbers run first; equal priorities run in registration order.
- **Thread.** Avrix forwards native Lua events to Java on the Lua thread, queuing calls from other threads.
  `Avrix_` listeners run synchronously on the thread that publishes the event: the server thread for a player join,
  for example, and the reload caller's thread for plugin config. Declare listeners with `void`. They observe the
  action and cannot cancel it. Keep blocking I/O out of game callbacks: run it on a separate worker and return
  with `Scheduler.get().runNextTick(...)`; see the [scheduler examples](wiki-scheduler.md).

If the log entry is missing, check `EventManager.getSubscriberCount(AvrixEvents.PLAYER_CONNECTED)` after
initialization. If the count is zero, check `getRegisteredEvents()` and the spelling of the name. If the count
is nonzero, make sure the player joins a dedicated server and check the log for listener errors. An ordinary
listener exception is logged and the other listeners keep running. For a native event, use `getKnownGameEvents()`
or `isGameEvent(name)` to check the name. A catalog entry does not guarantee delivery in your game mode.

---

### 📣 Send Your Own Notification

Suppose another Java plugin needs to hear about a join after `JoinLogPlugin` has handled it. Prefix the event name
with your plugin's name, and add this at the end of `onPlayerConnected`:

```java
EventManager.publish("join-log:player_joined", player.getUsername());
```

In the receiving plugin, add a method to a registered listener. `LOGGER` is the SLF4J logger for that class:

```java
@SubscribeEvent("join-log:player_joined")
private void onJoinNotification(String username) {
    LOGGER.info("Received join notification for {}", username);
}
```

`publish` calls Java listeners synchronously on the publishing thread. Java needs no separate registration for the name.

### 🌉 Forward the same notification to Lua

If a server Lua script needs this notification too, register the name with Lua first. Add this method and import
`zombie.Lua.LuaEventManager` in `JoinLogPlugin`. The Java `OnGameBoot` listener runs before the scripts registered
through the [Avrix Lua API](wiki-lua.md) are loaded:

```java
@SubscribeEvent("OnGameBoot")
private void registerLuaEvents() {
    LuaEventManager.AddEvent("join-log:player_joined");
}
```

In a Lua script running on the same side of the game:

```lua
Events["join-log:player_joined"].Add(function(username)
    print("Player joined: " .. username)
end)
```

To send to Java and Lua, make **one** call in `onPlayerConnected`:

```java
EventManager.publishBoth("join-log:player_joined", player.getUsername());
```

`publishBoth` calls Java listeners first and then forwards the event to Lua without invoking Java again. Remove
the separate `publish` call for that notification. If only Lua listeners need it, use `publishToLua`.

Lua accepts up to eight positional arguments. If `publishBoth` returns `false`, check the Lua environment and
arguments. To retry just the Lua leg, use `publishToLua`: Java listeners already received the event. A `true`
result means the call reached the Lua API; check the subscription separately. If you need a fresh
`getKnownGameEvents()` snapshot after adding the Lua name, call `refreshGameEvents()`.
