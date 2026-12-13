<div align="center"><h1>SurviveX</h1></div>
<p align="center"><img src="src/main/resources/icon.png" alt="SurviveX icon" width="96"></p>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.22+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-server-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.0+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.7.0+-blue">
</p>

Server-side command suite for travel, moderation, kits, rewards, vehicles, backups and world maintenance.

Place the Avrix API and `survivex-<version>.jar` in `plugins/` while the server is stopped, then start it through Avrix; `config.yml` is generated during initialization before the world loads.

After the first start, edit `plugins/survivex/config.yml`. Run `/sx reload` to apply changes to `commands`, `custom-commands` and `messages`. Restart for other settings. The [default configuration](src/main/resources/config.yml) includes examples of custom text commands, chat tags, kits and rewards.

Grant permissions through Avrix API (`plugins/avrix-api/permissions.yml`, `/role` or `/perm`). Aliases share the base permission. Setting `permission: ""` removes only that check; additional action permissions and game capabilities still apply to players. Each server and world pair stores its data in `plugins/survivex/survivex-<UUID>.db` (SQLite).

Use `/help <command>` for a description or `/<command> help` for syntax. Angle brackets mark required arguments and square brackets mark optional ones.

| Syntax | Description | Aliases | Default permission |
| --- | --- | --- | --- |
| `/back` | Returns to your last death or previous teleport origin. | `tback`, `b` | `survivex.back` |
| `/backup [status\|list]` | Backs up the world and SurviveX progress or shows backup status. | `worldbackup` | `survivex.backup` + `SaveWorld` to create or check status; `list` console/RCON only |
| `/ban <user> [reason]` | Permanently bans a player. | `permaban` | `survivex.ban` |
| `/banlist [page]` | Lists permanent bans and temporary bans tracked by SurviveX. | `bl` | `survivex.banlist` |
| `/broadcast <message>` | Sends a server-wide announcement. | `bc`, `announce` | `survivex.broadcast` |
| `/burn <player>` | Sets a player on fire. | `ignite` | `survivex.burn` |
| `/chunkinfo` | Shows chunk coordinates, bounds and object counts. | `chi` | `survivex.chunkinfo` |
| `/cleanitems <radius>` | Removes loose ground items in a radius. | — | `survivex.cleanitems` |
| `/clearinventory <player>` | Clears a player's inventory. | `ci`, `clearinv` | `survivex.clearinventory` |
| `/corpses <radius>` | Removes zombie corpses in a radius. | — | `survivex.corpses` |
| `/countdown <seconds\|cancel\|status>` | Starts, stops or reports a countdown. | `timer` | `survivex.countdown` |
| `/createkit <name> [cooldown=SECONDS] [uses=COUNT] [permission=NODE]` | Creates a kit from your inventory. | `makekit`, `ck` | `survivex.createkit` |
| `/createpromo <code> <kit\|permission\|event> <value> [uses=N] [per-account=N] [expires=7d] [duration=30d]` | Creates a promotional code. | `promocreate`, `addpromo`, `cpr` | `survivex.createpromo`; console/RCON allowed |
| `/cure [player]` | Clears Knox infection without healing wounds. | — | `survivex.cure`; `survivex.cure.others` for another player |
| `/daily [info]` | Claims or inspects the daily reward. | `dailyreward` | `survivex.daily` |
| `/day` | Sets the world time to day. | `daytime` | `survivex.day` + `survivex.time.set` |
| `/delhome [name]` | Deletes a saved home. | `delhomepoint`, `dh` | `survivex.delhome` |
| `/delhomeother <player> [name]` | Deletes another account's home. | `dho` | `survivex.delhomeother` |
| `/delkit <name>` | Disables a kit for this world. | `removekit`, `dk` | `survivex.delkit` |
| `/delpromo <code>` | Disables a promo code. | `removepromo`, `dpr` | `survivex.delpromo` |
| `/delspawn` | Removes the server spawn. | `delspawnpoint`, `dsp` | `survivex.delspawn` |
| `/delwarp <name>` | Removes a warp. | `removewarp`, `dw` | `survivex.delwarp` |
| `/discord` | Shows the Discord invite. | `dc` | `survivex.discord` |
| `/extinguish [player]` | Puts out a player's fire. | `douse` | `survivex.extinguish` |
| `/feed [player]` | Resets hunger. | `satiate` | `survivex.feed` |
| `/freeze <user> [duration\|permanent\|off]` | Freezes or releases a player. | `frz` | `survivex.freeze` |
| `/gag <user> [duration\|permanent] \| status <user>` | Blocks text chat; blocked normal and global attempts notify the sender. | `gmute` | `survivex.gag` (text) |
| `/gaglist [page]` | Lists active text restrictions. | `gl` | `survivex.gaglist` |
| `/getpos [user]` | Shows coordinates. | `pos`, `coords` | `survivex.getpos`; `survivex.getpos.others` for another player |
| `/heal [player]` | Restores full health and clears Knox infection. | — | `survivex.heal` |
| `/helpop <text>` | Sends a request to online staff. | `staffhelp` | `survivex.helpop`; delivered to `survivex.staff.receive` |
| `/home [name]` | Teleports to a saved home. | `thome`, `h` | `survivex.home` |
| `/homeother <player> [name]` | Teleports to another account's home. | `ho` | `survivex.homeother` |
| `/homes` | Lists all your homes. | `myhomes`, `hs` | `survivex.homes` |
| `/infection [player]` | Reports Knox infection status. | — | `survivex.infection`; `survivex.infection.others` for another player |
| `/item <fullType> [count] [player]` | Gives items to you or another player (up to 100 by default). | `give`, `i` | `survivex.item` |
| `/jail <user> [duration\|permanent]` | Jails a player; the sentence and return point survive respawns and block SurviveX travel. | `sendjail` | `survivex.jail` |
| `/kick <user> [-r] [reason]` | Disconnects a player. | `eject` | `survivex.kick` + `KickUser` |
| `/kill <player>` | Kills a player. | `slay` | `survivex.kill` |
| `/kit <id> \| /kit [list] \| /kit info <id> \| /kit claim <id>` | Lists, inspects or claims kits. | `kits`, `loadout` | `survivex.kit`; per-kit `permission` (e.g. `survivex.kit.vip`) |
| `/lastdeath` | Shows your last death location. | `deathpos`, `ld` | `survivex.lastdeath` |
| `/mail [list [page]\|read <id>\|send <player> <message>\|delete <id>]` | Manages personal mail, including delivery to offline players. | `inbox` | `survivex.mail` |
| `/mute <user> [duration\|permanent] \| status <user>` | Mutes voice chat or shows its status. | `vmute` | `survivex.mute` (voice) |
| `/mutelist [page]` | Lists active voice restrictions. | `ml` | `survivex.mutelist` |
| `/near [radius] [user]` | Lists visible players nearby. | `nearby` | `survivex.near`; `survivex.near.others` for another player |
| `/night` | Sets the world time to night. | `nighttime` | `survivex.night` + `survivex.time.set` |
| `/performance` | Shows JVM memory and CPU usage. | `perf` | `survivex.performance` |
| `/perm list <account> \| perm grant <account> <node> [duration] \| perm revoke <account> <node> \| perm check <online-player> <node>` | Manages personal permissions. | `perms` | `survivex.perm`; `survivex.perm.<action>` |
| `/ping [user]` | Shows connection latency. | `latency` | `survivex.ping`; `survivex.ping.others` for another player |
| `/playtime [user]` | Shows total playtime. | `onlinehours`, `pt` | `survivex.playtime`; `survivex.playtime.others` for another player |
| `/poll [status\|start <seconds> <question>\|cancel]` | Shows, starts or cancels a poll; start requires `/vote` and announces `/vote yes` and `/vote no`. | `voting` | `survivex.poll`; `survivex.poll.manage` for start/cancel |
| `/promo <code>` | Redeems a promotional code. | `redeem` | `survivex.promo` |
| `/promoinfo <code>` | Shows promo code details. | `codeinfo`, `pi` | `survivex.promoinfo` |
| `/promolog <code> [page]` | Shows promo redemption history. | `redemptions` | `survivex.promolog` |
| `/promos [page]` | Lists promotional codes. | `promolist` | `survivex.promos` |
| `/pstats [player]` | Shows kills, deaths and playtime. | `playerstats`, `ps` | `survivex.pstats`; `survivex.pstats.others` for another player |
| `/rank [player]` | Shows leaderboard ranks. | `ranks` | `survivex.rank`; `survivex.rank.others` for another player |
| `/ref [code\|claim\|list [page]\|info]` | Shows referral status, links an inviter or claims a reward. | `referral` | `survivex.ref` |
| `/refstats [player]` | Shows referral statistics. | `invites`, `rs` | `survivex.refstats` |
| `/renamehome <old> <new>` | Renames one of your homes. | `rh` | `survivex.renamehome` |
| `/repair [hand\|all] [player]` | Repairs a held item or all top-level inventory items. | `fix` | `survivex.repair` |
| `/report <user> <reason>` | Reports a player with a reason of up to 500 characters. | `complaint` | `survivex.report` |
| `/reports [list\|show <id>\|close <id>]` | Lists the latest 10 open reports, shows or closes a report. | `complaints` | `survivex.reports` |
| `/resetchunk [<x> <y> [<x2> <y2>]] \| status \| cancel` | Queues a map-only chunk reset. | `resetchunks` | `survivex.resetchunk` + `SaveWorld` to queue/cancel |
| `/resetcooldowns <player> <all\|kit [id]\|command [subcommand]>` | Clears active command cooldowns and kit claim delays without resetting kit uses. | `resetcooldown`, `rcd` | `survivex.resetcooldowns` |
| `/resetkit <player> <name>` | Resets a kit's uses and cooldown. | `clearkituses`, `rk` | `survivex.resetkit` |
| `/restart [status\|cancel\|<seconds>]` | Schedules, cancels or reports a restart. | `reboot` | `survivex.restart` + `QuitWorld` |
| `/restorechunk <backup-id> [<x> <y> [<x2> <y2>]] \| status \| cancel` | Queues a map-only chunk restore. | `restorechunks` | `survivex.restorechunk` + `SaveWorld` to queue/cancel |
| `/role list \| info <role> \| create <role> \| delete <role> \| give <player> <role> \| temp <player> <role> <duration> \| remove <player> \| grant\|revoke <role> <permission> \| parent <role> add\|remove <parent> \| set <role> color\|description\|prefix\|suffix <value> \| meta <role> <key> [value]` | Manages roles, inheritance and assignments; console/RCON bypass permission checks and system-role restrictions. | `roles` | `survivex.role`; `survivex.role.<action>` |
| `/rules` | Shows the server rules. | `rulebook` | `survivex.rules` |
| `/safehouse [info\|members]` | Shows safehouse info or members. | `sh`, `shelter` | `survivex.safehouse` |
| `/seen <user>` | Shows when a player was last online. | `lastseen` | `survivex.seen` |
| `/session [player]` | Shows current session stats. | `mystats` | `survivex.session`; `survivex.session.others` for another player |
| `/sethome [name]` | Saves your position as a home. | `sethomepoint`, `seth` | `survivex.sethome` |
| `/setjail [radius]` | Sets the jail location. | `jailset` | `survivex.setjail` |
| `/setspawn` | Saves the server spawn at your position. | `setspawnpoint`, `ssp` | `survivex.setspawn` |
| `/setwarp <name>` | Saves a warp at your position. | `addwarp`, `sw` | `survivex.setwarp` |
| `/shome` | Teleports to your safehouse. | `safehome` | `survivex.shome` |
| `/spawn` | Teleports to the server spawn. | `tsp`, `sp` | `survivex.spawn` |
| `/staff` | Lists visible online staff. | `staffonline` | `survivex.staff`; `survivex.staff.receive` marks visible staff |
| `/suicide` | Ends your character's life. | `respawnme` | `survivex.suicide` |
| `/sx [info\|commands\|reload]` | Shows info or commands, or reloads config. | `survivex` | `survivex.sx`; `survivex.sx.reload` for reload |
| `/tempban <user> <duration> [reason]` | Temporarily bans a player. | `tban` | `survivex.tempban` |
| `/tempkick <user> <duration> [reason]` | Temporarily bans and disconnects a player. | `tkick` | `survivex.tempkick` |
| `/thunder [user]` | Triggers thunder at a position. | `rumble` | `survivex.thunder` + `StartStopRain` |
| `/time [get\|set <HH:mm>]` | Shows or sets the world clock. | `clock` | `survivex.time`; `survivex.time.set` for set |
| `/top [zombies\|kills\|deaths\|playtime\|referrals]` | Shows the highest saved scores for a statistic. | `leaderboard` | `survivex.top` |
| `/tpa <user>\|accept [here]\|deny\|cancel` | Sends, accepts, denies or cancels a teleport request. | `call`, `tprequest` | `survivex.tpa` |
| `/tpahere <user>\|cancel` | Asks a player to teleport to you. | `callhere`, `tpah` | `survivex.tpahere` |
| `/tphere <user>` | Teleports a player to you. | `bring`, `tph` | `survivex.tphere` |
| `/tpoffline <player>` | Teleports to an offline player's last saved position. | `tpo` | `survivex.tpoffline` |
| `/tpr` | Teleports you to a safe outdoor spot in a random town. | `tprandom`, `rtp`, `wild` | `survivex.tpr` |
| `/unban <user> [temp\|permanent]` | Lifts a temporary or permanent ban. | `pardon` | `survivex.unban` |
| `/ungag <user>` | Lifts a text chat block. | `ungmute` | `survivex.ungag` |
| `/unjail <user>` | Releases a player from jail. | `releasejail` | `survivex.unjail` |
| `/unmute <user>` | Lifts a voice mute. | `unvmute` | `survivex.unmute` |
| `/unstuck` | Moves you to a nearby safe spot. | `stuck` | `survivex.unstuck` |
| `/unwarn <id>` | Removes a warning. | `delwarn` | `survivex.unwarn` |
| `/uptime` | Shows server uptime. | `up` | `survivex.uptime` |
| `/vehicle list [page] \| models [search] [page] \| spawn <model> [player] \| info\|repair\|refuel\|flip [id] \| remove <id>` | Lists, inspects, spawns or manages vehicles. | `veh` | `survivex.vehicle`; `survivex.vehicle.<action>` for spawn/repair/refuel/flip/remove |
| `/vote <yes\|no>` | Votes yes or no in the active poll. | `castvote` | `survivex.vote` |
| `/warn <user> <reason>` | Records a warning. | `warning` | `survivex.warn` |
| `/warnings <user> [page]` | Lists a player's warnings. | `warns` | `survivex.warnings` |
| `/warp [list\|name]` | Teleports to a warp or lists warps. | `twarp`, `wp` | `survivex.warp` |
| `/warpinfo <name>` | Shows a warp's coordinates. | `wpi` | `survivex.warpinfo` |
| `/weather [now\|forecast [0\|1]]` | Shows current weather or forecast. | `forecast` | `survivex.weather` |
| `/whois <user>` | Shows role, ping and position details. | `inspect` | `survivex.whois` |
| `/wipe schedule <ISO-8601-instant>\|cancel\|status` | Schedules, cancels or reports a full wipe. | `worldwipe` | `survivex.wipe` + `QuitWorld` |
| `/wipeinfo` | Shows the wipe schedule. | `nextwipe` | `survivex.wipeinfo` |
| `/worldinfo` | Shows world age, time, water, power and weather. | `wi` | `survivex.worldinfo` |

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
