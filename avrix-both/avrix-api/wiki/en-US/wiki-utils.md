[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Utility API

# 🧰 Utility API

The examples are methods you can add to a plugin or command handler. The `*Utils` classes are in
`com.avrix.api.utils`; each recipe names any other types it uses.

### 🧵 Pick the thread before touching the world

- On a **dedicated server**, look up players and change game state on the server game thread. In **single-player**,
  use the local game thread for supported world operations. Multiplayer clients can read local world state and
  project screen coordinates; run authoritative changes on the server.
- For a request from a worker, pass the values needed to find the target (such as a username), then look up live
  objects inside `Scheduler.get().runNextTick(owner, action)`. Use a stable plugin owner and cancel pending work on
  shutdown. Keep your own file and network I/O on the worker. Use the render queue for OpenGL and
  [Avrix UI](wiki-ui.md) for overlay widgets. See [scheduler examples](wiki-scheduler.md) for the handoff.
- When a request comes from a player, get the actor from the authenticated command context. Prefer the overload
  that takes an actor, where available; it checks the action's capability using Avrix permissions. Overloads
  without an actor are for trusted code after your own authorization. See [command access checks](wiki-commands.md#check-access).

### 👤 Find the player you mean

Use `getPlayerByUsername` for commands that change state. Exact spelling wins; a case-insensitive match is accepted
only when unique. Use `getPlayersByUsernamePart` for completion and ask the caller to choose a full name. The
singular substring lookup takes the first match, which may be a different player. Use the short online ID for the
current session; an unsigned decimal SteamID64 identifies a Steam account and can be shared by local slots.
`getSteamId` falls back to the connection; `getConnection` alone does not mean the character is ready to change.

For a roster use `getOnlinePlayers` or filter by role, capability, or permission node. The list is immutable but its
players are live objects. Off-thread reads only get a best-effort roster; resolve the target again on the game
thread. `isOnline` can match by username even if the original player object has been replaced.

### 🎒 Give supplies and report what arrived

Call this from a player command on the game thread. Import `zombie.characters.IsoPlayer`. Use a full item type
such as `Base.Nails` so two mods with the same short item name cannot cause an accidental match.

```java
String giveNails(IsoPlayer actor, String username, int requested) {
    if (requested < 1 || requested > 100) {
        return "Choose between 1 and 100 nails.";
    }
    return PlayerLookupUtils.getPlayerByUsername(username).map(target -> {
        int added = ItemUtils.addItem(actor, target, "Base.Nails", requested).size();
        return "Added %d of %d nails to %s.".formatted(added, requested, target.getUsername());
    }).orElse("No unique online player matched that username.");
}
```

For a command that arrives from a worker, capture the authenticated actor's username before leaving the game
thread. Import `com.avrix.api.scheduler.Scheduler` and use the same `owner` when you call `cancelAll`:

```java
void queueNailGrant(Object owner, String actorName, String username, int requested) {
    Scheduler.get().runNextTick(owner, () ->
            PlayerLookupUtils.getPlayerByUsername(actorName).ifPresent(actor -> {
                String result = giveNails(actor, username, requested);
                ChatMessageUtils.sendMessage(actor, result);
            }));
}
```

`AddItem` covers giving and removing. `create` only constructs an item; the single-item `addItem` returns `null`
if nothing was inserted. Batch adds cap the request at 100 and return the actual additions, which may be partial.
`countItem` and `removeItem` work at the selected container level; pass the bag's container to change its contents.
A non-positive removal count means **remove every match** at that level. For a command that promises to remove a
specific quantity, validate a positive number and report the returned count.

On the server, a player inventory needs a living player with a ready owning connection. Only containers the game
can identify and synchronize are writable: for example, supported bags in the player's inventory, loaded world
containers, and identifiable vehicle containers. A floor pseudo-container or detached bag is no substitute for
a world drop. In single-player, the player inventory must belong to a living local player. The helpers use the
game's synchronization and save paths; success does not mean a client rendered the update or a save has finished.

To initialize each new item, use the `configure` overload. The overloads target a player inventory, an
`ItemContainer`, or an actor and a target player; the actor form checks `Capability.AddItem`. The callback runs
after creation and before insertion and the inventory packet. An exception from the callback propagates; items
added earlier in the same call remain. Declare `ISSUED_AT` once as `private static final DataKey<Long> ISSUED_AT =
DataKey.of("issuedAt", Long.class);`, import `java.util.List`, and pass the plugin's `PluginData`:

```java
InventoryItem issueNotebook(IsoPlayer player) {
    List<InventoryItem> added = ItemUtils.addItem(player, "Base.Notebook", 1,
            item -> ItemMetadata.of(plugin, item).set(ISSUED_AT, System.currentTimeMillis()));
    return added.isEmpty() ? null : added.getFirst();
}
```

The values live in the item's ModData, not in SQLite. See [item metadata](wiki-item-metadata.md) for key rules,
limits, threading and sync.

### ⭐ Award gameplay XP or set an exact level

Use `addXp` for a gameplay reward and `removeXp` for a deduction under the same game rules. Multipliers, sleep,
nutrition, and the perk cap can change the outcome. Use `setXp` or `setLevel` to correct progress to an exact
value without multipliers; they accept a sleeping target and `setLevel` preserves progress within an already
matching level. Valid levels are `0–10`. The actor needs `AddXP`; the target must be living and ready on the server,
or a living local player in single-player.

```java
String awardAimingXp(IsoPlayer actor, IsoPlayer target) {
    var aiming = ExperienceUtils.getPerk("Aiming");
    if (aiming == null) {
        return "Aiming perk is unavailable.";
    }
    float before = ExperienceUtils.getXp(target, aiming);
    if (!ExperienceUtils.addXp(actor, target, aiming, 100.0f)) {
        return "Aiming XP did not change.";
    }
    return "Aiming XP gained: %.1f".formatted(ExperienceUtils.getXp(target, aiming) - before);
}
```

The server synchronizes changed XP through the game's XP path. A `false` result can mean a refusal or simply
that progress was already at the requested value.

### 🛡️ Choose the sanction and its target

| What the command should do | What to use |
|:---------------------------|:------------|
| End the current session | `ModerationActionUtils.kickPlayer` (`KickUser`). Check its boolean result. The request disconnects the whole connection and can affect other local players. |
| Block a registered account | `banPlayer` / `unbanPlayer` (`BanUnbanUser`). They change the account's role; unban restores the default user role. If the account is online on a shared connection, a username ban is refused rather than disconnecting the other slots. |
| Block a Steam identity | `banSteamId` / `unbanSteamId` in Steam mode. Handle SteamID64 as an unsigned decimal string. This is separate from the account's ban. |
| Block an address | `banIp` in non-Steam mode. For an online peer use the address recorded by the connection; offline, the game compares stored address text. `banPlayerIp` records the connected player's IP against the account. Match the removal to what you stored: `unbanIp` removes the address-only entry and `unbanPlayerIp` removes account-associated entries. Permanent IP bans affect admission; use a separate kick if the active session must end. |
| Block `/all` chat | `mutePlayer` / `unmutePlayer` (`CanModifyPlayerStatsInThePlayerStatsUI`). `isMuted` reports the effective mute: one muted split-screen slot can block `/all` for the whole connection. |

Ban and unban return `ModerationResult`: branch on `success()` and show `message()` to the operator. Username,
SteamID, and IP records are independent. `CantBeKickedByUser` and `CantBeBannedByUser` protect identifiable
affected accounts or slots; an offline IP alone does not identify an account. See
[connection events](wiki-events.md) to distinguish a kick request from actual session cleanup.

### ⏳ Temporary Bans and Mutes

Use `TemporaryModerationUtils` for sanctions that should expire without changing the account's role or permanent
ban. Use the same target type and authorization as for permanent bans. For example, return the outcome of an
actor-authorized ban to a command caller (import `java.time.Duration`):

```java
String coolOff(IsoPlayer actor, String username) {
    var result = TemporaryModerationUtils.banPlayer(actor, username, "Repeated harassment", Duration.ofHours(2));
    return result.success() ? result.message() : "Ban refused: " + result.message();
}
```

The server loads a separate `plugins/avrix-api/temporary-moderation-*.properties` file per server/world before
`OnServerStarted`. A new sanction or manual removal requires an atomic save. If the file cannot be read, it is
preserved and changes are refused; vanilla sanctions still apply. The deadline controls enforcement; cleanup is
batched even while the world is paused. Use `getBanExpiration` or `getMuteExpiration` for an active deadline.

A temporary `/all` mute is reapplied on reconnect without overwriting the character's saved mute. Manual
`unbanPlayer`, `unbanSteamId`, `unbanIp`, and `unmutePlayer` in this utility remove only the corresponding
tracked sanction. These removals have no actor overload: authorize them at the command boundary. For an audit of
automatic expiry, see [`Avrix_TemporarySanctionExpired`](wiki-events.md).

### 💬 Send the announcement to the right audience

`broadcast` posts to server chat; `broadcastAlert` highlights an announcement and has a variant with a visible
signature. `sendAdminMessage` goes to admin chat. `sendMessage` targets one connection, even if you pass a player
or username, so local slots on that connection are not separate audiences. The connection must be active, fully
connected, and already in server chat. A successful call means the message was submitted, without a receipt from
the client. Actor-aware server messages require `DisplayServerMessage`; admin chat requires `AdminChat`.

Build a trusted template with `com.avrix.api.chat.ChatText`. Use `append` for plain values such as a username;
use `raw` only for text you intend the panel to interpret as markup.

```java
boolean announceRestart(IsoPlayer actor, int minutes) {
    if (minutes < 1) {
        return false;
    }
    String message = ChatText.builder()
            .pushColor("#FFAA00").append("Scheduled restart").popColor()
            .line().append("In %d minutes. Please find a safe place.".formatted(minutes))
            .build();
    return ChatMessageUtils.broadcastAlert(actor, message);
}
```

For editable templates, `com.avrix.api.chat.ChatTextParser.parse("<color:#FFAA00>Restart</color><br>See you soon.")`
accepts readable and native tags, preserves spaces next to inline tags, and defaults to white. Pass a custom base
color or use `parse(raw, false)` for a color-free version. Prefer hex or color names: for comma-separated RGB,
the builder treats integer channels as bytes, while the template parser interprets values up to one as normalized.
Scoped colors are for the chat panel, not tooltips. Use `ChatText.parseChatMarkup` or `parseChatBubbleMarkup` on
the game thread for the game's `*color*` and `*icon*` syntax; those parsers share game state. See
[routed chat diagnostics](wiki-commands.md#watch-chat) for observing messages without collecting content.

<a name="manage-groups"></a>

### 🏘️ Manage a safehouse or faction roster

**Safehouse.** Use `getAt` for a square or position, `getByOwner` for an owner's property, and `getForPlayer` for
membership including ownership. Lookups return `null` when nothing matches. For a player's claim, check
`canClaim(player)` and `getClaimRejection(square, player)` (empty string means no rejection for that square).
These are multiplayer checks for the player's eligibility under server settings and the building itself.
`create` provisions an administrative rectangle: it checks bounds and overlap without applying normal claim rules.

**Faction.** Use `getByName` to administer a named faction, or `getForPlayer` to find someone's membership or
ownership. Creation returns `null` on refusal: names are 3–15 characters, must be unused, and the owner must
not already belong to a faction. `addMember` refuses a username already in a faction. `setTag(faction, null)`
clears the tag and synchronizes it; authorize this call yourself because it has no actor overload.

For example, add a guest to a safehouse or clear a faction tag from an admin command. For the tag check, import
`com.avrix.api.permissions.PermissionsManager` and `zombie.characters.Capability`:

```java
String addSafehouseGuest(IsoPlayer actor, String ownerName, String guestName) {
    var house = SafehouseUtils.getByOwner(ownerName);
    if (house == null) {
        return "No safehouse found for that owner.";
    }
    if (SafehouseUtils.isMember(house, guestName)) {
        return "That player already belongs to the safehouse.";
    }
    return SafehouseUtils.addMember(actor, house, guestName) ? "Guest added." : "Guest was not added.";
}

boolean clearFactionTag(IsoPlayer actor, String factionName) {
    if (!PermissionsManager.hasCapability(actor, Capability.FactionCheat)) {
        return false;
    }
    return FactionUtils.setTag(FactionUtils.getByName(factionName), null);
}
```

Actor overloads check `CanSetupSafehouses` or `FactionCheat`. `isMember` counts the owner in both utilities;
removing a member cannot remove the owner. For safehouses, `isAllowed` also accepts the game's
`CanGoInsideSafehouses` capability; it is not a membership check. `removeMember` leaves the player in place.
`kickMember` also uses the server's ejection path when available; the game can move a connected player outside
if trespassing is disallowed. Its result tells you whether membership changed.

Utilities synchronize changed groups with the game and server chat where applicable. World saves persist the
registries. Use live lookup results on the game thread, and [group change snapshots](wiki-events.md#group-changes)
for a dedicated-server map or audit log.

### 📏 Filter by distance, then check sight

Use a horizontal radius for area searches. `getPlayersWithinRadius` uses the server roster and returns nearest
first; it can include the origin player and players on other floors. For your own collection use `getWithinRadius`
or `getClosest`. Use `distance3D` when height should affect distance, Manhattan distance for an axis-aligned
grid metric, or squared distance to compare thresholds without a square root.

Import `java.util.Optional`. This example picks the closest other player on the same floor with a known clear
line of sight:

```java
Optional<IsoPlayer> findVisibleNeighbor(IsoPlayer origin) {
    return WorldDistanceUtils.getPlayersWithinRadius(origin, 12.0f).stream()
            .filter(other -> other != origin && Math.floor(other.getZ()) == Math.floor(origin.getZ()))
            .filter(other -> VisibilityUtils.hasLineOfSight(origin, other))
            .findFirst();
}
```

Run sight queries against loaded tiles on the game thread. They work on client and server, but each side sees
its own loaded world. `hasLineOfSight` returns `false` for a blockage **or** an unresolved ray (for example
an unloaded tile or an overlong ray). When you need the first confirmed obstruction, use `raycast`: a hit carries
the blocking square, transition midpoint and game result. An empty hit does not prove a clear path. Closed doors
block sight; an open door or window can be transparent without being a safe route for movement.

### 🖥️ Place a marker in the right split-screen view

Call `ClientScreenUtils` with an active local camera and the actual player slot (`0–3`). `worldToScreen` returns
window-relative pixels including viewport offset and zoom. Import `zombie.iso.IsoObject` and `java.util.Optional`
to return a marker only if the point is within that player's viewport:

```java
Optional<ClientScreenUtils.ScreenPoint> markerInView(IsoObject target, int playerIndex) {
    var marker = ClientScreenUtils.worldToScreen(target, playerIndex);
    return ClientScreenUtils.isOnScreen(marker, playerIndex) ? Optional.of(marker) : Optional.empty();
}
```

For a click, use `screenToWorld(mouseX, mouseY, floor, playerIndex)` with the same window coordinate system and
the floor you want to intersect; screen pixels do not identify a floor. Bounds are nominal even for unused slots.
Conversions and `getZoom` require an occupied, active viewport: they throw `IllegalStateException` before it is
ready, and an invalid index throws `IllegalArgumentException`. `isOnScreen` checks bounds, not occlusion.

### 🚀 Move a player to a loaded destination

Resolve the exact destination on the game thread. This player command moves the caller to another player using
`TeleportToPlayer`. Moving a different player requires `TeleportPlayerToAnotherPlayer`; moving your own
character to coordinates, or moving a supported non-player object, requires `TeleportToCoordinates` in the
actor-aware overload.

```java
boolean visitPlayer(IsoPlayer actor, String destinationName) {
    return PlayerLookupUtils.getPlayerByUsername(destinationName)
            .filter(destination -> destination != actor)
            .map(destination -> TeleportUtils.teleportPlayerToPlayer(actor, actor, destination))
            .orElse(false);
}
```

Teleport works on the server or in single-player. Both squares must be loaded and the destination must be
suitable. Dead, sleeping, in-vehicle or otherwise busy players and incomplete server sessions can be refused.
Passing a square centers the move; the server uses the vanilla teleport packet. A player invisible from
the origin can still be a valid destination: teleport validation checks placement, not a path.

Use `teleportObject` only for supported objects. Base moving objects must already be registered and can move only
in single-player. Base tile objects and unbarricaded single-tile doors can move between writable tiles; a door
also needs free edges. Vehicles, animals, zombies, corpses, floors, stairs and multi-tile or tabletop objects
are unsupported. The server updates container source squares, syncs tile moves and flags them for saving.

### 🌦️ Set the clock during maintenance, control weather live

`setTime` changes the calendar and clock of a loaded world on its game thread, on a server or in single-player.
On the server it returns `false` while **any UDP connection is active**, even if no character appears on the
roster. Use a console maintenance command after clients have disconnected. Clients learn the absolute date
at login and infer midnight from the clock, so a manual jump during a session could put dates out of sync.
Month and day are one-based; invalid dates are rejected. Survival counters stay intact, although changing the
clock can affect world-age simulation. The actor-aware form checks `ClimateManager`.

```java
String setMaintenanceClock() {
    return WorldEnvironmentUtils.setTime(1993, 7, 9, 18, 30)
            ? "World clock set to July 9, 1993, 18:30."
            : "Clock unchanged: check world readiness and active connections.";
}
```

To run a rain event instead, use `startRain(0.75f)` on the server game thread. Finite intensity is clamped to
`0–1`; zero stops rain. Forced rain lasts until stopped or replaced. `stopRain` releases it and can suppress
lingering liquid precipitation until the underlying rain ends or one in-game hour passes. It leaves snow, wind,
and thunder alone.

Use `stopWeather()` to end the current weather period and stop thunder. It releases rain forced by `startRain()`
and restores the precipitation settings it temporarily replaced. Unrelated admin and modded settings stay in
effect, so independently forced precipitation can resume on the next climate tick.

Weather overloads with an actor require `StartStopRain`. Temperature is in °C and wind speed in km/h; read them
in a loaded world instead of treating a missing climate manager's zero as a measurement.

### 🧟 Submit a request to the native population manager

`getLoadedZombies` and `getLoadedZombieCount` describe loaded entities, not the simulated population.
Population changes go through JNI on the authoritative game thread after native initialization
(server or single-player). Off-thread, client, or not-ready requests return `false`. A `true` result
means the request was submitted; it is not a count of zombies spawned or cleared.

```java
boolean requestEventHorde(IsoPlayer actor, int spawnX, int spawnY, int targetX, int targetY) {
    return ZombiePopulationUtils.createHorde(actor, spawnX, spawnY, targetX, targetY, 20);
}
```

Hordes require `CreateHorde` and valid world squares and counts; `createHordeInArea` also validates the full spawn
rectangle. For per-chunk limits (`PopmanManage`), use finite non-negative values and set the endpoints in an order
that keeps min ≤ max at each call. `clearCell` and `spawnNow` require `ManipulateZombie` and take **population-cell
indices**, not world tile coordinates.
