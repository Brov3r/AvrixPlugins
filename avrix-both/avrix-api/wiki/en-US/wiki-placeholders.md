[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Placeholders

# 🔤 Placeholders

`Placeholders` (Avrix API `1.7.0+`) turns named tokens such as `%player_name%` and positional tokens such as `%1`
into text. One registry is shared by every plugin in the running client or server, so a value registered once
can be used in chat, [commands](wiki-commands.md) and [localized messages](wiki-localization.md). Substitution is
manual: nothing scans chat, commands or UI text for you, so resolve the string yourself before you send or draw it.
An unknown name, a resolver that throws `RuntimeException`, or a `null` result leaves the token exactly as written.

[Quick start](#-quick-start) · [Context](#-build-a-context) · [Syntax](#-template-syntax) ·
[Built-ins](#-built-in-placeholders) · [Templates](#-parse-once-render-many) ·
[Messages](#-resolve-localized-messages) · [Registration](#-register-and-unregister)

---

### 🚀 Quick start

Register a name on the game thread, resolve the text yourself, then send it. A private welcome goes to one player
with `ChatMessageUtils.sendMessage(player, ...)`; the game sends the resolved string as is.

```java
package com.example.greeting;

import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import zombie.characters.IsoPlayer;

public final class GreetingPlugin implements Plugin {
    private PluginData pluginData;

    @Override
    public void onInitialize(PluginData data) {
        pluginData = data;
        Placeholders.register(data, "tier", context -> "gold");
    }

    public void greet(IsoPlayer player) {
        ChatMessageUtils.sendMessage(player, Placeholders.resolve(
                "Hello, %player_name%! Your tier is %tier%.",
                PlaceholderContext.of(player)));
    }

    @Override
    public void onShutdown() {
        Placeholders.unregisterAll(pluginData);
    }
}
```

For the player `Alex` the message reads `Hello, Alex! Your tier is gold.` Without a player `%player_name%` has no
value and stays in the text as written, so keep a message readable when the name is missing.

### 🧱 Build a context

A `PlaceholderContext` is immutable: it holds an optional player and local values.

```java
PlaceholderContext empty = PlaceholderContext.empty();        // no player, no local values
PlaceholderContext mine = PlaceholderContext.of(player);      // player may be null
IsoPlayer owner = mine.player();                              // nullable
PlaceholderContext copy = mine.with("server_online", 12);     // new context, original unchanged
String stored = copy.value("server_online");                  // "12"
```

`with(name, value)` stores `String.valueOf(value)` and returns a new context. A local value wins over a registered
resolver and over a built-in with the same name, which is how one broadcast freezes a count. `value(name)` returns
the value stored in that context, or `null` when it has none; plugin resolvers and built-ins run only inside
`resolve`. A `null` value changes nothing: `with(name, null)` returns the same context, so the name stays unresolved
and the token remains in the text. A `null` becomes an empty string only for positional arguments (`%1`–`%9`).
Every `resolve` call needs a context, so pass `PlaceholderContext.empty()` instead of `null`.

### 📝 Template syntax

A name starts with an ASCII letter or `_` and continues with ASCII letters, digits or `_`: `[A-Za-z_][A-Za-z0-9_]*`.
Names are case-sensitive. Anything else is not a name, so `%player name%` and `%имя%` stay as written. Positions are
`%1` to `%9`.

| Template | Context or arguments | Result |
|:---------|:---------------------|:-------|
| `%player_name%` | player `Alex` | `Alex` |
| `%1` and `%2` | `3`, `null` | `3` and an empty string |
| `%1` | no arguments | `%1` |
| `%1` | `12.0` | `12` |
| `%a%%b%` | `a` = `Ping`, `b` = `Pong` | `PingPong` |
| `%%` | — | `%` |
| `%%a%%` | — | `%a%` |
| `%missing%` | name not registered | `%missing%` |
| `%boom%` | resolver threw or returned `null` | `%boom%` |
| `%name%` | `with("name", null)` | `%name%` |

A name ends at its closing `%`, so adjacent tokens need no separator. Replacement is single-pass: text produced by
a value is never scanned again, so a value `%other%` stays `%other%`. A resolver that throws `RuntimeException` is
logged, and its token stays in place.

### 🧩 Built-in placeholders

26 names are built in: 12 player values, 4 server and world values, 7 clock values and 3 weather values. Everything
else comes from a plugin or from a context value. Names are exact, so lowercase spelling matters.

#### 👤 Player

| Name | Value |
|:-----|:------|
| `%player_name%` | Account username of the context player. |
| `%player_display_name%` | Display name (`getDisplayName()`). |
| `%player_online_id%` | Online id; a negative id leaves the token unresolved. |
| `%player_role%` | Name of the player's role; unresolved when the player has no role. |
| `%player_faction%` | Faction name from `FactionUtils.getForPlayer(player)`; an empty string when the player has no faction. |
| `%player_x%` | Tile X, floored to an integer (`-3.2` becomes `-4`). |
| `%player_y%` | Tile Y, floored to an integer (`-3.2` becomes `-4`). |
| `%player_z%` | Tile Z, floored to an integer (`-3.2` becomes `-4`). |
| `%player_zombie_kills%` | Zombies killed by the player. |
| `%player_hours_survived%` | Whole completed hours survived. |
| `%player_health%` | Rounded overall body health, a plain number without `%`. |
| `%player_dead%` | `true` or `false`. |

#### 🖥️ Server and world

| Name | Value |
|:-----|:------|
| `%server_online%` | Current count from `PlayerLookupUtils.getOnlinePlayerCount()`. |
| `%server_name%` | Public server name. |
| `%server_max_players%` | Configured player limit (`getMaxPlayers()`). |
| `%world_name%` | Save name from `Core.gameSaveWorld()`. |

#### 🕒 Clock

| Name | Value |
|:-----|:------|
| `%game_time%` | `HH:mm`, a zero-padded 24-hour clock. |
| `%game_date%` | `YYYY-MM-DD`; month and day are zero-padded. |
| `%game_year%` | Year as a plain integer. |
| `%game_month%` | Month as a plain integer, without a leading zero. |
| `%game_day%` | Day as a plain integer, without a leading zero. |
| `%game_hour%` | Hour as a plain integer, without a leading zero. |
| `%game_minute%` | Minute as a plain integer, without a leading zero. |

#### 🌦️ Weather

| Name | Value |
|:-----|:------|
| `%weather_temperature%` | Rounded temperature in °C, without a unit. |
| `%weather_wind_kph%` | Rounded wind speed in km/h, without a unit. |
| `%weather_raining%` | `true` or `false`, from `WorldEnvironmentUtils`. |

- Every `%player_*%` value needs a player. Without one the token stays as written, so do not build a message that
  breaks when the player is missing.
- `%server_name%` and `%server_max_players%` exist on the server only; on a client both tokens stay as written.
- `%world_name%` is a save name on the server and in single-player. An external multiplayer client only has a cache
  key there, which is not a world name, so the token stays unresolved.
- `%server_online%` is never unresolved: outside a server it renders `0`.
- `%player_faction%` scans the faction list and each faction's member list every time it is resolved, so resolve it
  once per message rather than per recipient.
- Clock, weather, position, health and world values read live state; resolve them on the game thread.
- Numbers are plain digits: no units and no percent sign. Booleans are lowercase `true` and `false`.

A personal status line mixes several defaults. Resolve it once per player on the game thread:

```java
String status = Placeholders.resolve(
        "%player_display_name% (%player_role%) - HP %player_health%, kills %player_zombie_kills%, "
                + "%player_hours_survived% h at %player_x%/%player_y%/%player_z%",
        PlaceholderContext.of(player));
ChatMessageUtils.sendMessage(player, status);
```

`getOnlinePlayerCount()` walks the online roster, so counting per recipient repeats that scan. For one line that goes
to everyone, count once and broadcast the resolved text:

```java
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;

int online = PlayerLookupUtils.getOnlinePlayerCount(); // one roster scan per broadcast
String line = Placeholders.resolve("%server_online% survivors online",
        PlaceholderContext.empty().with("server_online", online));
ChatMessageUtils.broadcast(line);
```

When each message also needs the recipient, take one roster snapshot and use its size, so the roster is read once:

```java
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.PlaceholderTemplate;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import zombie.characters.IsoPlayer;

import java.util.List;

List<IsoPlayer> players = PlayerLookupUtils.getOnlinePlayers();
int online = players.size(); // same snapshot, no second roster scan
PlaceholderTemplate template = Placeholders.compile("Hi %player_name%, %server_online% survivors online.");
for (IsoPlayer player : players) {
    ChatMessageUtils.sendMessage(player, template.resolve(
            PlaceholderContext.of(player).with("server_online", online)));
}
```

Do not call `getOnlinePlayerCount()` from a resolver either: a resolver runs on every render, so capture the count in
the context instead.

Balances are not built in either: take `%economy_balance%` from the cached values your economy plugin already keeps
and pass it with `with`. Never run SQL per message or inside render code. Text that depends on live game state —
players, the world, an inventory — is resolved on the game thread, not from a worker or a render callback. Values
loaded through the [Data API](wiki-data.md) and cached data from [regions](wiki-regions.md) are safe cached sources.
[Item metadata](wiki-item-metadata.md) keeps values on the item's ModData and has no cache of its own, so read it only
on the game thread.

### ⚡ Parse once, render many

`Placeholders.compile(text)` parses a template once and returns a reusable `PlaceholderTemplate`. Resolve the same
template for any non-null context and argument list.

```java
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.PlaceholderTemplate;
import com.avrix.api.placeholders.Placeholders;

PlaceholderTemplate template = Placeholders.compile("Hello, %player_name%! You have %1 new reports.");

String first = template.resolve(PlaceholderContext.of(player), 3);
String second = template.resolve(PlaceholderContext.empty(), 0);
```

Compile at startup, or again after `Avrix_TranslationsUpdated`, and reuse the template for every message.
`Placeholders.resolve(text, context, args)` compiles and renders in one call; use it when the text changes on
every call.

### 🌍 Resolve localized messages

`PluginTranslations.getResolved(localKey, context, args)` reads a key of your catalog and resolves both named and
positional tokens. With `lang/EN.json` containing
`{"welcome": "Welcome, %player_name%! You have %1 new reports."}`:

```java
String text = messages.getResolved("welcome", PlaceholderContext.of(player), 3);
```

Pass the key from your catalog, without a prefix. A key that is missing from every loaded language returns the full
game key, exactly like `get`. Only this call substitutes named tokens: `get` expands numbered arguments and `%%`, so
use `getResolved` for any message that contains `%name%`. Keep catalogs loaded and refreshed as described in
[Plugin localization](wiki-localization.md).

### 🧹 Register and unregister

```java
Placeholders.register(data, "storage_owner", context -> "Alex"); // void
boolean removed = Placeholders.unregister(data, "storage_owner");
int count = Placeholders.unregisterAll(data);
```

- The registry belongs to the running client or server, so names are shared by every plugin. Prefix your names,
  for example `mymod_storage_owner`, to avoid collisions.
- `register` throws `IllegalStateException` when the name already exists, including a built-in such as
  `%server_online%`. Pick another name, or override the value for one message with `with`.
- Names are validated: an empty name or one outside `[A-Za-z_][A-Za-z0-9_]*` throws `IllegalArgumentException`, and
  `null` arguments throw `NullPointerException`.
- Ownership is identity-based: `unregister` and `unregisterAll` act only on the names of the exact `PluginData`
  instance passed to `register`. `unregister` returns `false` when that owner has no such name.
- Call `unregisterAll(pluginData)` in `onShutdown` after the producers stopped. Resolvers of a stopped plugin must
  not be reachable from text that another plugin still renders.
- `Placeholders.shutdown()` is the global Avrix API lifecycle fallback that drops every plugin registration and keeps
  the built-ins; plugins do not call it.

### 📋 Method reference

| Method | Returns | Description |
|:-------|:--------|:------------|
| `PlaceholderContext.empty()` | `PlaceholderContext` | Context without a player and without local values. |
| `PlaceholderContext.of(player)` | `PlaceholderContext` | Context bound to a player; the player may be `null`. |
| `player()` | `IsoPlayer` | Player of the context, or `null`. |
| `with(name, value)` | `PlaceholderContext` | Copy with a local value, converted by `String.valueOf`, that wins over resolvers and built-ins; a `null` value returns the same context. |
| `value(name)` | `String` | Local value of the context, or `null` when it has none. |
| `Placeholders.register(owner, name, resolver)` | `void` | Adds a resolver; a duplicate name throws `IllegalStateException`. |
| `Placeholders.unregister(owner, name)` | `boolean` | Removes one name of that owner and reports whether it existed. |
| `Placeholders.unregisterAll(owner)` | `int` | Removes every name of that owner and returns how many were removed. |
| `Placeholders.shutdown()` | `void` | Lifecycle fallback that removes all plugin registrations and keeps the built-ins. |
| `Placeholders.compile(text)` | `PlaceholderTemplate` | Parses the text once; reuse the result. |
| `PlaceholderTemplate.resolve(context, args)` | `String` | Renders the parsed template for a non-null context and arguments. |
| `Placeholders.resolve(text, context, args)` | `String` | Compiles and renders in one call; the context must not be `null`. |
| `PluginTranslations.getResolved(localKey, context, args)` | `String` | Localized text with named and positional tokens resolved. |
