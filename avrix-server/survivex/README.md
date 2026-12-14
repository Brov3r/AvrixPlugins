<div align="center"><h1>SurviveX</h1></div>
<p align="center"><img src="src/main/resources/icon.png" alt="SurviveX icon" width="96"></p>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.23+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-server-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.1+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.7.1+-blue">
</p>

Server-side command suite for travel, moderation, kits, rewards, vehicles, backups and world maintenance. Requires Project Zomboid `42.23+` and Avrix Loader `2.7.1+`.

Place the Avrix API and `survivex-<version>.jar` in `plugins/` while the server is stopped, then start it through Avrix; `config.yml` is generated during initialization before the world loads.

After the first start, edit `plugins/survivex/config.yml`. Run `/sx reload` to apply changes to `commands`, `custom-commands` and `messages`. Restart for other settings. The [default configuration](src/main/resources/config.yml) includes examples of custom text commands, chat tags, kits and rewards.

Grant permissions through Avrix API (`plugins/avrix-api/permissions.yml`, `/role` or `/perm`). Aliases share the base permission. Setting `permission: ""` removes only that check; additional action permissions and game capabilities still apply to players. Each server and world pair stores its data in `plugins/survivex/survivex-<UUID>.db` (SQLite).

Use `/help <command>` for a description or `/<command> help` for syntax. Angle brackets mark required arguments and square brackets mark optional ones.

