[Главная](../wiki-language.md) > [Документация](wiki-main.md) > API данных

# 🧩 API данных

`Data` (Avrix API `1.7.0+`, Avrix Loader `2.7.0+`) даёт асинхронный кэшируемый доступ к типизированным
записям «ключ-значение» для каждого плагина. Плагин получает собственную базу `avrix-storage.db` в своём
каталоге данных. Загрузка выполняется явно и асинхронно; синхронные геттеры возвращают только записи,
уже находящиеся в памяти, и никогда не выполняют ввод-вывод. Для прямых SQL-таблиц используйте
[API базы данных](wiki-database.md), а для возврата результатов в игровой поток — [Планировщик](wiki-scheduler.md).

---

### 🚀 Быстрый старт: загрузить один раз, затем читать кэш

Вызовите метод `load*Async` из игрового потока, сохраните полученный дескриптор `PersistentData` и
изменяйте его. Будущее завершается, когда запись уже в кэше памяти. Последующие синхронные геттеры
возвращают тот же дескриптор без открытия базы и чтения SQLite.

```java
package com.example.visits;

import com.avrix.api.data.Data;
import com.avrix.api.data.DataKey;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import zombie.characters.IsoPlayer;

public final class VisitTracker {
    private static final Logger LOGGER = LoggerFactory.getLogger(VisitTracker.class);
    private static final DataKey<Long> LAST_SEEN = DataKey.of("lastSeen", Long.class);

    private final PluginData plugin;

    public VisitTracker(PluginData plugin) {
        this.plugin = plugin;
    }

    public void recordVisit(IsoPlayer player) {
        String username = player.getUsername();
        Data.loadPlayerAsync(plugin, username) // world and exact username captured here
                .thenAccept(data -> {
                    long total = data.increment("visits", 1L);
                    data.set(LAST_SEEN, System.currentTimeMillis());
                    Scheduler.get().runNextTick(this,
                            () -> LOGGER.info("Visit #{} for {}", total, username));
                })
                .exceptionally(failure -> {
                    LOGGER.warn("Could not load visits for {}", username, failure);
                    return null;
                });
    }
}
```

Продолжения могут выполняться в рабочем потоке данных. `PersistentData` потокобезопасен, а игровые
объекты — нет; игровую логику выполняйте только через `Scheduler.get().runNextTick(...)` или
`runNextFrame(...)`. Никогда не вызывайте `get()` или `join()` в callback и в игровом/рендер-потоке.
Обновляйте счётчики через `increment`: последовательность «прочитать и записать» теряет конкурентные
обновления.

### 🔑 Записи и ключи

`Data` захватывает текущий мир через `Core.gameSaveWorld()` в вызывающем потоке. Вызывайте `load*Async`
в игровом потоке, пока мир и игрок живы; не запускайте загрузку позже из рабочего потока после смены
мира. Отсутствующий, пустой мир или имя с переводом строки приводит к `IllegalStateException` ещё до
создания хранилища. Имена игроков точные и чувствительны к регистру.

| Область | Загрузка / геттер кэша | Ключ записи |
|:--------|:-----------------------|:------------|
| Сервер | `loadServerAsync(plugin)` / `server(plugin)` | Одна запись на плагин |
| Мир | `loadWorldAsync(plugin)` / `world(plugin)` | Имя текущего мира |
| Игрок | `loadPlayerAsync(plugin, player)` или `loadPlayerAsync(plugin, username)` / `player(plugin, player)` | Мир + точное имя игрока |
| Аккаунт | `loadAccountAsync(plugin, account)` / `account(plugin, account)` | Та же запись игрока по имени аккаунта; Steam и online ID не используются |
| Фракция | `loadFactionAsync(plugin, faction)` / `faction(plugin, faction)` | Мир + имя фракции |
| Пользовательская | `loadCustomAsync(plugin, scope, id)` / `custom(plugin, scope, id)` | Namespace плагина + scope + id |

Смена мира не переносит данные: серверная запись общая для плагина, а записи мира, игрока, аккаунта и
фракции принадлежат захваченному миру. Имена фракций могут использоваться повторно: новая фракция с тем
же именем в том же мире прочитает существующую запись. Данные не стираются автоматически при загрузке,
смене мира, пересоздании фракции или выключении. Для намеренного сброса используйте `remove(...)` или
`clear()`.

Пользовательские области получают namespace по идентификатору плагина. Два плагина могут использовать
одинаковые `scope` и `id` без коллизий; внутри одного плагина переданные `scope` и `id` сохраняются
ровно как есть. Пользовательские записи не привязываются к миру автоматически; добавляйте мир в `scope`
или `id`, если данные зависят от мира.

### 🧠 Значения и типизированные ключи

