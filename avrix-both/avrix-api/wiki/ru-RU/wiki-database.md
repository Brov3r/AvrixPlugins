[Главная](../wiki-language.md) > [Документация](wiki-main.md) > API базы данных

# 🗄️ API базы данных

`SqliteDatabase` (Avrix API `1.7.0+`) хранит данные плагина в одном файле SQLite. Управляемый доступ через
`Databases` держит один общий дескриптор на файл и переиспользует его между открытиями. Плагин-владелец вызывает
`Databases.closeAll(pluginData)` в своём `onShutdown`; `Databases.shutdown()` — только глобальный запасной путь
жизненного цикла Avrix API. Ручной `SqliteDatabase.open(Path)` работает как раньше: владение и закрытие
остаются за плагином. Типы базы данных находятся в `com.avrix.api.database`. Синхронные вызовы сериализуются на
одном соединении; поставленная в очередь работа выполняется в единственном рабочем потоке с ограниченной
очередью FIFO.

---

### 🚀 Быстрый старт: управляемые базы

`Databases.open(pluginData, "economy")` находит `economy.db` в каталоге данных плагина и требует Avrix Loader
`2.7.0` или новее (`PluginData.getDataDirectory()`). Укажите `avrix-loader: ">=2.7.0"` в `metadata.yml`. Держите
один долгоживущий дескриптор на файл в поле и закрывайте базы плагина через `Databases.closeAll(pluginData)`
после остановки источников работы. Тот же плагин и те же опции всегда получают один и тот же открытый экземпляр;
другой плагин или другие опции для того же файла завершаются `IllegalStateException`.

```java
package com.example.economy;

import com.avrix.api.database.DatabaseOptions;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

public final class EconomyPlugin implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(EconomyPlugin.class);

    private PluginData pluginData;
    private SqliteDatabase database;

    @Override
    public void onInitialize(PluginData data) {
        pluginData = data;
        try {
            DatabaseOptions options = DatabaseOptions.builder()
                    .queueCapacity(128)
                    .busyTimeout(Duration.ofSeconds(2))
                    .build();
            database = Databases.open(data, "economy", options);
            database.execute("CREATE TABLE IF NOT EXISTS balances ("
                    + "player TEXT PRIMARY KEY, amount INTEGER NOT NULL)");
        } catch (IllegalStateException exception) {
            LOGGER.error("Could not open the economy database", exception);
            if (database != null) {
                database.close();
                database = null;
            }
            pluginData = null;
        }
    }

    @Override
    public void onShutdown() {
        if (pluginData != null) {
            Databases.closeAll(pluginData);
            pluginData = null;
            database = null;
        }
    }
}
```

Имя должно быть безопасным ASCII-именем из букв, цифр, подчёркиваний и дефисов с необязательным суффиксом
`.db`; суффикс добавляется, если его нет, и сравнивается без учёта регистра, поэтому `economy` и `economy.DB`
указывают на один файл. Некорректные имена вроде фрагментов пути отклоняются до обращения к каталогу данных.
Отсутствие каталога, старый загрузчик без `getDataDirectory()` или небезопасная символическая ссылка
сообщаются как `DatabaseError.UNAVAILABLE`.

Управляемые и ручные файлы запрашивают журнал предзаписи; если SQLite переключается на другой режим журнала,
пишется предупреждение, а дескриптор остаётся рабочим. Управляемый дескриптор можно закрыть напрямую, но он
общий: каждый вызывающий, который переиспользовал файл, теряет его до следующего `open`, создающего новый
дескриптор. Предпочитайте `Databases.closeAll`, а прямое закрытие управляемого дескриптора используйте только
в путях восстановления.

### 📂 Ручные дескрипторы

Использовать `Databases` необязательно: плагин может владеть `SqliteDatabase` напрямую. Ручной `open` создаёт
отсутствующий файл, включает внешние ключи, busy timeout и журнал предзаписи, а закрывает дескриптор сам
плагин. Оба подхода не должны открывать один и тот же файл одновременно.