**Travel and teleportation**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/home [name]` | Teleports to a saved home. | `thome`, `h` | `survivex.home` |
| `/sethome [name]` | Saves your position as a home. | `sethomepoint`, `seth` | `survivex.sethome` |
| `/homes` | Lists all your homes. | `myhomes`, `hs` | `survivex.homes` |
| `/renamehome <old> <new>` | Renames one of your homes. | `rh` | `survivex.renamehome` |
| `/delhome [name]` | Deletes a saved home. | `delhomepoint`, `dh` | `survivex.delhome` |
| `/homeother <player> [name]` | Teleports to another account's home. | `ho` | `survivex.homeother` |
| `/delhomeother <player> [name]` | Deletes another account's home. | `dho` | `survivex.delhomeother` |
| `/warp <name>` | Teleports to a warp. | `twarp`, `wp` | `survivex.warp` |
| `/warp [list]` | Lists warps; this is the default when no name is given. | `twarp`, `wp` | `survivex.warp` |
| `/setwarp <name>` | Saves a warp at your position. | `addwarp`, `sw` | `survivex.setwarp` |
| `/warpinfo <name>` | Shows a warp's coordinates. | `wpi` | `survivex.warpinfo` |
| `/delwarp <name>` | Removes a warp. | `removewarp`, `dw` | `survivex.delwarp` |
| `/spawn` | Teleports to the server spawn. | `tsp`, `sp` | `survivex.spawn` |
| `/setspawn` | Saves the server spawn at your position. | `setspawnpoint`, `ssp` | `survivex.setspawn` |
| `/delspawn` | Removes the server spawn. | `delspawnpoint`, `dsp` | `survivex.delspawn` |
| `/shome` | Teleports to your safehouse. | `safehome` | `survivex.shome` |
| `/safehouse [info]` | Shows safehouse info. | `sh`, `shelter` | `survivex.safehouse` |
| `/safehouse members` | Lists safehouse members. | `sh`, `shelter` | `survivex.safehouse` |
| `/tpa <user>` | Sends a teleport request. | `call`, `tprequest` | `survivex.tpa` |
| `/tpa accept [here]` | Accepts a teleport request; normally brings the requester to you, while `here` takes you to the `/tpahere` sender. | `call`, `tprequest` | `survivex.tpa` |
| `/tpa deny` | Denies a teleport request. | `call`, `tprequest` | `survivex.tpa` |
| `/tpa cancel` | Cancels a teleport request. | `call`, `tprequest` | `survivex.tpa` |
| `/tpahere <user>` | Asks a player to teleport to you. | `callhere`, `tpah` | `survivex.tpahere` |
| `/tpahere cancel` | Cancels a request for a player to teleport to you. | `callhere`, `tpah` | `survivex.tpahere` |
| `/tphere <user>` | Teleports a player to you. | `bring`, `tph` | `survivex.tphere` |
| `/tpoffline <player>` | Teleports to an offline player's last saved position. | `tpo` | `survivex.tpoffline` |
| `/tpr` | Teleports you to a safe outdoor spot in a random town. | `tprandom`, `rtp`, `wild` | `survivex.tpr` |
| `/back` | Returns to your last death or previous teleport origin. | `tback`, `b` | `survivex.back` |
| `/unstuck` | Moves you to a nearby safe spot. | `stuck` | `survivex.unstuck` |

**Kits and rewards**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/kit` | Lists available kits filtered by permission. | `kits`, `loadout` | `survivex.kit`; per-kit `permission` (e.g. `survivex.kit.vip`) |
| `/kit list [id]` | Lists available kits filtered by permission, optionally by kit ID. | `kits`, `loadout` | `survivex.kit`; per-kit `permission` (e.g. `survivex.kit.vip`) |
| `/kit info <id>` | Shows kit details. | `kits`, `loadout` | `survivex.kit`; per-kit `permission` (e.g. `survivex.kit.vip`) |
| `/kit claim <id>` | Claims a kit. | `kits`, `loadout` | `survivex.kit`; per-kit `permission` (e.g. `survivex.kit.vip`) |
| `/kit <id>` | Claims a kit directly by ID. | `kits`, `loadout` | `survivex.kit`; per-kit `permission` (e.g. `survivex.kit.vip`) |
| `/createkit <name> [cooldown=SECONDS] [uses=COUNT] [permission=NODE]` | Creates a kit from your inventory. | `makekit`, `ck` | `survivex.createkit` |
| `/delkit <name>` | Disables a kit for this world. | `removekit`, `dk` | `survivex.delkit` |
| `/resetkit <player> <name>` | Resets a kit's uses and cooldown. | `clearkituses`, `rk` | `survivex.resetkit` |
| `/resetcooldowns <player> all` | Clears all active command cooldowns and kit claim delays for a player without resetting kit uses. | `resetcooldown`, `rcd` | `survivex.resetcooldowns` |
| `/resetcooldowns <player> kit [id]` | Clears the `/kit` cooldown and claim delays for one or all kits without resetting uses. | `resetcooldown`, `rcd` | `survivex.resetcooldowns` |
| `/resetcooldowns <player> <command> [subcommand]` | Clears the cooldown for the specified command or subcommand. | `resetcooldown`, `rcd` | `survivex.resetcooldowns` |
| `/daily` | Claims the daily reward. | `dailyreward` | `survivex.daily` |
| `/daily info` | Shows daily reward status. | `dailyreward` | `survivex.daily` |
| `/ref` | Shows your referral code and invite count. | `referral` | `survivex.ref` |
| `/ref <code>` | Links an inviter using a referral code. | `referral` | `survivex.ref` |
| `/ref claim` | Claims a referral reward. | `referral` | `survivex.ref` |
| `/ref list [page]` | Lists your invitees. | `referral` | `survivex.ref` |
| `/ref info` | Shows your inviter and reward status. | `referral` | `survivex.ref` |
| `/refstats [player]` | Shows referral statistics. | `invites`, `rs` | `survivex.refstats` |
| `/promo <code>` | Redeems a promotional code. | `redeem` | `survivex.promo` |
| `/createpromo <code> <kit\|permission\|event> <value> [uses=N] [per-account=N] [expires=7d] [duration=30d]` | Creates a promotional code. | `promocreate`, `addpromo`, `cpr` | `survivex.createpromo`; console/RCON allowed |
| `/promos [page]` | Lists promotional codes. | `promolist` | `survivex.promos` |
| `/promoinfo <code>` | Shows promo code details. | `codeinfo`, `pi` | `survivex.promoinfo` |
| `/promolog <code> [page]` | Shows promo redemption history. | `redemptions` | `survivex.promolog` |
| `/delpromo <code>` | Disables a promo code. | `removepromo`, `dpr` | `survivex.delpromo` |

