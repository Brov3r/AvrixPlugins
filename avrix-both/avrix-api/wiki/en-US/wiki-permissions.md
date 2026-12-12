# 🔑 Permissions and roles

[← Main](wiki-main.md) · [Commands](wiki-commands.md) · [Events](wiki-events.md) · [Русский](../ru-RU/wiki-permissions.md)

- [Set up a player group](#player-groups)
- [Grant and revoke access from a plugin](#grant-and-revoke)
- [Check a permission in a handler](#check-access)
- [Log changes](#change-log)

<a name="player-groups"></a>

## 👥 Set up a player group

Open `plugins/avrix-api/permissions.yml`. Add the group under `groups` and the player under `users`. For example,
builders can use construction commands without receiving the rest of the administrator's capabilities:

```yaml
groups:
  builders:
    parents: [user]
    permissions:
      - "example.build.*"
      - "-example.build.reset"

users:
  "Survivor":
    group: builders
    permissions: ["example.backpack.use"]
```

You can identify a player by username or SteamID64. `parents` inherits custom permissions and metadata; set native
PZ capabilities separately under `capabilities`. The explicit denial `-example.build.reset` overrides
`example.build.*`.

To apply changes on a running server, call `PermissionsManager.loadPermissionsConfig()` on the server tick and
check the returned `boolean`. A `users.<id>.group` binding applies at login and reload without replacing the
permanent assignment in SQLite. An explicit temporary role granted through the API takes priority at login.

<a name="grant-and-revoke"></a>

## 🧰 Grant and revoke access from a plugin

For a weekend event, grant a permission for two days or assign a role with a known fallback:

```java
import com.avrix.api.permissions.PermissionsManager;
import java.util.concurrent.TimeUnit;

PermissionsManager.grantPermissionToPlayer("Survivor", "example.event.enter", 2, TimeUnit.DAYS);
PermissionsManager.assignTemporaryRole("Survivor", "builders", 2, TimeUnit.DAYS, "user");
```

- `assignRole("Survivor", "user")` sets a permanent role and clears the temporary assignment.
- `revokePermissionFromPlayer("Survivor", "example.event.enter")` removes the API grant.
- `clearPlayerPermissions("Survivor")` clears all API grants for that identifier. To remove a YAML grant,
  delete it from the file and apply the configuration.
- `getPlayerPermissionEntries("Survivor")` shows active direct grants and their expiry times, including denials.

Check the result of the operation itself: for example, an unknown role or a failed write can return `false`.
Expired records are cleaned up on the server tick, including when the server is empty.

<a name="check-access"></a>

## 🛂 Check a permission in a handler

In a construction handler, check the player who requested the action:

```java
import com.avrix.api.permissions.PermissionsManager;

if (!PermissionsManager.hasPermission(player, "example.build.place")) {
    return "Building is unavailable for your role.";
}
```

For game-native behavior, use a capability check such as `PermissionsManager.hasCapability(player, Capability.AdminChat)`.
Group permissions, personal grants, and native capabilities are separate ways to configure access.

<a name="change-log"></a>

## 📝 Log changes

Call `EventManager.register(listener)` when your plugin initializes and `EventManager.unregister(listener)` when
it shuts down. This listener logs changes to a player's role and summaries of registry changes:

```java
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.permissions.PermissionEvents.PlayerRoleChange;
import com.avrix.api.permissions.PermissionEvents.RoleDefinitionsChange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;

final class PermissionsLog {
    private static final Logger LOGGER = LoggerFactory.getLogger(PermissionsLog.class);

    @SubscribeEvent(AvrixEvents.PLAYER_ROLE_ASSIGNED)
    void onAssignment(IsoPlayer player, Role previous, Role current, PlayerRoleChange change) {
        LOGGER.info("{}: {} → {} ({}, {}, {})", change.identifier(), change.previousRole(),
                change.newRole(), change.source(), change.reason(), change.persistence());
    }

    @SubscribeEvent(AvrixEvents.ROLE_DEFINITIONS_CHANGED)
    void onRegistryChange(RoleDefinitionsChange change) {
        LOGGER.info("Roles: added {}, updated {}, removed {}", change.added(), change.updated(), change.removed());
    }
}
```

| Event | Arguments in order | When to use it |
|---|---|---|
| `AvrixEvents.PLAYER_ROLE_ASSIGNED` (`Avrix_PlayerRoleAssigned`) | Non-null `IsoPlayer`, previous `Role` (may be `null`), new `Role`, `PlayerRoleChange` | An online player's role changed: for example, after a native command, a YAML change, or expiry. |
| `AvrixEvents.PERMISSION_GRANTED` (`Avrix_PermissionGranted`) | `String` identifier, `String` node, expiry `Instant` (or `null` for a permanent grant), `PermissionChange` | A direct grant was added or changed. |
| `AvrixEvents.PERMISSION_REVOKED` (`Avrix_PermissionRevoked`) | `String` identifier, `String` node, `PermissionChange` | A direct grant was revoked, cleared, expired, or removed from YAML. |
| `AvrixEvents.ROLE_DEFINITIONS_CHANGED` | `RoleDefinitionsChange` | The registry loaded or changed: for example, an administrator edited a role or a reload changed several roles together. |

Listeners can keep accepting only the original arguments. For stable audit values, use the context: role names there
are strings rather than mutable game objects. `PERSISTED` means the SQLite write is confirmed, `RUNTIME_ONLY` means
the change is in memory, and `UNKNOWN` means persistence was not confirmed. An unchanged native save does not send
a notification; a direct edit to a role object is picked up when it is saved through the API.
Reading stored grants from SQLite does not count as a new grant. An offline assignment or an extension that leaves
the role itself unchanged does not fire an online role assignment event.
