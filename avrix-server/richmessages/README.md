<div align="center">
    <h1>RichMessages</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.22+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-server-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.5+-purple">
</p>

**RichMessages** is a server-side [Avrix](https://github.com/Brov3r/Avrix) plugin for Project Zomboid dedicated
servers that replaces the default chat messages with configurable, colored templates.

## 🚀 Quick Start

1. Install the [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.6+` into the dedicated server root.
2. Download [Avrix API](https://github.com/Brov3r/Avrix-API/releases) `1.5+` and
   [RichMessages](https://github.com/Brov3r/AvrixPlugins/releases) `1.0.0`, then place both JARs into `plugins/`.
3. Start the server through the loader, shut it down, and edit `plugins/richmessages/config.yml`.
4. Start the server again.

```powershell
Set-Location "C:\Program Files (x86)\Steam\steamapps\common\Project Zomboid Dedicated Server"
java -jar .\Avrix-Loader-2.6.jar
```

## 🖼️ Demo

![RichMessages demo](assets/demo.png)

## ✨ Features

- Configurable join, leave, death and kill messages.
- Multiple message variants, sent randomly or all in order.
- Full-message and per-word colors with `<COLOR:...>...</COLOR>`.
- Placeholders: `<PLAYER>`, `<SERVERNAME>`, `<VICTIM>`, `<ATTACKER>`, `<KILLER>`, `<WEAPON>`, `<DISTANCE>`, `<CAUSE>`, `<ROLE>`, `<PING>`, `<STEAMID>`, `<ONLINE>`, `<MAXPLAYERS>`, `<DATE>` and `<TIME>`.
- Attacker and victim variants: `<ATTACKER_ROLE>`, `<ATTACKER_PING>`, `<ATTACKER_STEAMID>`, `<VICTIM_ROLE>`, `<VICTIM_PING>`, `<VICTIM_STEAMID>`.
- Private MOTD on join and periodic advertisements.
- Vanilla server welcome message suppression without a client mod.
- Role- and player-specific message overrides by username or SteamID64.
- Placeholder values are sanitized, so player names cannot inject chat markup or extra lines.
- Long rendered messages are split into UTF-8 safe chunks instead of being dropped by the client.

## 📝 Behavior Notes

- `<PING>`, `<VICTIM_PING>` and `<ATTACKER_PING>` use the player's network connection ping and show `Unknown` when no
  connection is available.
- Death causes use recent damage events: fire and fall state take precedence, a zombie attacker overrides an older PvP
  hit, and a player is never reported as their own killer.
- When at least one death message is configured, the vanilla `AnnounceDeath` server option is disabled at startup (and
  restored on shutdown) to avoid a duplicate plain death line.
- The first advertisement is measured from server readiness or the first join on an empty server, not from plugin
  initialization.
- A MOTD made only of role/player overrides still suppresses the vanilla server welcome when an override has messages.

## 🎯 Role & Player Overrides

`join`, `leave`, `kill`, `motd` and `death` accept an `overrides` list. Player matches take precedence over role
matches; players can be listed by username or SteamID64.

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

For `kill` the override is matched against the killer, for `death` against the victim, and for `join`/`leave`/`motd`
against the affected player. Death overrides accept the same `pvp`, `zombie`, `environment` and `fallback` lists as the
main death section; an override's `fallback` is used before the section-level `fallback`.
Advertisements are broadcast, so they do not support per-player overrides.

## 🔨 Build

From the monorepo root:

```powershell
.\gradlew.bat :avrix-server:richmessages:build
```

The result is `avrix-server/richmessages/build/libs/richmessages-1.0.0.jar`. Avrix Loader, Avrix API, and Project Zomboid
are declared `compileOnly`; their JARs are provided by the shared monorepo `libs/` directory.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE).