**Moderation**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/ban <user> [reason]` | Permanently bans a player. | `permaban` | `survivex.ban` |
| `/tempban <user> <duration> [reason]` | Temporarily bans a player. | `tban` | `survivex.tempban` |
| `/unban <user> [temp\|permanent]` | Lifts a temporary or permanent ban. | `pardon` | `survivex.unban` |
| `/banlist [page]` | Lists permanent bans and temporary bans tracked by SurviveX. | `bl` | `survivex.banlist` |
| `/kick <user> [-r] [reason]` | Disconnects a player. | `eject` | `survivex.kick` + `KickUser` |
| `/tempkick <user> <duration> [reason]` | Temporarily bans and disconnects a player. | `tkick` | `survivex.tempkick` |
| `/mute <user> [duration\|permanent]` | Mutes a player's voice chat. | `vmute` | `survivex.mute` (voice) |
| `/mute status <user>` | Shows a player's voice mute status. | `vmute` | `survivex.mute` (voice) |
| `/unmute <user>` | Lifts a voice mute. | `unvmute` | `survivex.unmute` |
| `/mutelist [page]` | Lists active voice restrictions. | `ml` | `survivex.mutelist` |
| `/gag <user> [duration\|permanent]` | Blocks text chat; blocked normal and global attempts notify the sender. | `gmute` | `survivex.gag` (text) |
| `/gag status <user>` | Shows a player's text chat block status. | `gmute` | `survivex.gag` (text) |
| `/ungag <user>` | Lifts a text chat block. | `ungmute` | `survivex.ungag` |
| `/gaglist [page]` | Lists active text restrictions. | `gl` | `survivex.gaglist` |
| `/warn <user> <reason>` | Records a warning. | `warning` | `survivex.warn` |
| `/warnings <user> [page]` | Lists a player's warnings. | `warns` | `survivex.warnings` |
| `/unwarn <id>` | Removes a warning. | `delwarn` | `survivex.unwarn` |
| `/freeze <user> [duration\|permanent\|off]` | Freezes or releases a player. | `frz` | `survivex.freeze` |
| `/jail <user> [duration\|permanent]` | Jails a player; the sentence and return point survive respawns and block SurviveX travel. | `sendjail` | `survivex.jail` |
| `/setjail [radius]` | Sets the jail location. | `jailset` | `survivex.setjail` |
| `/unjail <user>` | Releases a player from jail. | `releasejail` | `survivex.unjail` |
| `/report <user> <reason>` | Reports a player with a reason of up to 500 characters. | `complaint` | `survivex.report` |
| `/reports [list]` | Lists the latest 10 open reports. | `complaints` | `survivex.reports` |
| `/reports show <id>` | Shows a report. | `complaints` | `survivex.reports` |
| `/reports close <id>` | Closes a report. | `complaints` | `survivex.reports` |

**Communication**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/rules` | Shows the server rules. | `rulebook` | `survivex.rules` |
| `/discord` | Shows the Discord invite. | `dc` | `survivex.discord` |
| `/broadcast <message>` | Sends a server-wide announcement. | `bc`, `announce` | `survivex.broadcast` |
| `/staff` | Lists visible online staff. | `staffonline` | `survivex.staff`; `survivex.staff.receive` marks visible staff |
| `/helpop <text>` | Sends a request to online staff. | `staffhelp` | `survivex.helpop`; delivered to `survivex.staff.receive` |
| `/mail` | Shows the first page of your mail. | `inbox` | `survivex.mail` |
| `/mail list [page]` | Lists your mail by page. | `inbox` | `survivex.mail` |
| `/mail read <id>` | Reads a mail message. | `inbox` | `survivex.mail` |
| `/mail send <player> <message>` | Sends a mail message, including delivery to offline players. | `inbox` | `survivex.mail` |
| `/mail delete <id>` | Deletes a mail message. | `inbox` | `survivex.mail` |
| `/poll [status]` | Shows the active poll status. | `voting` | `survivex.poll` |
| `/poll start <seconds> <question>` | Starts a poll; requires `/vote` and announces `/vote yes` and `/vote no`. | `voting` | `survivex.poll` + `survivex.poll.manage` |
| `/poll cancel` | Cancels the active poll. | `voting` | `survivex.poll` + `survivex.poll.manage` |
| `/vote <yes\|no>` | Votes yes or no in the active poll. | `castvote` | `survivex.vote` |