Поддерживаются `String`, `Boolean`, `Integer`, `Long`, `Float`, `Double` и `UUID`. Float и double должны
быть конечными. Примитивы, коллекции, карты и Java-сериализация не поддерживаются. В `DataKey`
используйте классы-обёртки.

`DataKey.of(name, type)` проверяет имя (непустое, не длиннее 256 символов) и тип значения. `get(key,
fallback)` возвращает fallback, если ключ отсутствует или сохранённое значение несовместимо. Числового
расширения, сужения или преобразования строк нет. Удобные геттеры (`getInt`, `getLong`, `getDouble`,
`getFloat`, `getBoolean`, `getString`, `getUuid`) используют то же правило fallback.

```java
DataKey<UUID> OWNER = DataKey.of("owner", UUID.class);
UUID owner = data.get(OWNER, null);       // null when missing or not a UUID
data.set(OWNER, UUID.randomUUID());
boolean hasOwner = data.has("owner");
```

`set` проверяет значение и обновляет память; SQLite при этом не изменяется. `setAsync` сохраняет значение
и запрашивает flush. `remove` и `clear` помечают удаления в памяти для следующего flush.

### 💾 Запись, счётчики и надёжность

`set`, `remove`, `clear`, `increment` и `decrement` работают в памяти и помечают запись изменённой.
Изменения становятся надёжными только после успешного flush. Используйте `PersistentData.flushAsync()`
или `Data.flushAsync(plugin)` и дожидайтесь будущего там, где блокировка допустима.

У счётчиков два режима:

- `increment(key, delta)` сразу возвращает новое значение; оно ещё не подтверждено на диске.
- `incrementAsync(key, delta)` увеличивает счётчик и выполняет flush, завершаясь подтверждённым значением.

То же относится к `setAsync`: будущее завершается после flush изменения. Неудачный flush сохраняет
изменённое состояние в памяти. Повторяйте `flushAsync`; **не** вызывайте `increment` повторно как retry:
хранилище записывает абсолютное значение из памяти, и следующий flush не применит приращение дважды.
Поэтому ошибка flush и повтор не удваивают счётчик. Значения всё равно теряются, если процесс завершится
до успешного flush.

```java
Data.loadCustomAsync(plugin, "rewards", "daily")
        .thenCompose(data -> data.incrementAsync("claims", 1L))
        .thenAccept(confirmed -> Scheduler.get().runNextTick(this,
                () -> LOGGER.info("Confirmed claims: {}", confirmed)))
        .exceptionally(failure -> {
            LOGGER.warn("Claim counter not confirmed; retry Data.flushAsync later", failure);
            return null;
        });
```

### ⚙️ Жизненный цикл, flush и файл хранилища

`Data` лениво открывает `avrix-storage.db` через `Databases.open(plugin, "avrix-storage")` в виртуальном
потоке. Открытие single-flight на плагин. Неудачное ленивое открытие отбрасывается, и следующая загрузка
повторяет попытку с новым хранилищем.

Общий слушатель жизненного цикла устанавливается при первом использовании и снимается после закрытия
или ошибки последнего хранилища. Он выполняет flush:

- всех хранилищ при начале нативного сохранения сервера (`SERVER_SAVE_PHASE` `STARTED`);
- только хранилищ, подключённых к данным игроков, при отключении игрока;
- всех хранилищ при `SERVER_STOPPING`;
- всех хранилищ периодически через общий `Scheduler`, пока активно хотя бы одно хранилище (по умолчанию
  каждые 30 секунд).

При подключении игрока `Data` предзагружает запись этого игрока для хранилищ, которые уже загружали
данные игрока или аккаунта (`Data.loadPlayerAsync` или `Data.loadAccountAsync`). Мир и точное имя
захватываются в момент подключения. Остальные хранилища предзагрузку не выполняют.

`Data.closeAsync(plugin)` останавливает новую работу с данными и выполняет flush хранилища; дескриптор
базы он не закрывает. Обычная ошибка flush возвращается через будущее и не повторяется автоматически.
При закрытии повторяется только ошибка `QUEUE_FULL`, не дольше двух секунд; любая другая ошибка
возвращается сразу. `Data.shutdown()` — путь завершения Avrix API, плагины не должны его вызывать.
Когда плагин завершается, остановите его источники работы (команды, события, запланированные задачи),
затем вызовите `Databases.closeAll(plugin)`. `Databases.closeAll` распознаёт `avrix-storage.db`,
сбрасывает данные до закрытия дескриптора и ожидает освобождения ограниченное время (две секунды).

```java
@Override
public void onShutdown() {
    // Stop producers first: unregister commands/events and cancel scheduled tasks.
    Databases.closeAll(plugin);
}
```

Один и тот же `avrix-storage.db` совместно используют `Data`, постоянный планировщик и сохранённые
регионы. Не открывайте его прямым SQL, не создавайте второго писателя и не закрывайте отдельно, пока
`Data` его использует. Используйте публичный `Data` API; внутренняя таблица и схема не являются
стабильным контрактом прямого доступа.

