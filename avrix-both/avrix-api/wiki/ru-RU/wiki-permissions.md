# 🔑 Права и роли

[← Главная](wiki-main.md) · [Команды](wiki-commands.md) · [События](wiki-events.md) · [English](../en-US/wiki-permissions.md)

- [Настроить группу для игроков](#player-groups)
- [Выдать и отозвать доступ из плагина](#grant-and-revoke)
- [Проверить право в обработчике](#check-access)
- [Записать изменения в журнал](#change-log)

<a name="player-groups"></a>

## 👥 Настроить группу для игроков

Откройте `plugins/avrix-api/permissions.yml`. Добавьте группу в `groups`, а игрока — в `users`. Например, группе
строителей можно дать право на команды строительства, не выдавая ей остальные возможности администратора:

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

Для игрока можно указать имя или SteamID64. `parents` наследует кастомные права и метаданные; нативные возможности
PZ задаются отдельно в `capabilities`. Явный запрет `-example.build.reset` перекрывает `example.build.*`.

Чтобы применить изменения на работающем сервере, вызовите `PermissionsManager.loadPermissionsConfig()` на
серверном тике и проверьте результат `boolean`. Привязка `users.<id>.group` применяется при входе и reload,
сохраняя постоянное назначение в SQLite. Явная временная роль из API имеет приоритет при входе.

<a name="grant-and-revoke"></a>

## 🧰 Выдать и отозвать доступ из плагина

Для разового события выдайте право на выходные или назначьте игроку роль с известной ролью возврата:

```java
import com.avrix.api.permissions.PermissionsManager;
import java.util.concurrent.TimeUnit;

PermissionsManager.grantPermissionToPlayer("Survivor", "example.event.enter", 2, TimeUnit.DAYS);
PermissionsManager.assignTemporaryRole("Survivor", "builders", 2, TimeUnit.DAYS, "user");
```

- `assignRole("Survivor", "user")` задаёт постоянную роль и отменяет временное назначение.
- `revokePermissionFromPlayer("Survivor", "example.event.enter")` снимает выдачу API.
- `clearPlayerPermissions("Survivor")` снимает все выдачи API для этого идентификатора. Для снятия права из YAML
  удалите его в файле и примените конфигурацию.
- `getPlayerPermissionEntries("Survivor")` показывает активные прямые записи и их сроки, в том числе явные запреты.

Проверяйте результат непосредственно у операции выдачи: например, неизвестная роль или ошибка записи могут дать
`false`. Истёкшие записи очищаются на серверном тике, в том числе на пустом сервере.

<a name="check-access"></a>

## 🛂 Проверить право в обработчике

В обработчике строительства проверяйте право у того игрока, который запросил действие:

```java
import com.avrix.api.permissions.PermissionsManager;

if (!PermissionsManager.hasPermission(player, "example.build.place")) {
    return "Building is unavailable for your role.";
}
```

Для действия, относящегося к механике самой игры, используйте нативную проверку, например
`PermissionsManager.hasCapability(player, Capability.AdminChat)`. Группа, персональная выдача и нативная
возможность — разные способы настройки доступа.

<a name="change-log"></a>

## 📝 Записать изменения в журнал

Зарегистрируйте обработчик через `EventManager.register(listener)` при инициализации плагина и вызовите
`EventManager.unregister(listener)` при завершении. Следующий обработчик пишет в журнал смену роли игрока и сводку
изменений в списке ролей:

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

| Событие | Аргументы по порядку | Когда использовать |
|---|---|---|
| `AvrixEvents.PLAYER_ROLE_ASSIGNED` (`Avrix_PlayerRoleAssigned`) | `IsoPlayer` (не `null`), прежняя `Role` (может быть `null`), новая `Role`, `PlayerRoleChange` | Роль онлайн-игрока фактически изменилась: например, после штатной команды, YAML или истечения. |
| `AvrixEvents.PERMISSION_GRANTED` (`Avrix_PermissionGranted`) | Идентификатор `String`, узел `String`, `Instant` истечения (или `null` для бессрочной выдачи), `PermissionChange` | Появилась или изменилась прямая выдача. |
| `AvrixEvents.PERMISSION_REVOKED` (`Avrix_PermissionRevoked`) | Идентификатор `String`, узел `String`, `PermissionChange` | Прямая выдача отозвана, очищена, истекла или удалена из YAML. |
| `AvrixEvents.ROLE_DEFINITIONS_CHANGED` | `RoleDefinitionsChange` | Загрузился или изменился реестр: например, администратор отредактировал роль или reload изменил несколько ролей сразу. |

Обработчик может принимать только прежние аргументы. Для аудита стабильных значений используйте контекст: в нём
имена ролей — строки, а не изменяемые игровые объекты. `PERSISTED` означает подтверждённую запись SQLite,
`RUNTIME_ONLY` — изменение только в памяти, `UNKNOWN` — сохранение не подтверждено. Штатное сохранение реестра без
изменений не даёт уведомления; прямое редактирование объекта роли учитывается при сохранении через API.
Загрузка сохранённых персональных выдач из SQLite не считается новой выдачей. Офлайн-назначение и продление
срока без смены самой роли не вызывают событие назначения роли онлайн-игроку.
