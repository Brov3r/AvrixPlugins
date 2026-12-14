<div align="center">
    <h1>Citizens</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.23+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-server-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.1+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.7.1+-purple">
</p>

**Citizens** is a server-side [Avrix](https://github.com/Brov3r/Avrix) plugin for Project Zomboid dedicated
servers that adds human survivor NPCs managed with `/npc` and `/talk`, including same-floor navigation and
fence climbing, plus optional disabled-by-default autonomy, schedules and wandering population groups.
Clean clients need no client mod.

## 🚀 Quick Start

1. Install [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.7.1+` into the dedicated server root.
2. Place [Avrix API](https://github.com/Brov3r/AvrixPlugins/releases) `1.7.1+` and
   [Citizens](https://github.com/Brov3r/AvrixPlugins/releases) `1.0.0` JARs into `plugins/`.
3. Start the server through the loader.

## 🛠️ Commands

`/npc` requires `RolesWrite` for players and uses `BOTH` scope. Names contain 1-24 Unicode letters, digits,
`_` or `-`; item IDs start with `Base.` followed by letters, digits, `_` or `-`.

- `/npc create <name> <male|female> [clothes=Base.Item,Base.Other] [hand=Base.Item OR weapon=Base.Item]`
  `[zombies=true|false] [mortal=true|false] [loot=Base.Item,Base.Other]` - creates a citizen; `clothes`
  defaults to `Base.Tshirt_WhiteTINT,Base.Trousers_Denim`, hand is blank, `hand=` / `weapon=` are mutually
  exclusive generic held-item visuals, and `loot=` accepts up to 32 extra item IDs. `zombies` and `mortal`
  are independent and both default to `false`, including legacy records. Requires an in-game player.
- `/npc info <name>` / `/npc list [page]` / `/npc remove <name>` - shows, lists (1-based pages), or deletes.
- `/npc come <name>` - active same-floor citizen within 40 units navigates toward the sender using loaded
  same-floor tiles, including fence climbing; needs a player.
- `/npc move <name> <walk|run|sneak|auto>` - selects the persistent gait; `sneak` stays crouched, and
  `auto` runs when farther than 5 tiles and walks within 5 tiles.
- `/npc stop <name>` - stops the citizen's current movement.
- `/npc zombies <name> <on|off>` - toggles whether zombies target the citizen.
- `/npc mortal <name> <on|off>` - toggles mortality, HP and permanent death.
- `/npc face <name> <n|ne|e|se|s|sw|w|nw|me|x y>` - sets facing; long compass names and `x y` are accepted,
  `me` needs an in-game player, and a target at the citizen's position is rejected.
- `/npc help` - shows the command summary.
- `/talk <citizen name> | <number> | <phrase> | <text> | cancel` (alias `/t`) - runs private citizen dialogue.

```text
/npc create Alice female zombies=true mortal=true loot=Base.Bandage,Base.WaterBottle
/npc create Bob male clothes=Base.Tshirt_WhiteTINT,Base.Trousers_Denim hand=Base.WaterBottle
/npc move Alice auto
/npc face Alice north
/npc come Alice
/npc stop Alice
/npc zombies Bob on
/npc mortal Bob on
/npc list
/npc remove Alice
/talk Bob
/t Bob
```

## 💬 Dialogue

- `/talk Bob` or `/t Bob` starts a private dialogue with nearby visible Bob within the configured range.
  While it is open, `1` or `#1` selects an option, the option label or an alias works as a phrase choice,
  `#0` closes the dialogue, and `#> text` or `/talk text` answers an input prompt. `/talk cancel` ends it.
- In local speech, addressing `Bob, hello` (or `Bob hello`) starts a private dialogue with Bob while the
  greeting itself is still sent publicly as local speech.
- Citizen replies are private to that player. Only `#<digit>` and `#>` forms are reserved for dialogue;
  recognized answer variants are consumed privately, while unrecognized speech and plain text without `#>`
  on an input prompt remain public. For guaranteed privacy use `#1`, `#> text` or `/talk`. Dialogue requires
  one local player slot on the connection and supports many simultaneous players; split-screen connections
  cannot use it.

## ⚙️ Settings & Behavior

Settings live in `config.yml`:

- `dialogue`: interaction `range` in tiles (1-20, default 4), `timeoutSeconds` (5-3600, default 60),
  localized `messages`, NPC `bindings`, and `trees` with option aliases, conditions and actions.
- `autonomy`: disabled by default (`enabled: false`) and independent of population. Configures `radius`
  (1-40 tiles), `decisions`, `maxPaths`, `intervalMillis`, `pauseSeconds` after `/npc stop` before autonomy
  resumes, and `schedules`. A schedule maps a citizen UUID or name to intervals with optional `from`/`until`
  (`HH:mm`; equal times mean all day, ranges may cross midnight), `priority` (highest wins, ties use list
  order), `loop`, and `steps`. Steps support same-floor `move` to a tile adjacent to `[x, y, z]`, `wait` in
  seconds, and Java `action` with an optional `condition`; conditions are allowed on any step.
- `population`: disabled by default (`enabled: false`) and independent of autonomy. Spawns wandering groups
  with `maxCitizens`, `groupSize` (random 1..groupSize), `minRadius`/`maxRadius` (max 38 tiles),
  `intervalSeconds`, `lifetimeSeconds`, `attempts`, and `namePrefix`.

## 🧩 Java Extensions

Other server plugins obtain the API with `ServiceManager.find(CitizensApi.class)`. The plugin publishes
`Citizens_Ready`, `Citizens_Created`, `Citizens_Removed`, `Citizens_Damaged`, `Citizens_Died`,
`Citizens_Arrived`, `Citizens_PathFailed`, `Citizens_DialogueStarted` and `Citizens_DialogueEnded`.
Use `dialogues()` for providers, conditions, actions and NPC bindings, `interactions()` for packet
handlers, and `routines()` for routine conditions and actions. Register Java dialogue actions and conditions
in your plugin's `onInitialize` before `Citizens_Ready` is published so configured trees can resolve them.

## 📝 Persistence & Limits

Citizen records are stored in SQLite, isolated by world name and reset identifier. Creation places a citizen
on a loaded same-floor tile adjacent to the sender from a command-time snapshot of loaded tiles. Active
citizens enter client visibility at 40 units and leave at 44 units. Temporary online IDs for active citizens
use the budget `1024 - 4 * MaxPlayers`; stored citizens are not limited by this active-ID budget.

Mortal citizens have HP and permanent death, leaving a regular corpse with their equipment and loot; PvP
rules apply. Zombie attacks rely on the vanilla owner client reporting, and NPC reactions are informational
only. Gameplay behavior has not been verified by tests. Schedules and temporary groups are disabled by
default; groups are not persisted and are immortal.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE).