**Player information and statistics**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/getpos [user]` | Shows coordinates. | `pos`, `coords` | `survivex.getpos`; `survivex.getpos.others` for another player |
| `/near [radius] [user]` | Lists visible players nearby. | `nearby` | `survivex.near`; `survivex.near.others` for another player |
| `/whois <user>` | Shows role, ping and position details. | `inspect` | `survivex.whois` |
| `/ping [user]` | Shows connection latency. | `latency` | `survivex.ping`; `survivex.ping.others` for another player |
| `/seen <user>` | Shows when a player was last online. | `lastseen` | `survivex.seen` |
| `/lastdeath` | Shows your last death location. | `deathpos`, `ld` | `survivex.lastdeath` |
| `/playtime [user]` | Shows total playtime. | `onlinehours`, `pt` | `survivex.playtime`; `survivex.playtime.others` for another player |
| `/session [player]` | Shows current session stats. | `mystats` | `survivex.session`; `survivex.session.others` for another player |
| `/pstats [player]` | Shows kills, deaths and playtime. | `playerstats`, `ps` | `survivex.pstats`; `survivex.pstats.others` for another player |
| `/rank [player]` | Shows leaderboard ranks. | `ranks` | `survivex.rank`; `survivex.rank.others` for another player |
| `/top [zombies\|kills\|deaths\|playtime\|referrals]` | Shows the highest saved scores for a statistic. | `leaderboard` | `survivex.top` |

**Inventory and character**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/item <fullType> [count] [player]` | Gives items to you or another player (up to 100 by default). | `give`, `i` | `survivex.item` |
| `/clearinventory <player>` | Clears a player's inventory. | `ci`, `clearinv` | `survivex.clearinventory` |
| `/repair [hand\|all] [player]` | Repairs a held item or all top-level inventory items. | `fix` | `survivex.repair` |
| `/heal [player]` | Restores full health and clears Knox infection. | — | `survivex.heal` |
| `/infection [player]` | Reports Knox infection status. | — | `survivex.infection`; `survivex.infection.others` for another player |
| `/cure [player]` | Clears Knox infection without healing wounds. | — | `survivex.cure`; `survivex.cure.others` for another player |
| `/feed [player]` | Resets hunger. | `satiate` | `survivex.feed` |
| `/burn <player>` | Sets a player on fire. | `ignite` | `survivex.burn` |
| `/extinguish [player]` | Puts out a player's fire. | `douse` | `survivex.extinguish` |
| `/kill <player>` | Kills a player. | `slay` | `survivex.kill` |
| `/suicide` | Ends your character's life. | `respawnme` | `survivex.suicide` |

**World and cleanup**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/worldinfo` | Shows world age, time, water, power and weather. | `wi` | `survivex.worldinfo` |
| `/chunkinfo` | Shows chunk coordinates, bounds and object counts. | `chi` | `survivex.chunkinfo` |
| `/time [get]` | Shows the world clock. | `clock` | `survivex.time` |
| `/time set <HH:mm>` | Sets the world clock. | `clock` | `survivex.time` + `survivex.time.set` |
| `/day` | Sets the world time to day. | `daytime` | `survivex.day` + `survivex.time.set` |
| `/night` | Sets the world time to night. | `nighttime` | `survivex.night` + `survivex.time.set` |
| `/weather [now]` | Shows current weather. | `forecast` | `survivex.weather` |
| `/weather forecast [0\|1]` | Shows the forecast for today (`0`) or tomorrow (`1`); defaults to tomorrow. | `forecast` | `survivex.weather` |
| `/thunder [user]` | Triggers thunder at a position. | `rumble` | `survivex.thunder` + `StartStopRain` |
| `/cleanitems <radius>` | Removes loose ground items in a radius. | — | `survivex.cleanitems` |
| `/corpses <radius>` | Removes zombie corpses in a radius. | — | `survivex.corpses` |

**Vehicles**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/vehicle` | Inspects your current vehicle or the nearest one within five tiles on your floor. | `veh` | `survivex.vehicle` |
| `/vehicle info [id]` | Shows loaded vehicle details; console/RCON must pass an ID to target a vehicle. | `veh` | `survivex.vehicle` |
| `/vehicle list [page]` | Lists loaded vehicles. | `veh` | `survivex.vehicle` |
| `/vehicle models [search] [page]` | Lists vehicle models, optionally filtered by search. | `veh` | `survivex.vehicle` |
| `/vehicle spawn <model> [player]` | Spawns a vehicle model, optionally for another player; console/RCON must pass a player. | `veh` | `survivex.vehicle` + `survivex.vehicle.spawn` |
| `/vehicle repair [id]` | Repairs a vehicle; console/RCON must pass an ID to target a vehicle. | `veh` | `survivex.vehicle` + `survivex.vehicle.repair` |
| `/vehicle refuel [id]` | Refuels a vehicle; console/RCON must pass an ID to target a vehicle. | `veh` | `survivex.vehicle` + `survivex.vehicle.refuel` |
| `/vehicle flip [id]` | Flips a vehicle; console/RCON must pass an ID to target a vehicle. | `veh` | `survivex.vehicle` + `survivex.vehicle.flip` |
| `/vehicle remove <id>` | Removes a loaded vehicle by ID; console/RCON must pass an ID. | `veh` | `survivex.vehicle` + `survivex.vehicle.remove` |

