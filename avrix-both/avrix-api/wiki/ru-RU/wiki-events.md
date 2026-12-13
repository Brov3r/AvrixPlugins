[Главная](../wiki-language.md) > [Документация](wiki-main.md) > Игровые события

## 🏃 Игровые события

### 👋 Записать вход игрока в журнал сервера

Используйте `JoinLogPlugin` как точку входа плагина. В `onInitialize` передайте `PluginData` первым аргументом
`register`: он будет владельцем подписок. В `onShutdown` передайте тот же объект в `unregisterAll`, чтобы снять
все подписки владельца.

```java
package com.example.plugin;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

public final class JoinLogPlugin implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(JoinLogPlugin.class);
    private PluginData owner;

    @Override
    public void onInitialize(PluginData pluginData) {
        owner = pluginData;
        EventManager.register(owner, this);
    }

    @Override
    public void onShutdown() {
        EventManager.unregisterAll(owner);
    }

    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    private void onPlayerConnected(IsoPlayer player) {
        LOGGER.info("Player {} joined the world", player.getUsername());
    }
}
```

Когда `Alice` войдёт в мир на выделенном сервере, в журнале появится `Player Alice joined the world`.
Если общий владелец вам не нужен, можно использовать `register(listener)` и
`unregister(listener)` с тем же экземпляром слушателя.

---

### 🔌 Отследить сеанс и понять причину отключения

На выделенном сервере одно UDP-соединение может обслуживать нескольких локальных игроков. Храните данные
персонажа отдельно от данных соединения:

- **Персонаж:** создайте запись по `Avrix_PlayerConnected`, когда персонаж уже в мире. Удалите её по
  `Avrix_PlayerDisconnect` (`IsoPlayer`, `IConnection`), пока игра ещё не убрала персонажа из мира.
- **Соединение:** `Avrix_ClientConnect` (`UdpConnection`, `ServerWorldDatabase.LogonResult`) приходит после
  выделения слота, ещё до входа персонажа в мир. Освобождайте общие ресурсы по `Avrix_ClientDisconnect`
  (`UdpConnection`, `String reason`), перед очисткой соединения.

Для журнала модерации или статистики подключений возьмите событие, которое описывает решение сервера:

| Что считать | Событие и контекст |
|:------------|:------------------|
| Принудительное отключение администратором | `Avrix_PlayerKicked` → `PlayerKickedEvent`. В `targetUsername()` указан выбранный игрок, а в `affectedSlots()` — кто делит с ним соединение. Например, при кике Alice вместе с ней может отключиться Bob. Запишите один кик, а очистку оставьте обработчикам отключения. |
| Ранний отказ во входе | `Avrix_ConnectionRejected` → `ConnectionRejectedEvent`. Группируйте известные отказы, например переполнение или закрытие сервера, по `reason()` и `scope()`. При `LOCAL_SLOT` временный бан может не пустить второго локального игрока, пока основной остаётся в игре. Некоторые низкоуровневые отказы не доходят до этих проверок. |
| Сервер закрывает уже принятое соединение | `Avrix_ServerDisconnectRequested` → `ServerDisconnectRequestedEvent`. При закрытии сервера этот путь передаёт `SERVER_CLOSED` и затронутые слоты. Записывайте решение в журнал, а ресурсы освобождайте по `Avrix_ClientDisconnect`. |