```java
Path file = pluginData.getDataDirectory()
        .orElseThrow(() -> new IllegalStateException("No plugin data directory"))
        .resolve("visits.db");
database = SqliteDatabase.open(file);
database.execute("CREATE TABLE IF NOT EXISTS visits ("
        + "id INTEGER PRIMARY KEY AUTOINCREMENT, player TEXT NOT NULL, visited_at INTEGER NOT NULL)");
```

`open(Path)` выбрасывает `DatabaseException` с `UNAVAILABLE`, если драйвер недоступен, файл не открывается или
соединение не удаётся настроить. У ручных дескрипторов нет реестра: открытие одного пути дважды создаёт двух
писателей.

### ✍️ Записывайте строки с привязкой параметров

`execute` выполняет DDL или DML и возвращает число изменённых строк. Пишите заполнители `?`, а значения
передавайте отдельно: кавычки, точки с запятой и `null` попадают в базу как данные, а не как SQL.

```java
int changed = database.execute(
        "INSERT INTO visits (player, visited_at) VALUES (?, ?)",
        player, System.currentTimeMillis());
if (changed != 1) {
    LOGGER.warn("Expected one visit row for {}, but {} rows changed", player, changed);
}
```

Параметр `null` становится SQL `NULL`; массив параметров `null` означает их отсутствие. Никогда не собирайте SQL
из пользовательских данных. Синхронные вызовы используют одно соединение: вызов из другого потока ждёт
завершения активной транзакции, а вызов внутри обработчика транзакции видит её незафиксированные строки. SQL,
управляющий транзакциями (`BEGIN`, `COMMIT`, `ROLLBACK`, `SAVEPOINT`), нельзя передавать через `execute` или
другие методы выражений; используйте API транзакций.

### 📖 Читайте строки, значения и наличие

`query` выполняет `SELECT`, вызывает `RowMapper` для каждой строки и возвращает неизменяемый список в порядке
результата. Преобразователь может читать только текущую строку: не переводите, не закрывайте и не сохраняйте
результирующий набор. `queryOne` возвращает одну строку (пустой optional при отсутствии строки, `SQL_ERROR`,
если строк несколько), `queryValue` — один скаляр, `exists` — проверку наличия, при которой строка с `NULL` в
первой колонке тоже считается совпадением.

```java
Optional<Visit> latest = database.queryOne(
        "SELECT player, visited_at FROM visits ORDER BY visited_at DESC LIMIT 1",
        row -> new Visit(row.getString(1), row.getLong(2)));

long total = database.queryValue("SELECT COUNT(*) FROM visits", Long.class).orElse(0L);
boolean known = database.exists("SELECT 1 FROM visits WHERE player = ? LIMIT 1", player);
```

`queryValue` поддерживает `String`, `byte[]`, `Integer`/`int`, `Long`/`long`, `Double`/`double` и
`Boolean`/`boolean`; SQL `NULL` становится пустым optional. Выражение и его результирующий набор закрываются до
возврата из метода.

### 🔒 Объединяйте изменения в одну транзакцию

`transaction` выполняет `SqlWork` в вызывающем потоке с сырым JDBC-соединением. `inTransaction` делает то же
самое с `SqlSession`, который предоставляет те же типизированные операции, что и дескриптор. Оба фиксируют
изменения при обычном возврате обработчика и откатывают их при `SQLException`, исключении времени выполнения
или ошибке; сбой пробрасывается дальше, а `SQLException` приходит как `DatabaseException` с исходной причиной.
Вложенные транзакции в том же потоке отклоняются.

```java
int moved = database.inTransaction(session -> {
    int taken = session.execute(
            "UPDATE balances SET amount = amount - ? WHERE player = ? AND amount >= ?",
            amount, from, amount);
    if (taken != 1) {
        throw new IllegalStateException("Not enough balance");
    }
    session.execute("INSERT INTO balances (player, amount) VALUES (?, ?) "
            + "ON CONFLICT(player) DO UPDATE SET amount = amount + excluded.amount", to, amount);
    return taken;
});
```

Соединение в обработчике принадлежит дескриптору: не закрывайте его, не вызывайте `commit` или `rollback`, не
меняйте режим auto-commit и не сохраняйте ссылку после возврата. Не ждите внутри обработчика: он удерживает
блокировку соединения и блокирует рабочий поток и другие потоки.

