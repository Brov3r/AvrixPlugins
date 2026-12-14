[Главная](../wiki-language.md) > [Документация](wiki-main.md) > Плейсхолдеры

# 🔤 Плейсхолдеры

`Placeholders` (Avrix API `1.7.0+`) превращает именованные токены вида `%player_name%` и позиционные вида `%1`
в текст. Реестр общий для всех плагинов запущенного клиента или сервера, поэтому значение, зарегистрированное
один раз, работает в чате, [командах](wiki-commands.md) и [локализованных сообщениях](wiki-localization.md).
Подстановка выполняется вручную: игра не просматривает чат, команды и текст интерфейса, поэтому подставляйте
значения сами перед отправкой или отрисовкой. Неизвестное имя, обработчик, выбросивший `RuntimeException`, и
результат `null` оставляют токен ровно так, как он написан.

[Быстрый старт](#-быстрый-старт) · [Контекст](#-соберите-контекст) · [Синтаксис](#-синтаксис-шаблона) ·
[Встроенные](#-встроенные-плейсхолдеры) · [Шаблоны](#-разобрать-один-раз-подставлять-много-раз) ·
[Сообщения](#-локализованные-сообщения) · [Регистрация](#-регистрация-и-удаление)

---

### 🚀 Быстрый старт

Зарегистрируйте имя в игровом потоке, подставьте текст сами и отправьте его. Личное приветствие уходит одному
игроку через `ChatMessageUtils.sendMessage(player, ...)`; игра отправляет уже готовую строку без изменений.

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

Для игрока `Alex` сообщение будет `Hello, Alex! Your tier is gold.` Без игрока значения у `%player_name%` нет,
и токен остаётся в тексте как написан, поэтому строка должна оставаться понятной и без имени.

### 🧱 Соберите контекст

`PlaceholderContext` неизменяем: он хранит необязательного игрока и локальные значения.

```java
PlaceholderContext empty = PlaceholderContext.empty();        // без игрока и локальных значений
PlaceholderContext mine = PlaceholderContext.of(player);      // игрок может быть null
IsoPlayer owner = mine.player();                              // nullable
PlaceholderContext copy = mine.with("server_online", 12);     // новый контекст, исходный не меняется
String stored = copy.value("server_online");                  // "12"
```

`with(name, value)` сохраняет `String.valueOf(value)` и возвращает новый контекст. Локальное значение перекрывает
и зарегистрированный обработчик, и встроенное значение с тем же именем — так одна рассылка фиксирует счётчик.
`value(name)` возвращает значение, сохранённое в этом контексте, или `null`, если его нет; обработчики плагинов
и встроенные значения вызываются только внутри `resolve`. Значение `null` ничего не меняет: `with(name, null)`
возвращает тот же контекст, имя остаётся неперекрытым, и токен сохраняется в тексте. Пустой строкой `null`
становится только для позиционных аргументов (`%1`–`%9`). Каждому вызову `resolve` нужен контекст, поэтому
передавайте `PlaceholderContext.empty()`, а не `null`.

### 📝 Синтаксис шаблона

Имя начинается с ASCII-буквы или `_` и продолжается ASCII-буквами, цифрами или `_`: `[A-Za-z_][A-Za-z0-9_]*`.
Имена чувствительны к регистру. Всё остальное именем не считается, поэтому `%player name%` и `%имя%` остаются как
написаны. Позиции — `%1`…`%9`.

| Шаблон | Контекст или аргументы | Результат |
|:-------|:-----------------------|:----------|
| `%player_name%` | игрок `Alex` | `Alex` |
| `%1` и `%2` | `3`, `null` | `3` и пустая строка |
| `%1` | аргументов нет | `%1` |
| `%1` | `12.0` | `12` |
| `%a%%b%` | `a` = `Ping`, `b` = `Pong` | `PingPong` |
| `%%` | — | `%` |
| `%%a%%` | — | `%a%` |
| `%missing%` | имя не зарегистрировано | `%missing%` |
| `%boom%` | обработчик упал или вернул `null` | `%boom%` |
| `%name%` | `with("name", null)` | `%name%` |

Имя заканчивается на своём закрывающем `%`, поэтому соседние токены не требуют разделителя. Подстановка
однопроходная: текст, полученный из значения, заново не просматривается, и значение `%other%` остаётся `%other%`.
Обработчик, выбросивший `RuntimeException`, попадает в журнал, а его токен остаётся на месте.

### 🧩 Встроенные плейсхолдеры

Встроено 26 имён: 12 значений игрока, 4 значения сервера и мира, 7 значений часов и 3 значения погоды. Остальные
значения даёт плагин или контекст. Имена точные, важен регистр.

#### 👤 Игрок

| Имя | Значение |
|:----|:---------|
| `%player_name%` | Имя аккаунта игрока из контекста. |
| `%player_display_name%` | Отображаемое имя (`getDisplayName()`). |
| `%player_online_id%` | Сетевой id; отрицательный id оставляет токен нераскрытым. |
| `%player_role%` | Название роли игрока; нераскрыто, если роли нет. |
| `%player_faction%` | Название фракции из `FactionUtils.getForPlayer(player)`; пустая строка, если фракции нет. |
| `%player_x%` | Координата X тайла, округление вниз до целого (`-3.2` → `-4`). |
| `%player_y%` | Координата Y тайла, округление вниз до целого (`-3.2` → `-4`). |
| `%player_z%` | Координата Z тайла, округление вниз до целого (`-3.2` → `-4`). |
| `%player_zombie_kills%` | Убитые игроком зомби. |
| `%player_hours_survived%` | Полные завершённые часы выживания. |
| `%player_health%` | Округлённое общее здоровье тела, число без `%`. |
| `%player_dead%` | `true` или `false`. |

#### 🖥️ Сервер и мир

| Имя | Значение |
|:----|:---------|
| `%server_online%` | Текущее значение `PlayerLookupUtils.getOnlinePlayerCount()`. |
| `%server_name%` | Публичное имя сервера. |
| `%server_max_players%` | Настроенный лимит игроков (`getMaxPlayers()`). |
| `%world_name%` | Имя сохранения из `Core.gameSaveWorld()`. |

#### 🕒 Часы

| Имя | Значение |
|:----|:---------|
| `%game_time%` | `HH:mm`, 24-часовой формат с ведущими нулями. |
| `%game_date%` | `YYYY-MM-DD`; месяц и день с ведущими нулями. |
| `%game_year%` | Год целым числом. |
| `%game_month%` | Месяц целым числом, без ведущего нуля. |
| `%game_day%` | День целым числом, без ведущего нуля. |
| `%game_hour%` | Час целым числом, без ведущего нуля. |
| `%game_minute%` | Минута целым числом, без ведущего нуля. |

#### 🌦️ Погода

| Имя | Значение |
|:----|:---------|
| `%weather_temperature%` | Округлённая температура в °C, без единицы. |
| `%weather_wind_kph%` | Округлённая скорость ветра в км/ч, без единицы. |
| `%weather_raining%` | `true` или `false`, из `WorldEnvironmentUtils`. |

- Любое значение `%player_*%` требует игрока. Без него токен остаётся как написан, поэтому не стройте сообщение,
  которое ломается без игрока.
- `%server_name%` и `%server_max_players%` есть только на сервере; на клиенте оба токена остаются как написаны.
- `%world_name%` — имя сохранения на сервере и в одиночной игре. На внешнем клиенте мультиплеера там лежит только
  ключ кэша, а не имя мира, поэтому токен остаётся нераскрытым.
- Вне сервера `%server_online%` возвращает `0`.
- `%player_faction%` при каждой подстановке перебирает список фракций и списки участников, поэтому подставляйте его
  один раз на сообщение, а не на каждого получателя.
- Значения часов, погоды, координат, здоровья и мира читают живое состояние — подставляйте их в игровом потоке.
- Числа — обычные цифры: без единиц и без знака процента. Логические значения — строчные `true` и `false`.

Строка личного статуса собирает несколько значений по умолчанию. Подставляйте её один раз на игрока в игровом потоке:

```java
String status = Placeholders.resolve(
        "%player_display_name% (%player_role%) — HP %player_health%, убийств %player_zombie_kills%, "
                + "%player_hours_survived% ч, координаты %player_x%/%player_y%/%player_z%",
        PlaceholderContext.of(player));
ChatMessageUtils.sendMessage(player, status);
```

`getOnlinePlayerCount()` перебирает список игроков онлайн, поэтому подсчёт для каждого получателя повторяет этот
проход. Для одной строки всем игрокам посчитайте один раз и отправьте готовый текст через `broadcast`:

```java
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;

int online = PlayerLookupUtils.getOnlinePlayerCount(); // один проход по списку на рассылку
String line = Placeholders.resolve("%server_online% игроков онлайн",
        PlaceholderContext.empty().with("server_online", online));
ChatMessageUtils.broadcast(line);
```

Если каждому сообщению нужен ещё и получатель, возьмите один снимок списка и используйте его размер, чтобы список
читался один раз:

```java
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.PlaceholderTemplate;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import zombie.characters.IsoPlayer;

import java.util.List;

List<IsoPlayer> players = PlayerLookupUtils.getOnlinePlayers();
int online = players.size(); // тот же снимок, второго прохода по списку нет
PlaceholderTemplate template = Placeholders.compile("Hi %player_name%, %server_online% survivors online.");
for (IsoPlayer player : players) {
    ChatMessageUtils.sendMessage(player, template.resolve(
            PlaceholderContext.of(player).with("server_online", online)));
}
```

Не вызывайте `getOnlinePlayerCount()` и внутри обработчика: обработчик выполняется при каждой отрисовке, поэтому
фиксируйте счётчик в контексте.

Балансы тоже не встроены: берите `%economy_balance%` из кэшированных значений, которые уже держит ваш плагин
экономики, и передавайте через `with`. Не выполняйте SQL на каждое сообщение и внутри кода отрисовки. Текст,
который зависит от живого состояния игры — игроков, мира, инвентаря, — подставляйте в игровом потоке, а не
в рабочем потоке и не в обработчике отрисовки. Значения, загруженные через [API данных](wiki-data.md), и
кэшированные данные [регионов](wiki-regions.md) — безопасный кэшированный источник.
[Метаданные предметов](wiki-item-metadata.md) хранят значения в ModData предмета и собственного кэша не имеют,
поэтому читайте их только в игровом потоке.

### ⚡ Разобрать один раз, подставлять много раз

`Placeholders.compile(text)` разбирает шаблон один раз и возвращает переиспользуемый `PlaceholderTemplate`.
Подставляйте один и тот же шаблон с любым ненулевым контекстом и списком аргументов.

```java
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.PlaceholderTemplate;
import com.avrix.api.placeholders.Placeholders;

PlaceholderTemplate template = Placeholders.compile("Hello, %player_name%! You have %1 new reports.");

String first = template.resolve(PlaceholderContext.of(player), 3);
String second = template.resolve(PlaceholderContext.empty(), 0);
```

Компилируйте при запуске плагина или заново после `Avrix_TranslationsUpdated`, а затем переиспользуйте шаблон
для каждого сообщения. `Placeholders.resolve(text, context, args)` разбирает и подставляет за один вызов;
используйте его, когда текст меняется при каждом вызове.

### 🌍 Локализованные сообщения

`PluginTranslations.getResolved(localKey, context, args)` читает ключ вашего словаря и подставляет и именованные,
и позиционные токены. Если в `lang/RU.json` записано
`{"welcome": "Добро пожаловать, %player_name%! У вас %1 новых отчётов."}`:

```java
String text = messages.getResolved("welcome", PlaceholderContext.of(player), 3);
```

Передавайте ключ своего словаря без префикса. Если ключа нет ни в одном загруженном языке, возвращается полный
игровой ключ, как и у `get`. Именованные токены подставляет только этот вызов: `get` раскрывает нумерованные
аргументы и `%%`, поэтому для сообщений с `%name%` используйте `getResolved`. Словари загружайте и обновляйте так,
как описано в разделе [Локализация плагинов](wiki-localization.md).

### 🧹 Регистрация и удаление

```java
Placeholders.register(data, "storage_owner", context -> "Alex"); // void
boolean removed = Placeholders.unregister(data, "storage_owner");
int count = Placeholders.unregisterAll(data);
```

- Реестр принадлежит запущенному клиенту или серверу, поэтому имена общие для всех плагинов. Добавляйте префикс,
  например `mymod_storage_owner`, чтобы избежать совпадений.
- `register` выбрасывает `IllegalStateException`, если имя уже занято, в том числе встроенное, например
  `%server_online%`. Возьмите другое имя или перекройте значение для одного сообщения через `with`.
- Имена проверяются: пустое имя или имя вне `[A-Za-z_][A-Za-z0-9_]*` даёт `IllegalArgumentException`, а `null`
  в аргументах — `NullPointerException`.
- Владение определяется идентичностью: `unregister` и `unregisterAll` работают только с именами того самого
  экземпляра `PluginData`, который передан в `register`. `unregister` возвращает `false`, если у этого владельца
  такого имени нет.
- Вызывайте `unregisterAll(pluginData)` в `onShutdown` после остановки источников работы. Обработчики
  остановленного плагина не должны быть доступны тексту, который продолжает подставлять другой плагин.
- `Placeholders.shutdown()` — глобальный запасной путь жизненного цикла Avrix API: он удаляет все регистрации
  плагинов и оставляет встроенные значения; плагины его не вызывают.

### 📋 Справочник методов

| Метод | Возвращает | Описание |
|:------|:-----------|:---------|
| `PlaceholderContext.empty()` | `PlaceholderContext` | Контекст без игрока и без локальных значений. |
| `PlaceholderContext.of(player)` | `PlaceholderContext` | Контекст с игроком; игрок может быть `null`. |
| `player()` | `IsoPlayer` | Игрок контекста или `null`. |
| `with(name, value)` | `PlaceholderContext` | Копия с локальным значением из `String.valueOf`, которое перекрывает обработчики и встроенные значения; при `null` возвращается тот же контекст. |
| `value(name)` | `String` | Локальное значение контекста или `null`, если его нет. |
| `Placeholders.register(owner, name, resolver)` | `void` | Добавляет обработчик; повторное имя даёт `IllegalStateException`. |
| `Placeholders.unregister(owner, name)` | `boolean` | Удаляет одно имя владельца и сообщает, было ли оно. |
| `Placeholders.unregisterAll(owner)` | `int` | Удаляет все имена владельца и возвращает их число. |
| `Placeholders.shutdown()` | `void` | Запасной путь жизненного цикла: удаляет все регистрации плагинов и оставляет встроенные значения. |
| `Placeholders.compile(text)` | `PlaceholderTemplate` | Разбирает текст один раз; результат переиспользуется. |
| `PlaceholderTemplate.resolve(context, args)` | `String` | Подставляет значения в разобранный шаблон; контекст не должен быть `null`. |
| `Placeholders.resolve(text, context, args)` | `String` | Разбирает и подставляет за один вызов; контекст не должен быть `null`. |
| `PluginTranslations.getResolved(localKey, context, args)` | `String` | Локализованный текст с именованными и позиционными токенами. |