**Server maintenance**

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/sx info` | Shows plugin info. | `survivex` | `survivex.sx` |
| `/sx commands` | Lists registered SurviveX commands and their aliases. | `survivex` | `survivex.sx` |
| `/sx reload` | Reloads config. | `survivex` | `survivex.sx` + `survivex.sx.reload` |
| `/backup` | Backs up the world and SurviveX progress. | `worldbackup` | `survivex.backup` + `SaveWorld` |
| `/backup status` | Shows backup status. | `worldbackup` | `survivex.backup` + `SaveWorld` |
| `/backup list` | Lists recent backup jobs, their states and completed backups. | `worldbackup` | `survivex.backup`; console/RCON only |
| `/resetchunk [<x> <y> [<x2> <y2>]]` | Queues a map-only chunk reset. | `resetchunks` | `survivex.resetchunk` + `SaveWorld` |
| `/resetchunk status` | Shows the status of the shared chunk reset and restore queue. | `resetchunks` | `survivex.resetchunk` |
| `/resetchunk cancel` | Cancels the current chunk job, whether reset or restore. | `resetchunks` | `survivex.resetchunk` + `SaveWorld` |
| `/restorechunk <backup-id> [<x> <y> [<x2> <y2>]]` | Queues a map-only chunk restore. | `restorechunks` | `survivex.restorechunk` + `SaveWorld` |
| `/restorechunk status` | Shows the status of the shared chunk reset and restore queue. | `restorechunks` | `survivex.restorechunk` |
| `/restorechunk cancel` | Cancels the current chunk job, whether reset or restore. | `restorechunks` | `survivex.restorechunk` + `SaveWorld` |
| `/restart [seconds]` | Schedules a restart, using the configured delay by default. | `reboot` | `survivex.restart` + `QuitWorld` |
| `/restart status` | Shows restart status. | `reboot` | `survivex.restart` + `QuitWorld` |
| `/restart cancel` | Cancels a scheduled restart. | `reboot` | `survivex.restart` + `QuitWorld` |
| `/wipe schedule <ISO-8601-instant>` | Schedules a full wipe. | `worldwipe` | `survivex.wipe` + `QuitWorld` |
| `/wipe status` | Shows wipe status. | `worldwipe` | `survivex.wipe` + `QuitWorld` |
| `/wipe cancel` | Cancels a scheduled wipe. | `worldwipe` | `survivex.wipe` + `QuitWorld` |
| `/wipeinfo` | Shows the wipe schedule. | `nextwipe` | `survivex.wipeinfo` |
| `/countdown <seconds>` | Starts a countdown. | `timer` | `survivex.countdown` |
| `/countdown status` | Shows countdown status. | `timer` | `survivex.countdown` |
| `/countdown cancel` | Cancels the countdown. | `timer` | `survivex.countdown` |
| `/uptime` | Shows server uptime. | `up` | `survivex.uptime` |
| `/performance` | Shows JVM memory and CPU usage. | `perf` | `survivex.performance` |

**Roles and permissions**

Console/RCON bypass permission checks; protected/read-only roles still cannot be modified, and server default roles cannot be deleted.

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/role list` | Lists roles and their parents. | `roles` | `survivex.role` + `survivex.role.list` |
| `/role info <role>` | Shows details for a role. | `roles` | `survivex.role` + `survivex.role.info` |
| `/role create <role>` | Creates a role. | `roles` | `survivex.role` + `survivex.role.create` |
| `/role delete <role>` | Deletes a role. | `roles` | `survivex.role` + `survivex.role.delete` |
| `/role give <player> <role>` | Assigns a role to a player. | `roles` | `survivex.role` + `survivex.role.give` |
| `/role temp <player> <role> <duration>` | Assigns a temporary role to a player. | `roles` | `survivex.role` + `survivex.role.temp` |
| `/role remove <player>` | Resets the player to the default role. | `roles` | `survivex.role` + `survivex.role.remove` |
| `/role grant <role> <permission>` | Grants a permission to a role. | `roles` | `survivex.role` + `survivex.role.grant` |
| `/role revoke <role> <permission>` | Revokes a permission from a role. | `roles` | `survivex.role` + `survivex.role.revoke` |
| `/role parent <role> add <parent>` | Adds a parent role for inheritance. | `roles` | `survivex.role` + `survivex.role.parent` |
| `/role parent <role> remove <parent>` | Removes an inherited parent role. | `roles` | `survivex.role` + `survivex.role.parent` |
| `/role set <role> <color\|description\|prefix\|suffix> <value>` | Changes a role's color, description, prefix or suffix. | `roles` | `survivex.role` + `survivex.role.set` |
| `/role meta <role> <key> [value]` | Sets role metadata, or clears it when value is omitted. | `roles` | `survivex.role` + `survivex.role.meta` |
| `/perm list <account>` | Lists an account's personal permissions. | `perms` | `survivex.perm` + `survivex.perm.list` |
| `/perm grant <account> <node> [duration]` | Grants a personal permission to an account, optionally for a duration. | `perms` | `survivex.perm` + `survivex.perm.grant` |
| `/perm revoke <account> <node>` | Revokes a personal permission from an account. | `perms` | `survivex.perm` + `survivex.perm.revoke` |
| `/perm check <online-player> <node>` | Checks whether an online player has a permission node. | `perms` | `survivex.perm` + `survivex.perm.check` |