### ⏳ Асинхронная работа и ошибки

`submit` сразу возвращает `CompletableFuture<T>` и выполняет обработчик как одну транзакцию в рабочем потоке
FIFO. `transactionAsync(work)` выполняет то же тело с `SqlSession` в этом рабочем потоке и возвращает future,
поэтому вызывающий код, которому нельзя блокироваться, всё равно может использовать транзакции. Одиночные
методы (`executeAsync`, `queryAsync`, `queryOneAsync`, `queryValueAsync`, `existsAsync`) выполняют одно
выражение в auto-commit без явной транзакции. Постановка в очередь никогда не ждёт места на диске или в
очереди: закрывающийся дескриптор или заполненная очередь сразу возвращают future с ошибкой
`DatabaseError.CLOSED` или `DatabaseError.QUEUE_FULL`, а принятая работа затем выполняется в рабочем потоке.

```java
database.transactionAsync(session -> {
    session.execute("INSERT INTO visits (player, visited_at) VALUES (?, ?)", player, now);
    return null;
}).exceptionally(failure -> {
    LOGGER.warn("Could not record a visit for {}", player, failure);
    return null;
});
```

```java
database.executeAsync("INSERT INTO visits (player, visited_at) VALUES (?, ?)", player, now)
        .whenComplete((changed, failure) -> {
            if (failure != null) {
                LOGGER.warn("Could not record a visit for {}", player, failure);
            }
        });

database.queryValueAsync("SELECT COUNT(*) FROM visits", Long.class)
        .thenAccept(count -> Scheduler.get().runNextTick(this,
                () -> ChatMessageUtils.broadcast("Visits: " + count.orElse(0L))))
        .exceptionally(failure -> {
            LOGGER.warn("Could not read the visit count", failure);
            return null;
        });
```

Продолжения обычно выполняются в рабочем потоке; для уже завершённого future они могут выполниться в
вызывающем потоке, поэтому обработка ошибок остаётся локальной для места вызова. Работу с игрой, включая
обработчики `Scheduler.get().runNextTick`, выполняйте только в игровом потоке. Никогда не вызывайте `get()` или
`join()` в обработчике, игровом потоке или потоке отрисовки.

Перед финальной постановкой в очередь `batchAsync` выполняет преобразователь в вызывающем потоке и копирует там
массивы параметров, включая содержимое `byte[]` для BLOB, поэтому последующие изменения вызывающим кодом не
попадут в очередь; другие изменяемые объекты аргументов не копируются и не должны изменяться до завершения
операции. Если строки уже содержат массивы параметров `Object[]`, используйте перегрузку с двумя аргументами,
чтобы пропустить преобразователь.

### 🚄 Высокая нагрузка записи

Используйте `batch`/`batchAsync` вместо одного выражения на вызов. Пакет готовит выражение один раз, выполняет
не более 4096 строк кусками по 256 строк драйвера внутри одной транзакции и возвращает счётчики по одной строке
в порядке следования. `batchAsync` ставит весь пакет одним слотом FIFO, `batch` выполняет его синхронно в
вызывающем потоке. Повторов нет, а сбой откатывает транзакцию пакета. SQL не должен использовать `RETURNING`.

Синхронный `batch`, вызванный внутри активной транзакции, присоединяется к ней через JDBC savepoint: при
перехваченном сбое откатываются только строки этого пакета, и окружающая транзакция может продолжаться; если сбой
не перехвачен, он покидает обработчик транзакции и откатывает её целиком. Асинхронный пакет владеет своей
транзакцией, поэтому его сбой откатывает только этот пакет.

```java
database.batchAsync("INSERT INTO visits (player, visited_at) VALUES (?, ?)", visits,
        visit -> new Object[] {visit.player(), visit.visitedAt()})
        .exceptionally(failure -> {
            LOGGER.warn("Could not import {} visits", visits.size(), failure);
            return null;
        });
```

Счётчики должны использовать один атомарный UPSERT на строку, чтобы параллельные записи не терялись:

