<div align="center">
    <h1>Protegon</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.23+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-server-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.1+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.7.1+-purple">
</p>

**Protegon** is a server-side anti-cheat plugin for Project Zomboid dedicated servers, built as an Avrix plugin.

## 🚀 Quick Start

1. Install the [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.7.1+` into the dedicated server root.
2. Download [Avrix API](https://github.com/Brov3r/AvrixPlugins/releases) `1.7.1+` and
   [Protegon](https://github.com/Brov3r/AvrixPlugins/releases) `2.2.1`, then place both JARs into `plugins/`.
3. Start the server through the loader, shut it down, and edit `plugins/protegon/config.yml`.
4. Start the server again.

```powershell
Set-Location "C:\Program Files (x86)\Steam\steamapps\common\Project Zomboid Dedicated Server"
java -jar .\Avrix-Loader-2.7.1.jar
```

The example uses Avrix Loader `2.7.1`. Adjust the JAR name to match your installed version.

## 🛡️ Modules

| Module | What it checks |
|:---|:---|
| VPN | Looks up new connections through iphub.info and applies the configured punishment. |
| Thunder | Rejects the `event.thunder` client command. |
| Change Stats | Blocks changes to another player's stats without edit permission. |
| Chat Filter | Matches messages against the whitelist, blacklist, regex patterns, and word lists. |
| Item Guard | Blocks item transactions that carry a client-supplied `extra` option. |
| Faction Guard | Blocks faction creation in the name of an account that did not send the request. |
| Character Guard | Rejects unknown, duplicate, disabled, or conflicting traits and out-of-range XP/perk values. |
| Inventory Guard | Blocks container actions beyond the configured distance from the player. |
| Ticket Guard | Binds ticket creation and viewing to the sending account; only ticket id `-1` creates a new ticket and staff capabilities are kept. |
| Chat Provenance | Blocks player messages that claim to come from Discord. |
| Client Command Guard | Validates client-command arguments and distances before Lua handlers run. |
| Combat Guard | Checks combat fields vanilla `HitWeapon` does not validate, such as equipped weapon, condition, hit count, and damage. |
| Packet Rate Guard | Applies a token-bucket packet limit with optional drops and counts one violation episode per burst or one-second flood slice, not per dropped packet. |
| Join Privacy | Hides distant player profiles and suppresses the vehicle-request oracle. |
| Safehouse Privacy | Hides foreign safehouse coordinates, owners, and members beyond the configured distance. |
| WorldMap Privacy | Hides foreign private map symbols from each recipient and re-sends a symbol that becomes visible again. |

Player profiles, vehicle requests, safehouse data, and private map markers are filtered per receiving connection; faction data stays vanilla so tags work as usual.

## 🔑 Permissions

Checks can be bypassed with Avrix permissions: `protegon.bypass` for every module, or `protegon.<module>.bypass` (for example `protegon.vpn.bypass`) for one module. Nothing is granted by default.

Username and role bypass lists are configured in `general.bypassUsernames` and `general.bypassRoles` in `config.yml`.

## 📚 Wordlists

Every `wordlists/*.txt` file next to the plugin module is discovered automatically through the GitHub Contents API
using the `Brov3r/AvrixPlugins` repository and the `avrix-server/protegon/wordlists` path. When GitHub is slow or
unavailable, the `chatFilter.blackListWords` dictionary in `config.yml` is used offline.

## 🔨 Build

From the monorepo root:

```powershell
.\gradlew.bat :avrix-server:protegon:build
```

The result is `avrix-server/protegon/build/libs/protegon-2.2.1.jar`. Avrix Loader is resolved from JitPack
(`2.7.0`), Avrix API comes from the local `:avrix-both:avrix-api` project, and the Project Zomboid game JAR is
taken from the root `libs/` directory; all three are declared `compileOnly`.

> [!WARNING]
> False positives are possible, and Protegon cannot guarantee 100% protection.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE). Bundled word list attribution is in
[wordlists/ATTRIBUTION.md](./wordlists/ATTRIBUTION.md).