**Travel.** `/tpa accept` brings the requester to you. `/tpa accept here` takes you to the sender of `/tpahere`. Moving during the optional delay cancels the transfer by default. Named and default homes share the limit in `travel.homes`. `/back` remembers your last death or teleport origin across respawns, reconnects and restarts; a successful return leaves a new way back. Travel replies name the destination and arrival coordinates. `/tpr` lands only in towns, so the map must define TownZone areas.

**Rewards.** `/kits` shows availability, cooldowns and remaining uses. `/kit starter` claims a kit directly. `/daily` resets at midnight in `daily.timezone`. By default, `/ref <code>` links an inviter during the first 30 minutes of play. After the invitee plays 60 minutes, each player can use `/ref claim`. `/ref list` shows invitees and `/ref info` shows your inviter and reward status. See [config.yml](src/main/resources/config.yml) for promo examples and the six always-on Avrix reward event signatures.

**Moderation.** Temporary sanctions accept `s`, `m`, `h`, `d` and `w`, up to `moderation.max-duration` (`30d` by default). `/unban <user>` removes a temporary ban first if both types apply. `/gag` also blocks outgoing mail. A jail sentence survives respawns and reconnects, keeps its return point and blocks SurviveX travel; blocked normal and global chat attempts notify a gagged player.

**Vehicles.** `/vehicle` inspects your current vehicle or the nearest one within five tiles on your floor. Use the ID from `/vehicle list` for `/vehicle remove <id>`. Passengers move to separate safe tiles and cargo drops nearby, including bags with their contents. If either step fails, the vehicle stays. Moving or coupled vehicles, vehicles carrying animals and vehicles with a key in the door cannot be removed.

**Cleanup.** `/corpses` and `/cleanitems` affect loaded tiles on your floor within a radius of 1–50 tiles, up to 500 removals per call. Player bodies, unmarked corpses, furniture and nonempty bags are skipped.

**Server maintenance.**

- `/time set`, `/day` and `/night` require an empty server. `/restart` shuts down the process; enable `restart.supervisor-enabled` and use an external supervisor to start it again.
- `/backup` saves a world ZIP and a separate SQLite snapshot under `<cachedir>/backups/survivex/<id>/`. Live snapshots can differ slightly in time.
- Chunk jobs replace only map files at the next start and keep the originals. Use chunk coordinates `floor(tile / 8)` (required from console/RCON). `/restorechunk` accepts a backup UUID, `period:N`, `startup:N` or `version:N`. Wait for `pending` in `/restorechunk status` before restarting.
- `/wipe schedule <ISO-8601-instant>` schedules shutdown. The next start archives the old world and resets characters and seasonal progress. Accounts, permissions, moderation, mail, kit and promo definitions survive. Wipes and chunk jobs cannot be pending together.

## ⚖️ License
This project is licensed under the [MIT License](./LICENSE).