```java
record CounterDelta(String name, long delta) {
}

database.batchAsync("INSERT INTO counters (name, value) VALUES (?, ?) "
                + "ON CONFLICT(name) DO UPDATE SET value = value + excluded.value",
        deltas, delta -> new Object[] {delta.name(), delta.delta()});
```

Практические правила для высокой нагрузки записи:

- Размер очереди по умолчанию — 64 ожидающие задачи плюс одна выполняющаяся в единственном рабочем потоке;
  увеличивайте `queueCapacity` только для импульсной нагрузки и ограничивайте число одновременно ожидаемых
  future у источника работы.
- При `DatabaseError.QUEUE_FULL` сохраняйте накопленные дельты у источника, объединяйте их со следующим пакетом
  и повторяйте позже; не теряйте дельты, не блокируйте игровой поток и не повторяйте в тесном цикле.
- Не повторяйте вслепую после отмены или таймаута: выражение могло уже примениться.
- Не выполняйте по выражению на игровой тик. Накапливайте изменения и отправляйте один пакет или несколько
  коротких транзакций.
- Двухсекундный busy timeout относится к ожиданию блокировки одним выражением; это не дедлайн для future.
  Держите транзакции короткими.

### 🧱 Миграции схемы

`migrate(Migration...)` применяет каждую версию один раз в порядке возрастания. Каждая версия выполняется в
своей транзакции вместе с отметкой в таблице `avrix_schema_migrations`, поэтому сбой тела откатывает и его, и
отметку. Версии должны быть уникальными и положительными; записанные версии пропускаются, пропуски в номерах
допустимы.

```java
database.migrate(
        Migration.of(1, session -> session.execute(
                "ALTER TABLE balances ADD COLUMN updated_at INTEGER")),
        Migration.of(2, session -> session.execute(
                "CREATE INDEX IF NOT EXISTS idx_balances_updated_at ON balances (updated_at)")));
```

Дубли версий вызывают `IllegalArgumentException`, null-массив или элемент — `NullPointerException`, а закрытый
дескриптор или сбой миграции — `DatabaseException`. Исключение времени выполнения из тела миграции
пробрасывается без изменений и откатывает транзакцию этой версии вместе с её отметкой в ledger.

### 🧭 Серверные базы game и players

`Databases.game()` открывает доступ к базе мира текущего сохранения, `Databases.players()` — к серверному
`players.db`. API регистрирует оба пути из своих серверных миксинов, когда игра открывает эти файлы, а фасады
лениво открывают каждый файл при первом обращении. Слоты независимы: у фасадов нет вызова закрытия, API
освобождает их вместе с жизненным циклом сервера, а до регистрации (клиент, главное меню, отсутствие сохранения,
soft reset), после остановки сервера или если соответствующего файла нет, ошибкой `DatabaseException`
`UNAVAILABLE` завершается только соответствующий метод.

`GameDatabase` — фасад без владения: у него нет `close`, и он передаёт всё одному общему дескриптору Avrix
`SqliteDatabase`, поэтому у каждого игрового файла одна очередь и одно соединение Avrix — отдельно от нативного
соединения игры и от соединений permissions. Он выполняет прямой SQL к игровым таблицам. Прямая запись
действительно сохраняется на диске, но не уведомляет клиентов и не обновляет состояние игры в памяти, а
последующее нативное сохранение может её перезаписать; владелец отвечает за согласованность и сохранение.
Дескриптор открывается синхронно при первом обращении.

Предпочитайте асинхронные выражения с обработкой ошибок в общей очереди и ограничивайте каждое выражение текущим
миром:

```java
GameDatabase game = Databases.game();

game.queryOneAsync(
        "SELECT username FROM whitelist WHERE world = ? ORDER BY id LIMIT 1",
        row -> row.getString(1), Core.gameSaveWorld())
        .thenAccept(username -> Scheduler.get().runNextTick(this,
                () -> LOGGER.info("First whitelisted player: {}", username.orElse("none"))))
        .exceptionally(failure -> {
            LOGGER.warn("Could not read the first whitelisted player", failure);
            return null;
        });

game.executeAsync("UPDATE whitelist SET displayName = ? WHERE world = ? AND username = ?",
        displayName, Core.gameSaveWorld(), username)
        .exceptionally(failure -> {
            LOGGER.warn("Could not update the display name for {}", username, failure);
            return null;
        });

// Acceptable only where blocking is allowed: a synchronous, unrestricted query.
List<String> names = game.query(
        "SELECT username FROM whitelist WHERE world = ? ORDER BY username",
        row -> row.getString(1), Core.gameSaveWorld());
```

