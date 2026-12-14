<div align="center">
    <h1>RichMessages</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.22+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-server-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6.0+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.6.0+-purple">
</p>

**RichMessages** is a server-side [Avrix](https://github.com/Brov3r/Avrix) plugin for Project Zomboid dedicated
servers that replaces the default chat messages with configurable, colored templates.

## 🚀 Quick Start

1. Install the [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.6.0+` into the dedicated server root. Project Zomboid `42.23` requires Avrix Loader `2.7.1+`.
2. Download [Avrix API](https://github.com/Brov3r/AvrixPlugins/releases) `1.6.0+` and
   [RichMessages](https://github.com/Brov3r/AvrixPlugins/releases) `1.1.0`, then place both JARs into `plugins/`.
3. Start the server through the loader, shut it down, and edit `plugins/richmessages/config.yml`.
4. Start the server again.

```powershell
Set-Location "C:\Program Files (x86)\Steam\steamapps\common\Project Zomboid Dedicated Server"
java -jar .\Avrix-Loader-2.7.1.jar
```

The example uses Avrix Loader `2.7.1`. Adjust the JAR name to match your installed version.

## 🖼️ Demo

![RichMessages demo](assets/demo.png)

## ✨ Features

- Configurable join, leave, death, kill, MOTD and advertisement messages.
- `join`, `leave`, `kill` and every death cause send one randomly selected variant without repeating the previous
  text. Only `motd` has `sendAll`, which sends every configured message in order. Advertisements choose one variant
  per interval, either randomly or sequentially.
- Full-message and per-word colors with `<COLOR:...>...</COLOR>`.
- Placeholders: `<PLAYER>`, `<SERVERNAME>`, `<VICTIM>`, `<ATTACKER>`, `<KILLER>`, `<WEAPON>`, `<DISTANCE>`, `<CAUSE>`, `<ROLE>`, `<PING>`, `<STEAMID>`, `<ONLINE>`, `<MAXPLAYERS>`, `<DATE>` and `<TIME>`.
- Attacker and victim variants: `<ATTACKER_ROLE>`, `<ATTACKER_PING>`, `<ATTACKER_STEAMID>`, `<VICTIM_ROLE>`, `<VICTIM_PING>`, `<VICTIM_STEAMID>`.
- Private MOTD on join and periodic advertisements.
- Vanilla server welcome and death announcement suppression without a client mod.
- Role- and player-specific message overrides by username or SteamID64.
- Placeholder values are sanitized, so player names cannot inject chat markup or extra lines.
- Long rendered messages are split into UTF-8 safe chunks instead of being dropped by the client.

## ⚙️ Configuration Defaults

The bundled `config.yml` ships with:

- an emergency MOTD that is sent privately right after join;
- dedicated join greetings for the `admin` and `moderator` roles, matched by role name case-insensitively, with five
  general join variants for everyone else;
- four server announcements and two tips in the advertisement rotation;
- the first advertisement 60 seconds after the server is ready (or after the first player joins an empty server),
  then one advertisement every 300 seconds in random order.

The MOTD uses `sendAll: true`, so its messages are delivered in order. Event sections and death causes send a single
selected variant; advertisements use `order: random` or `order: sequential`.

## 📝 Behavior Notes

- `<PING>`, `<VICTIM_PING>` and `<ATTACKER_PING>` use the player's network connection ping and show `Unknown` when no
  connection is available.
- Death and kill messages are driven by `Avrix_PlayerDeathAttributed`. The killer supplied by that committed event is
  authoritative; the earlier `OnCharacterDeath` callback is not subscribed and the last damage hit is not used as the
  killer. A player is never reported as their own killer.
- Death causes are resolved in this order: fall, fire, player killer (PvP), zombie, environment.
- `fire` and `fall` have optional dedicated lists. When a dedicated fire/fall list is empty, the `environment` list is
  used, and when that is empty the `fallback` list is used. PvP and zombie go straight from their own list to
  `fallback`, with no environment step. For fire/fall, the same specific, then environment, then fallback order applies
  separately to a matching override and to the main death section.
- PvP `<WEAPON>` and `<DISTANCE>` use the last recorded player hit when it is no older than 5 seconds and its attacker
  matches the attributed killer. Without such a matching hit they are best-effort estimates taken at death from the
  killer's current hand weapon and the distance between the players.
- With `skipWhenKill: true`, a PvP death message is skipped only when the server chat accepts every chunk of a
  nonempty kill message; this confirms submission, not client delivery. Otherwise a configured death message is
  attempted.
- Leave messages are delivered once per online connection, excluding the leaving player's own connection. `<ONLINE>`
  uses the post-leave player count.
- The first advertisement is measured from server readiness or the first join on an empty server, not from plugin
  initialization. If an advertisement is completely refused, the same variant is retried once after 1 second; a
  partial or complete delivery is not retried.
- Vanilla suppression is global. The vanilla welcome is disabled when the MOTD is enabled, `disableVanilla` is true,
  and there is at least one usable nonblank template in the default messages or an applicable override. Players
  without a matching override can therefore receive no MOTD while the vanilla welcome stays disabled.
- Similarly, when the death section is enabled and contains at least one usable nonblank template in its cause lists
  or an applicable override, vanilla `AnnounceDeath` is disabled at startup. A death cause with no message and an
  empty fallback produces no death line for players without a matching override. Both vanilla options are restored on
  plugin shutdown.
- Configuration problems are reported, not silently ignored: warnings name the exact YAML path, for example
  `join.messages[1].text` or `death.overrides[1].fallback[1].text`. Blank templates and overrides without roles or
  players are removed from the in-memory configuration, while the file on disk is left unchanged. An invalid
  `distanceFormat` falls back to `%.1f` with a warning.

## 🎯 Role & Player Overrides

`join`, `leave`, `kill`, `motd` and `death` accept an `overrides` list. Player matches take precedence over role
matches; the first matching player override with non-empty messages wins, then the first matching role override.
Players can be listed by username or SteamID64.

```yaml
join:
  overrides:
    - players: ["Brov3r", "76561198000000000"]
      messages:
        - text: "A legend returns: <COLOR:#FFAA00><PLAYER></COLOR>!"
    - roles: ["vip", "admin"]
      messages:
        - text: "Welcome back, <COLOR:#FFAA00><PLAYER></COLOR>!"
```

When applying this role example to an existing config, merge the entries into the existing `join.overrides` list
instead of replacing it.

For `kill` the override is matched against the killer, for `death` against the victim, and for `join`/`leave`/`motd`
against the affected player. Death overrides accept the same `pvp`, `zombie`, `fire`, `fall`, `environment` and
`fallback` lists as the main death section; an override's own `fire`/`fall`, then `environment`, then `fallback`
order is applied before the section-level fallback. Advertisements are broadcast, so they do not support per-player
overrides.

## 🔄 Updating An Existing Config

RichMessages does not overwrite or merge an existing `plugins/richmessages/config.yml`. New keys and new bundled
defaults are not added to your file automatically. To adopt the `1.1.0` defaults:

1. Stop the server; do not edit `config.yml` while it is running.
2. Back up your current `config.yml`.
3. Merge the desired sections and keys from the bundled `config.yml` in the JAR into your file.
4. Start the server again.

## 🔨 Build

From the monorepo root:

```powershell
.\gradlew.bat :avrix-server:richmessages:build
```

The result is `avrix-server/richmessages/build/libs/richmessages-1.1.0.jar` (with
`richmessages-1.1.0-sources.jar` for the sources). Avrix Loader `2.7.0` is resolved from JitPack and Project Zomboid
comes from the shared `libs/` directory. Avrix API is built from the local `:avrix-both:avrix-api` project as a
`compileOnly` and test dependency; it is not shaded, so the separate Avrix API plugin JAR is required at runtime.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE).