Все три типа находятся в `com.avrix.api.network`. События сообщают об отказе или запросе на отключение,
но не подтверждают, что соединение уже очищено. Бан игрока, который сейчас в игре, тоже может привести к
`Avrix_PlayerKicked`: по событию нельзя узнать, какая команда или действие вызвали кик. Если запрос обработан
вне серверного потока, уведомление ставится в очередь на этот поток. Для статуса на клиенте используйте нативные
события подключения ниже, а для диагностики сетевого обмена —
[просмотр нативных пакетов](wiki-network.md#-посмотреть-нативные-пакеты).

### 🔎 Наблюдать за чатом, PvP-смертями, переносом предметов и двигателем

**Посчитать сообщения, не собирая переписку.** В обработчике `Avrix_ChatMessageRouted` принимайте
`com.avrix.api.chat.ChatMessageRouted` и группируйте сообщения по `source()` и `channel()`. Событие показывает,
что сообщение прошло серверную маршрутизацию. По нему нельзя узнать, получил ли сообщение клиент.
У сообщений игроков `author()` и `text()` доступны только для `general`, `say` и `shout`; у шёпота,
чата фракции и других закрытых каналов оба поля пусты (`null`).
У серверных объявлений свой источник. Пример журнала без текста и список охваченных маршрутов есть в разделе
[о командах и чате](wiki-commands.md#watch-chat).

**Записать, кому игра приписала смерть.** Для журнала PvP на сервере или разбора смертей в одиночной игре
подпишитесь на `Avrix_PlayerDeathAttributed`. Второй аргумент может быть `null` или ссылкой на персонажа,
который не является игроком. В журнале PvP также отсекайте животных и случаи, когда игра указала саму жертву.
Для локального экрана смерти подойдёт `OnPlayerDeath`, для общей реакции на смерть — `OnCharacterDeath`.
Если считать одну смерть по двум сигналам, она может попасть в статистику дважды. Атрибуция не показывает,
кто нанёс больше всего урона или заслужил награду.

Добавьте в зарегистрированный слушатель с SLF4J-логгером `LOGGER` эти методы и импорты
`zombie.characters.IsoPlayer`, `zombie.characters.IsoGameCharacter`, `zombie.characters.animals.IsoAnimal`,
`com.avrix.api.events.ItemTransferEvent`:

```java
@SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
private void onDeathAttributed(IsoPlayer victim, IsoGameCharacter killer) {
    if (killer instanceof IsoPlayer attacker && attacker != victim && !(attacker instanceof IsoAnimal)) {
        LOGGER.info("PvP death: victim={}, attributedTo={}", victim.getUsername(), attacker.getUsername());
    }
}

@SubscribeEvent(AvrixEvents.ITEM_TRANSFERRED)
private void onItemTransferred(ItemTransferEvent transfer) {
    LOGGER.debug("Item {} moved by {}: {} -> {}", transfer.itemId(), transfer.player().getUsername(),
            transfer.source().type(), transfer.destination().type());
}
```

**Записать фактический перенос предмета.** `Avrix_ItemTransferred` проверяет итог обычной Java-транзакции на
сервере: предмет исчез из исходного места и оказался в новом. По `source()` и `destination()` можно отличить
подбор с пола от переноса между контейнерами. У точки на полу может быть клетка без контейнера; если эти ссылки
присутствуют, они указывают на игровые объекты. Скопируйте нужные значения, прежде чем передавать работу в другой
поток. Для реакции на нужную Lua-транзакцию используйте `OnProcessTransaction`: переносы, обработанные Lua,
и прямые правки инвентаря не входят в область `Avrix_ItemTransferred`.

**Посчитать фактические запуски двигателя.** Обработчик `Avrix_VehicleEngineStateChanged` принимает
`BaseVehicle`, `BaseVehicle.engineStateTypes previous`, `BaseVehicle.engineStateTypes current` и
`VehicleEngineStateChangeReason` (типы находятся в `zombie.vehicles`). Для счётчика запусков берите переходы
в `Running`: `Starting` обозначает ещё только попытку. Причина может быть `null`, поэтому сам переход
определяйте по состояниям. Событие работает на сервере и в одиночной игре. Оно не сообщает об обновлениях
состояния двигателя, полученных по сети на клиенте.

<a name="group-changes"></a>

### 🏘️ Обновить карту или список участников после изменения группы

На выделенном сервере `Avrix_SafehouseChanged` передаёт один `SafehouseChange`, а `Avrix_FactionChanged` —
один `FactionChange` (оба типа из `com.avrix.api.events`). Обработчики вызываются на следующем игровом тике.
Используйте неизменяемые снимки на момент операции: к вызову обработчика состояние группы может снова измениться.

При создании `previous()` равен `null`; при удалении `current()` равен `null`, в том числе когда убежище
исчезло по истечении срока неактивности (`EXPIRED`). При обновлении есть оба снимка. `actor()` — имя инициатора,
если оно известно, иначе `null`. Владелец указан отдельно, в снимке; в `members()` он не входит. События
сообщают об изменениях реестра, которые отслеживают игровые перехваты и утилиты. Начальный состав они не
передают, запись на диск не подтверждают.

Например, обновляйте данные карты по ID убежища, а при переименовании фракции записывайте её имена и, если
известен, инициатора. Добавьте код в зарегистрированный слушатель с SLF4J-логгером `LOGGER` и импортируйте
`SafehouseChange`, `FactionChange`, `java.util.Map` и `java.util.HashMap`. Если на карте должны быть и уже
существующие убежища, сначала заполните её из реестра на игровом потоке.

```java
private final Map<Integer, SafehouseChange.Snapshot> mapSafehouses = new HashMap<>();

@SubscribeEvent(AvrixEvents.SAFEHOUSE_CHANGED)
private void onSafehouseChanged(SafehouseChange change) {
    if (change.current() == null) {
        mapSafehouses.remove(change.previous().onlineId());
    } else {
        mapSafehouses.put(change.current().onlineId(), change.current());
    }
}

@SubscribeEvent(AvrixEvents.FACTION_CHANGED)
private void onFactionChanged(FactionChange change) {
    var before = change.previous();
    var after = change.current();
    if (before != null && after != null && !before.name().equals(after.name())) {
        LOGGER.info("Faction renamed: {} -> {} (by {})", before.name(), after.name(),
                change.actor() == null ? "unknown" : change.actor());
    }
}
```

Как менять состав и проверять владельца, см. в разделе [об убежищах и фракциях](wiki-utils.md#manage-groups).

### 💾 Измерить сохранение и подготовиться к остановке сервера

- **Измерить время сохранения на сервере.** `Avrix_ServerSavePhase` передаёт `ServerSavePhaseEvent` из
  `com.avrix.api.events`. У `STARTED` длительность равна нулю; `RETURNED` приходит после нормального возврата
  с длительностью в `elapsedNanos()`. Разделяйте обычные сохранения (`shutdown() == false`, например
  автосохранение или `/save`) и финальное (`true`); отличить автосохранение от `/save` по флагу нельзя.
  Если из вызова вышло исключение, `RETURNED` не придёт. При нормальном возврате отдельные записи всё равно
  могли завершиться ошибкой или ещё не выполниться. Для индикатора паузы на клиенте используйте
  `OnServerStartSaving` и `OnServerFinishSaving`: они приходят только при сохранениях с паузой.
- **Прекратить приём новых задач до финального сохранения.** `Avrix_ServerStopping` не передаёт аргументов.
  При штатном `/quit` событие приходит один раз на серверном потоке перед началом завершения JVM. Если этот путь
  пропущен, событие может прийти из обработчика завершения игры перед финальным сохранением; фазы этого сохранения
  тоже публикуются на потоке завершения. Следующего тика может не быть. Прямо в обработчике выставьте флаг
  остановки или скопируйте нужные данные в памяти. Обработчик завершения игры может работать
  параллельно с `onShutdown` плагина: очистка должна работать при любом порядке вызовов. Принудительное завершение
  процесса может пройти без события.
- **Обновить кэш, который зависит от настроек сервера.** `Avrix_ServerOptionsReloaded` не передаёт аргументов
  и приходит после нормального возврата `/reloadoptions`. Перечитайте только настройки, которые нужны плагину.
  Загрузка настроек при запуске и перезагрузка YAML плагина идут другими путями; начальное заполнение кэша сделайте
  отдельно.

Например, указывайте `shutdown()` в журнале медленных сохранений, чтобы отделить финальное сохранение
от обычных замеров. Добавьте импорты `com.avrix.api.events.ServerSavePhaseEvent` и `java.util.concurrent.TimeUnit`:

```java
@SubscribeEvent(AvrixEvents.SERVER_SAVE_PHASE)
private void onSavePhase(ServerSavePhaseEvent save) {
    if (save.phase() == ServerSavePhaseEvent.Phase.RETURNED) {
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(save.elapsedNanos());
        if (elapsedMillis >= 2_000) {
            LOGGER.warn("Slow server save: durationMs={}, shutdown={}", elapsedMillis, save.shutdown());
        }
    }
}
```

### 🔄 Обновлять состояние плагина

| Задача | Какой сигнал использовать |
|:-------|:--------------------------|
| Пересобрать кэш настроек после перечитывания YAML | `Avrix_PluginConfigReloaded` передаёт ID плагина и относительный путь. Проверьте оба значения и возьмите данные из загруженной конфигурации. Первый раз заполните кэш при загрузке. См. [пример обновления кэша](wiki-config.md#-обновление-кэша-плагина). |
| Продолжить работу после загрузки Lua-скриптов из очереди | `Avrix_LuaScriptLoadsFinished` передаёт поколение VM, имя окружения и число успешных и неуспешных запросов. Проверьте окружение и ошибки перед продолжением. См. [загрузку из очереди](wiki-lua.md#продолжите-работу-java-после-загрузки). |
| Сбросить кэш переведённых подписей | `Avrix_TranslationsUpdated` передаёт код активного языка после обновления таблиц. Очистите кэш и запрашивайте строки заново по мере необходимости. См. [кэш строк](wiki-localization.md#-кэш-строк). |
| Сохранить HUD при изменениях оверлея | По `Avrix_OverlayAvailabilityChanged` отслеживайте готовность и смену поколения оверлея; по `Avrix_OverlayResized` пересчитывайте раскладку с учётом `Viewport`. Обе сигнатуры есть в [примере с HUD на странице оверлея](wiki-ui.md). |
| Обновить доступ или записать, что изменилось | `Avrix_PlayerRoleAssigned` сообщает о роли онлайн-игрока, `Avrix_PermissionGranted` и `Avrix_PermissionRevoked` — о прямых выдачах прав, `Avrix_RoleDefinitionsChanged` — о реестре ролей. Когда важны источник или запись на диск, используйте `PlayerRoleChange`, `PermissionChange` или `RoleDefinitionsChange` из `PermissionEvents`. См. [журнал изменений прав](wiki-permissions.md#change-log). |
| Записать истечение временного бана или мута | `Avrix_TemporarySanctionExpired` передаёт `TemporarySanctionExpired` из `com.avrix.api.utils`, когда удаление истёкшей записи сохранено. Сравните `expiresAt()` и `processedAt()`, чтобы отличить срок санкции от времени её обработки. Для IP-бана `targetId()` — псевдоним. Событие не сообщает о ручном снятии и не означает, что закончилась другая санкция. См. [временные баны и муты](wiki-utils.md#-временные-баны-и-муты). |

### 🗺️ Реагировать на изменения регионов

На выделенном сервере подпишитесь через константы `AvrixEvents`. Все пять событий передают владельца
`PluginData` первым аргументом:

| Событие | Аргументы обработчика |
|:--------|:----------------------|
| `AvrixEvents.REGION_CREATED` | `(PluginData owner, Region region)` |
| `AvrixEvents.REGION_CHANGED` | `(PluginData owner, Region before, Region after)` |
| `AvrixEvents.REGION_REMOVED` | `(PluginData owner, Region region)` |
| `AvrixEvents.REGION_ENTER` | `(PluginData owner, Region region, IsoPlayer player)` |
| `AvrixEvents.REGION_LEAVE` | `(PluginData owner, Region region, IsoPlayer player)` |

Каждый слушатель получает регионы всех плагинов, поэтому сравните `owner` с собственным `PluginData` и
игнорируйте чужие. Трекер регионов выполняется на игровом тике примерно каждые 100 мс: поставленные в очередь
уведомления публикует один из следующих проходов — не обязательно следующий тик и, возможно, пока вызов,
поставивший изменение, ещё выполняется. Вход и выход определяются с той же частотой, поэтому телепортация может
не дать события. О регистрации, сохранении, запросах и полных правилах событий см. в разделе
[регионы](wiki-regions.md).

### 🧭 Какое нативное событие выбрать

| Сценарий | Строковое имя | Где и когда вызывается |
|:---------|:--------------|:-----------------------|
| Подключение на клиенте | `OnConnected`, `OnConnectFailed`, `OnDisconnect` | PZ, MP-клиент: `OnConnected` приходит до входа персонажа в мир; `OnDisconnect` покрывает только часть путей выхода. |
| Список игроков на клиенте | `OnMiniScoreboardUpdate` | PZ, MP-клиент: перечитайте список при добавлении или удалении персонажа. |
| Появление и создание персонажа | `OnCreatePlayer`, `OnNewGame` | PZ: появление локального персонажа, включая одиночную игру; создание нового персонажа. На выделенном сервере `OnNewGame` передаёт `null` вместо клетки и срабатывает до записи профиля. |
| Смерть | `OnPlayerDeath`, `OnCharacterDeath` | PZ: `OnPlayerDeath` — для локального игрока. На выделенном сервере выберите `OnCharacterDeath` и проверьте, что персонаж — `IsoPlayer`, исключив `IsoAnimal`. |
| Меню и игровой HUD | `OnMainMenuEnter`, `OnCreateUI`, `OnGameStart`, `OnPreUIDraw`, `OnPostUIDraw` | PZ, клиент/одиночная игра: вход в меню, инициализация HUD, вход в игровое состояние и отрисовка UI. На MP-клиенте `OnGameStart` срабатывает до запроса на вход персонажа на сервер. Для [оверлея Avrix](wiki-ui.md) используйте `AvrixUi.add` или `AvrixUi.run`. |
| Окно и сообщения чата | `OnChatWindowInit`, `OnSetDefaultTab`, `OnAddMessage` | PZ, клиент: инициализация окна MP-чата, установка вкладки по умолчанию и добавление сообщения в UI. Серверный приём сообщения этим событием не покрывается. |
| Загрузка игры и запуск сервера | `OnGameBoot`, `OnServerStarted` | PZ: `OnGameBoot` вызывается на обеих сторонах; `OnServerStarted` — на выделенном сервере после запуска UDP. |
| Тик и игровые действия | `OnTick`, `OnTickEvenPaused`, `OnProcessAction`, `OnProcessTransaction` | PZ: при `PauseEmpty` сервер может пропускать `OnTick`; `OnTickEvenPaused` вызывается до проверки паузы. Действия и транзакции покрывают конкретные операции: например, строительство, перенос и поворот объектов. |

В `DefaultEvents` также доступны следующие нативные имена:

| Имя | Аргументы и назначение |
|:----|:-----------------------|
| `LogLevelPerk` | `(IsoGameCharacter, PerkFactory.Perk, int level, boolean)` — изменение уровня при загрузке XP; в подтверждённом вызове последний аргумент равен `false`. |
| `OnTileObjectAdded` | `(IsoGridSquare, String spriteName)` — получение пакета о добавлении тайлового объекта на клиенте. |
| `OnElectricityChanged` | Без аргументов — изменение электроснабжения, в том числе состояния генератора или мировой электросети. |
| `OnExitVehicle` | `(IsoGameCharacter)` — например, принудительный выход при телепортации. Это событие не охватывает каждый выход из машины. |

---

### ✍️ Имя, аргументы и порядок вызова

- **Имя.** Передайте в `@SubscribeEvent` строковый литерал (`"OnCreatePlayer"`) или строковую константу
  (`AvrixEvents.PLAYER_CONNECTED`). Регистр важен. Имена с префиксом `Avrix_` собраны в
  `com.avrix.api.events.AvrixEvents`. `DefaultEvents` служит справочником PZ: `.getName()` удобно вызвать в обычном
  Java-коде, а для аннотации нужна константа времени компиляции. Подписаться на нативное имя можно и без записи
  в `DefaultEvents`.
- **Аргументы.** Сохраняйте порядок из справочника. `Avrix_PlayerConnected` передаёт `IsoPlayer` и `UdpConnection`,
  но в примере достаточно первого аргумента. Для `OnCreatePlayer` укажите `int playerIndex, IsoPlayer player`,
  поскольку индекс стоит первым. Лишние аргументы события игнорируются; на месте недостающих ссылок будет `null`,
  для примитивов — значение по умолчанию. Числа Lua можно принимать как числовые примитивы Java.
- **Приоритет.** Оставьте `0` по умолчанию, если порядок не важен. Чтобы запись в журнале появилась после
  обработчиков с обычным приоритетом, укажите `value = AvrixEvents.PLAYER_CONNECTED, priority = EventManager.PRIORITY_LOW`
  в аннотации. Чем больше число, тем раньше вызов; при равных значениях сохраняется порядок регистрации.
- **Поток.** Avrix передаёт нативные события Lua в Java на потоке Lua, а вызовы из других потоков ставит в очередь.
  Слушатели `Avrix_` работают синхронно на потоке издателя: например, на серверном потоке при входе игрока и на
  потоке вызова `reload` при перечитывании конфига плагина. Объявляйте обработчики с `void`: они не могут отменить
  действие игры. Блокирующий ввод-вывод не выполняйте в игровых callback: запускайте его в отдельном рабочем
  потоке и возвращайтесь через `Scheduler.get().runNextTick(...)`; см. [примеры планировщика](wiki-scheduler.md).

Если строки в журнале нет, проверьте `EventManager.getSubscriberCount(AvrixEvents.PLAYER_CONNECTED)` после
инициализации. При нуле проверьте `getRegisteredEvents()` и написание имени; при ненулевом значении проверьте,
что персонаж входит именно на выделенный сервер, и поищите ошибки обработчика в журнале. Ошибка одного
обработчика обычно логируется, остальные продолжают работу. Для нативного события сверяйте имя с
`getKnownGameEvents()` или `isGameEvent(name)`: наличие имени в каталоге не гарантирует вызов в вашем режиме.

---

### 📣 Отправить своё уведомление

Допустим, другому Java-плагину нужно узнавать о входе после обработки в `JoinLogPlugin`. Выберите имя с префиксом
своего плагина и добавьте в конец `onPlayerConnected`:

```java
EventManager.publish("join-log:player_joined", player.getUsername());
```

В принимающем плагине добавьте метод в зарегистрированный слушатель. `LOGGER` — SLF4J-логгер его класса:

```java
@SubscribeEvent("join-log:player_joined")
private void onJoinNotification(String username) {
    LOGGER.info("Received join notification for {}", username);
}
```

`publish` вызывает Java-слушателей синхронно на потоке издателя. Для Java отдельной регистрации имени не нужно.

### 🌉 Передать то же уведомление в Lua

Если уведомление нужно и серверному Lua-скрипту, сначала зарегистрируйте имя в Lua. Добавьте этот метод и импорт
`zombie.Lua.LuaEventManager` в `JoinLogPlugin`. Java-обработчик `OnGameBoot` сработает до загрузки скриптов,
зарегистрированных через [Lua API Avrix](wiki-lua.md):

```java
@SubscribeEvent("OnGameBoot")
private void registerLuaEvents() {
    LuaEventManager.AddEvent("join-log:player_joined");
}
```

В Lua-скрипте на той же стороне игры:

```lua
Events["join-log:player_joined"].Add(function(username)
    print("Player joined: " .. username)
end)
```

Для доставки в Java и Lua используйте **один** вызов в `onPlayerConnected`:

```java
EventManager.publishBoth("join-log:player_joined", player.getUsername());
```

`publishBoth` сначала вызывает Java-слушателей, затем передаёт событие в Lua без повторного вызова Java. Уберите
отдельный вызов `publish` для того же уведомления. Если нужны только Lua-обработчики, используйте `publishToLua`.

Lua принимает до восьми позиционных аргументов. Если `publishBoth` вернул `false`, проверьте готовность Lua и
аргументы. Для повторной отправки только в Lua используйте `publishToLua`: Java-слушатели уже получили событие.
Результат `true` означает передачу в Lua API; наличие подписки проверяйте отдельно. Если вам нужен актуальный
снимок `getKnownGameEvents()` после добавления Lua-имени, вызовите `refreshGameEvents()`.