Помощники аккаунтов читают таблицы whitelist и role Build 42 напрямую: `findAccountAsync(username)` ищет одно
точное имя входа в текущем мире, `findAccountsBySteamIdAsync(steamId)` возвращает все совпавшие аккаунты (их
может быть несколько), `accountExistsAsync(username)` проверяет одно точное имя входа. У фасада players нет
имени мира, поэтому его помощники аккаунтов завершаются ошибкой `UNAVAILABLE`.

Не передавайте `BEGIN`, `COMMIT`, `ROLLBACK` или `SAVEPOINT` через игровой фасад и не меняйте режим журнала,
синхронный режим, busy timeout или другие настройки игрового файла: используйте транзакции API, а журнал,
кеширование и сохранение ванильных таблиц оставьте игре. `PermissionsManager` хранит расширенные данные ролей
через нативное соединение игры и собственные выделенные соединения с общими помощниками; через публичный игровой
фасад он не пишет. Плагинам следует использовать его, а не писать в эти таблицы напрямую.

### 🧾 Ошибки, состояние и закрытие

Сбой JDBC становится `DatabaseException` — подтипом `IllegalStateException` с `error()` и исходным
`SQLException` в качестве причины:

- `QUEUE_FULL` — нет свободного слота; сохраняйте и объединяйте накопленные дельты у источника и повторяйте
  позже.
- `CLOSED` — дескриптор закрывается или закрыт и не принимает работу.
- `BUSY` — SQLite сообщил о заблокированной базе.
- `CONSTRAINT` — нарушено правило unique, внешнего ключа или not-null.
- `UNAVAILABLE` — файл, каталог загрузчика или игровая база недоступны.
- `SQL_ERROR` — любой другой сбой SQL, включая `queryOne`, вернувший несколько строк.

`isOpen()` становится `false`, как только запрошено закрытие, даже пока принятая работа ещё выполняется.
`closeAsync()` запрашивает то же закрытие без блокировки и завершается, когда соединение действительно
освобождено; сбой освобождения завершает future ошибкой. Возвращённый future — защитная копия, поэтому его
отмена не влияет ни на дескриптор, ни на других вызывающих. `close()` использует тот же запрос, но ждёт
ограниченное время (две секунды) вместо бесконечного ожидания зависшей задачи; принятые задачи, пережившие
ожидание, завершатся позже. `Databases.closeAll` сначала отменяет незавершённые открытия плагина, включая
открытие, которое ещё определяет каталог данных: получив каталог, оно завершится ошибкой `CLOSED`. Обычные
дескрипторы начинают закрываться сразу, а общий дескриптор `avrix-storage.db` — только после последней попытки
сброса `Data`. Все освобождения делят один двухсекундный бюджет; таймаут или прерывание лишь прекращают
ожидание и не отменяют ни начатый сброс, ни уже запрошенное закрытие. Игровые дескрипторы закрываются отдельно
со своим бюджетом. Вызов идемпотентен. `Databases.shutdown` — глобальный запасной путь жизненного цикла Avrix
API, его не следует вызывать из отдельного плагина.

Только поставленная в очередь работа идёт FIFO; синхронные вызовы просто сериализуются на соединении и не
используют рабочий поток. После `close` методы `execute`, `query`, `transaction`, `batch` и другие синхронные
методы выбрасывают `DatabaseException` с `CLOSED`, а асинхронные методы возвращают future с ошибкой. Сначала
остановите источники работы (команды, события, отложенные задачи), затем закрывайте.

### 🧭 Справочник методов