### 📦 Ограничения кэша и вытеснение

Кэш в памяти содержит не более 4096 записей на плагин; учитываются загруженные записи и загрузки,
которые ещё выполняются, включая записи игроков и аккаунтов. При заполнении вытесняется наименее
недавно использованная чистая запись; её дескриптор `PersistentData` становится недействительным, и
последующий доступ выбрасывает `IllegalStateException`. Загрузите запись снова, чтобы получить новый
дескриптор и перечитать её из SQLite. Изменённые записи и записи, которые ещё загружаются, не
вытесняются, поэтому выполняйте flush до достижения лимита; если все записи изменены или загружаются,
новая загрузка завершается `IllegalStateException`.

Одна запись может содержать до 100 000 изменённых ключей. `set`, `remove`, `clear` и изменения счётчиков
учитываются в лимите; превышение выбрасывает `IllegalStateException`. Для записей с большим числом ключей
выполняйте flush регулярно.

### 🧾 Ошибки и правила

- Синхронные геттеры (`server`, `world`, `player`, `account`, `faction`, `custom`) работают только с
  кэшем. Они выбрасывают `IllegalStateException`, если хранилище холодное, ещё открывается, закрыто или
  запись не закэширована. Они никогда не открывают базу и не выполняют SQL-запрос.
- Сначала всегда загружайте асинхронно и дожидайтесь будущего (или используйте его callback) перед
  вызовом геттера. `Data.load*` проверяет аргументы и мир до создания хранилища; ошибки базы и загрузки
  завершают возвращённое будущее исключительно.
- Не используйте дескриптор `PersistentData` после вытеснения из кэша; загрузите его снова через `Data`.
- Не блокируйте игровой или рендер-поток. Для работы в игровом потоке используйте `Scheduler`, а callback
  держите коротким.
- Не вызывайте `Data.shutdown()`; это глобальный запасной путь жизненного цикла API.
- Дожидайтесь `Data.flushAsync(plugin)` или `PersistentData.flushAsync()`, когда нужна точка надёжности.
  Автоматические flush жизненного цикла — это best-effort контрольные точки, а не замена явному ожиданию.

### 🧭 Справочник методов

| Метод | Возвращает | Описание |
|:------|:-----------|:---------|
| `Data.loadCustomAsync(plugin, scope, id)` | `CompletableFuture<PersistentData>` | Загружает пользовательскую запись с namespace плагина. |
| `Data.loadServerAsync(plugin)` | `CompletableFuture<PersistentData>` | Загружает серверную запись плагина. |
| `Data.loadWorldAsync(plugin)` | `CompletableFuture<PersistentData>` | Загружает запись текущего мира. |
| `Data.loadPlayerAsync(plugin, player)` / `(plugin, username)` | `CompletableFuture<PersistentData>` | Загружает запись мира + точного имени игрока. |
| `Data.loadAccountAsync(plugin, account)` | `CompletableFuture<PersistentData>` | Загружает запись игрока, связанную с именем аккаунта. |
| `Data.loadFactionAsync(plugin, faction)` | `CompletableFuture<PersistentData>` | Загружает запись мира + имени фракции. |
| `Data.server(plugin)` / `world(plugin)` / `player(plugin, player)` / `account(plugin, account)` / `faction(plugin, faction)` / `custom(plugin, scope, id)` | `PersistentData` | Геттеры только из кэша; при промахе выбрасывают `IllegalStateException`. |
| `Data.flushAsync(plugin)` | `CompletableFuture<Void>` | Сбрасывает все накопленные изменения хранилища плагина. |
| `Data.closeAsync(plugin)` | `CompletableFuture<Void>` | Останавливает новую работу и выполняет flush; базу не закрывает. |
| `PersistentData.set` / `set(DataKey, value)` | `void` | Пишет в память и помечает ключ изменённым. |
| `PersistentData.get` / `getInt` / `getLong` / `getDouble` / `getFloat` / `getBoolean` / `getString` / `getUuid` | значение | Читает память и возвращает fallback при отсутствии или несовместимости. |
| `PersistentData.has` / `keys` / `remove` / `clear` | разное | Проверяет ключи или помечает их на удаление. |
| `PersistentData.increment` / `decrement` | `long` | Меняет счётчик в памяти и возвращает новое значение. |
| `PersistentData.incrementAsync` | `CompletableFuture<Long>` | Меняет счётчик и завершается подтверждённым значением после flush. |
| `PersistentData.setAsync` | `CompletableFuture<Void>` | Сохраняет значение и завершается после flush. |
| `PersistentData.flushAsync` | `CompletableFuture<Void>` | Сбрасывает изменения; при ошибке повторите. |