| Метод                                         | Возвращает                | Описание                                                                |
|:----------------------------------------------|:--------------------------|:------------------------------------------------------------------------|
| `Databases.open(plugin, name[, options])`     | `SqliteDatabase`          | 📂 Открывает или переиспользует управляемый файл в каталоге плагина.    |
| `Databases.closeAll(plugin)`                  | `void`                    | 🧹 Закрывает все управляемые дескрипторы одного плагина.                |
| `Databases.shutdown()`                        | `void`                    | 🧹 Закрывает все управляемые и игровые дескрипторы.                     |
| `Databases.game()` / `Databases.players()`    | `GameDatabase`            | 🧭 Лениво открывает текущее сохранение или `players.db` при обращении. |
| `open(Path file[, options])`                  | `SqliteDatabase`          | 📂 Ручной дескриптор-владелец; создаёт и настраивает файл.              |
| `execute(sql, parameters...)`                 | `int`                     | ✍️ Выполняет DDL или DML и возвращает число изменённых строк.            |
| `query(sql, mapper, parameters...)`           | `List<T>`                 | 📖 Преобразует все строки и возвращает неизменяемый список.             |
| `queryOne(sql, mapper, parameters...)`        | `Optional<T>`             | 📖 Преобразует не более одной строки; несколько строк — `SQL_ERROR`.    |
| `queryValue(sql, type, parameters...)`        | `Optional<T>`             | 📖 Читает один скаляр первой колонки.                                   |
| `exists(sql, parameters...)`                  | `boolean`                 | 📖 Сообщает, возвращает ли запрос хотя бы одну строку.                   |
| `transaction(work)` / `inTransaction(work)`   | `T`                       | 🔒 Выполняет работу как одну транзакцию в вызывающем потоке.            |
| `submit(work)`                                | `CompletableFuture<T>`    | ⏳ Ставит работу как одну транзакцию в очередь рабочего потока.         |
| `transactionAsync(work)`                      | `CompletableFuture<T>`    | ⏳ Ставит транзакцию с `SqlSession` в очередь рабочего потока.           |
| `executeAsync(...)`, `queryAsync(...)`, ...   | `CompletableFuture<...>`  | ⏳ Ставит одно выражение в auto-commit.                                  |
| `batch(sql, rows[, mapper])`                  | `int[]`                   | 🚄 Выполняет до 4096 строк в одной транзакции.                          |
| `batchAsync(sql, rows[, mapper])`             | `CompletableFuture<int[]>` | 🚄 Ставит один пакет одним слотом FIFO.                                 |
| `migrate(migrations...)`                      | `void`                    | 🧱 Применяет незаписанные версии схемы по порядку.                       |
| `isOpen()`                                    | `boolean`                 | 🚦 Сообщает, принимает ли дескриптор работу.                             |
| `closeAsync()`                                | `CompletableFuture<Void>` | 🧹 Запрашивает закрытие и завершается при фактическом освобождении.      |
| `close()`                                     | `void`                    | 🧹 Дочитывает принятую работу и ждёт ограниченное время.                 |

### ⚠️ Что важно помнить

- Привязывайте значения через `?` и никогда не собирайте SQL из пользовательских данных. Параметр `null`
  означает SQL `NULL`.
- Держите один дескриптор на файл. Управляемые дескрипторы общие: прямое закрытие допустимо, но затрагивает
  всех, кто переиспользует файл, поэтому предпочитайте `Databases.closeAll(plugin)` в плагине-владельце, а
  `Databases.shutdown` оставьте жизненному циклу API.
- Не управляйте транзакциями из обработчика или выражения: закрытие, `commit`, `rollback`, auto-commit,
  `BEGIN`, `COMMIT`, `ROLLBACK`, `SAVEPOINT` и PRAGMA остаются за дескриптором или владельцем игры.
- Не вкладывайте транзакции и не ждите future внутри обработчика.
- При `QUEUE_FULL` сохраняйте накопленные дельты, объединяйте их и повторяйте позже без блокировки; не
  повторяйте вслепую после отмены или таймаута.
- Накапливайте записи и отправляйте пакетами; избегайте выражения на каждый тик и держите транзакции короткими.
- Перехватывайте `DatabaseException`, записывайте его через SLF4J с причиной и проверяйте `error()`, когда
  реакция зависит от категории.
- Сначала остановите источники работы, затем закрывайте; для игровых фасадов ожидайте `UNAVAILABLE` вне
  живого сохранения.
