[Главная](../wiki-language.md) > [Документация](wiki-main.md) > Планировщик задач

# ⏱️ Планировщик задач

Через `Scheduler.get()` можно поставить короткий обработчик в очередь игрового потока клиента или выделенного
сервера либо в очередь потока отрисовки клиента. Ставить и отменять задачи можно из любого потока. Если нужно
отреагировать на подключение игрока, загрузку мира или другое действие в игре, начните с [игровых событий](wiki-events.md).

---

### 👥 Записывайте число игроков в журнал каждые десять секунд

Укажите `environment: "server"` в `metadata.yml` плагина и зарегистрируйте
`com.example.online.OnlinePlayersPlugin` в `entrypoints.main`. Получайте число игроков при каждом запуске
обработчика, чтобы учитывать новые подключения и выходы.

```java
package com.example.online;

import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

public final class OnlinePlayersPlugin implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(OnlinePlayersPlugin.class);

    @Override
    public void onInitialize(PluginData pluginData) {
        Scheduler.get().runRepeatingOnTick(this, Duration.ZERO, Duration.ofSeconds(10),
                () -> LOGGER.info("Online players: {}", PlayerLookupUtils.getOnlinePlayerCount()));
    }

    @Override
    public void onShutdown() {
        Scheduler.get().cancelAll(this);
    }
}
```

Найдите `Online players: 0` в журнале пустого сервера, затем подключитесь и проверьте следующую запись.
Игровая очередь обрабатывается, даже если на выделенном сервере нет игроков, мир стоит на паузе или не приходят пакеты.

### 📥 Прочитайте файл в фоновом потоке и отправьте текст в чат сервера

Добавьте в серверный плагин из предыдущего примера импорты, поле и методы, замените `onShutdown` и вызовите
`registerAnnouncementCommand()` в `onInitialize`. [Команда консоли](wiki-commands.md) прочитает файл
в фоновом потоке и передаст текст в `runNextTick`; обработчик отправит сообщение в чат в игровом потоке.

```java
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandMetadata;
import com.avrix.api.commands.CommandScope;
import com.avrix.api.utils.ChatMessageUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
```

```java
private final ExecutorService worker = Executors.newSingleThreadExecutor();

private void registerAnnouncementCommand() {
    CommandMetadata metadata = CommandMetadata.builder()
            .name("announcemotd")
            .scope(CommandScope.CONSOLE)
            .build();
    CommandManager.register(this, context -> announceFromFile(Path.of("motd.txt")), metadata);
}

private synchronized String announceFromFile(Path path) {
    if (worker.isShutdown()) {
        return "Plugin is stopping.";
    }
    worker.execute(() -> {
        try {
            enqueueAnnouncement(Files.readString(path));
        } catch (IOException | RejectedExecutionException exception) {
            LOGGER.warn("Could not schedule announcement from {}", path, exception);
        }
    });
    return "Reading " + path;
}

private synchronized void enqueueAnnouncement(String message) {
    if (!worker.isShutdown()) {
        Scheduler.get().runNextTick(this, () -> {
            if (!ChatMessageUtils.broadcast(message)) {
                LOGGER.warn("Announcement was empty or server chat was unavailable");
            }
        });
    }
}

@Override
public synchronized void onShutdown() {
    worker.shutdownNow();
    Scheduler.get().cancelAll(this);
    CommandManager.unregisterAll(this);
}
```

Положите непустой `motd.txt` в рабочий каталог сервера, подключитесь и введите `announcemotd` в консоли сервера.
Сообщение должно появиться в чате сервера. Если файла нет, в журнале будут путь к файлу и ошибка чтения.
Читайте файлы и делайте сетевые запросы в фоновом потоке; в игровом потоке и в потоке отрисовки не ждите
результата через `get()` или `join()`. Синхронизация не даёт поставить объявление в очередь, если чтение
закончилось после остановки плагина.

### 🖼️ Игровой тик, кадр отрисовки или Avrix UI

- Используйте **игровую очередь** для работы с состоянием игры. На клиенте тики идут и в меню: перед обращением
  к миру, игроку или Lua проверьте, что они готовы.
- Используйте **очередь отрисовки** на клиенте, когда нужен текущий контекст OpenGL игры. `runNextFrame`
  выполняет задачу до смены буферов; для задержки или повторения подойдут `runLaterOnRender` и
  `runRepeatingOnRender`. Выделенный сервер даже с графическим интерфейсом отклоняет такие задачи с
  `RejectedExecutionException`.
- Для виджетов оверлея используйте [`AvrixUi.add(...)` или `AvrixUi.run(...)`](wiki-ui.md).
  `AvrixUi.run` дожидается готовности оверлея; при сбое или закрытии оверлея обработчик может быть пропущен.
  Рисуйте примитивы в обработчике отрисовки `RawDrawWidget`. Avrix UI ставит задачи от имени собственного
  владельца, поэтому `cancelAll(this)` не отменяет эти обработчики.

### 🕒 Время выполнения и отмена

- `runNextTick` и `runNextFrame` всегда ставят задачу в очередь. Для разовой игровой задачи с задержкой
  используйте `runLaterOnTick`. Задержка измеряется по монотонным часам; задача выполняется в первом проходе
  очереди, начавшемся в момент её истечения или позже. Нулевая задержка означает ближайший проход.
  Длительности неотрицательны и в наносекундах должны помещаться в знаковое 64-битное целое; интервал повторения
  должен быть положительным.
- Интервал повторения отсчитывается от завершения обработчика. После задержки цикла пропущенные запуски
  не наверстываются. Ошибка обработчика записывается в журнал; очередь продолжает работу, включая будущие
  повторы. `VirtualMachineError` пробрасывается дальше.
- За проход выполняются только задачи, которые уже стояли в очереди и были готовы в момент его начала.
  Задачи, добавленные во время прохода, ждут следующего подходящего прохода, даже при повторном входе в обработку.
  При равных сроках задачи одной очереди выполняются в порядке постановки. Обе очереди независимы, и их
  обработчики могут работать одновременно.
- Сохраните возвращённый `ScheduledTask`, чтобы отменить одну задачу. `cancel()` возвращает `true`, если она
  была активна. `isDone()` показывает, что задача завершилась или отменена; `isCancelled()` позволяет отличить
  отмену. Если обработчик уже взят на выполнение, он может закончить работу, но больше не запустится.
- Для задач с общим временем жизни используйте один и тот же объект-владелец (`==`), отличный от `null`.
  `cancelAll(owner)` возвращает число существующих задач, отменённых в обеих очередях. Остановите всё, что
  может поставить новые задачи от имени владельца, и отмените оставшиеся в `onShutdown` или при отдельной
  остановке плагина. При остановке Avrix API отменяет все оставшиеся задачи и больше не принимает новые,
  выбрасывая `RejectedExecutionException`.

### 💾 Задачи, которые переживают перезапуск

`PersistentScheduler` (Avrix API `1.7.0+`, Avrix Loader `2.7.0+`) хранит задачи в `avrix-storage.db` плагина
и вызывает обработчик в игровом тике, когда подходит срок. Экземпляр создаётся для плагина:
`Scheduler.get().persistent(pluginData)`. Зарегистрируйте обработчики и дождитесь `readyAsync()`, прежде чем
ставить задачи или читать их. Если `readyAsync()` завершился ошибкой, этот экземпляр непригоден: повторный
вызов `Scheduler.get().persistent(pluginData)` вернёт новый планировщик, а обработчики нужно зарегистрировать
заново. Планировщики других плагинов при этом не затрагиваются.
Серверный плагин ниже (`environment: "server"`) предлагает одну и ту же
повторяющуюся задачу при каждом запуске, а `scheduleAsync` вставляет её только один раз.
`PersistentTask.once(id, handlerId, payload, scheduledAt)` создаёт разовый запуск, а
`PersistentTask.repeating(id, handlerId, payload, scheduledAt, interval, policy)` повторяет его до отмены.

```java
package com.example.reminder;

import com.avrix.api.database.Databases;
import com.avrix.api.scheduler.MissedRunPolicy;
import com.avrix.api.scheduler.PersistentScheduler;
import com.avrix.api.scheduler.PersistentTask;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;

public final class ReminderPlugin implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(ReminderPlugin.class);

    private PluginData pluginData;

    @Override
    public void onInitialize(PluginData data) {
        pluginData = data;
        PersistentScheduler scheduler = Scheduler.get().persistent(data);
        scheduler.register("announce", task -> {
            if (!ChatMessageUtils.broadcast(task.payload())) {
                LOGGER.warn("Task {} was empty or server chat was unavailable", task.id());
            }
        });
        scheduler.readyAsync()
                .thenCompose(ready -> scheduler.scheduleAsync(PersistentTask.repeating(
                        "daily-reward-reminder", "announce", "Claim your daily reward with /reward",
                        Instant.now(), Duration.ofHours(1), MissedRunPolicy.RUN_ONCE)))
                .exceptionally(failure -> {
                    LOGGER.warn("Could not store the daily reward reminder", failure);
                    return null;
                });
    }

    @Override
    public void onShutdown() {
        // Stop producers (commands, events, tick tasks) before closing the shared storage file.
        Scheduler.get().cancelAll(this);
        Databases.closeAll(pluginData);
    }
}
```

| Метод | Возвращает | Описание |
|:------|:-----------|:---------|
| `register(handlerId, handler)` | `void` | Связывает идентификатор с обработчиком, который получает задачу к сроку. |
| `unregister(handlerId)` | `boolean` | Убирает связь и сообщает, была ли она зарегистрирована; задачи ждут повторной регистрации. |
| `scheduleAsync(task)` | `CompletableFuture<Boolean>` | Вставляет задачу, если такого `id` нет; `false`, если задача уже есть. |
| `cancelAsync(id)` | `CompletableFuture<Boolean>` | Удаляет ожидающую задачу; `true`, если удалена, `false`, если такой задачи нет. |
| `rescheduleAsync(id, instant)` | `CompletableFuture<Boolean>` | Переносит ожидающую задачу на новое время и сообщает, применён ли перенос. |
| `findAsync(id)` | `CompletableFuture<Optional<PersistentTask>>` | Читает сохранённую задачу, в том числе ожидающий повтор. |
| `scheduleAllAsync(tasks)` | `CompletableFuture<Integer>` | Вставляет пакет не более чем из 4096 задач; возвращает число вставленных. |

- **Доставка не менее одного раза.** Ключ идемпотентности — `id` + `scheduledAt`. Падение между выполнением
  обработчика и удалением задачи или исключение в обработчике повторяют запуск, поэтому обработчик должен
  безопасно переживать повторный вызов с тем же ключом. Ошибка обработчика записывается в журнал; срок задачи
  сохраняется, а запуск снова становится готовым примерно через 5 секунд.
- **Отклонённые публичные вызовы завершаются ошибкой, а не ждут.** Если очередь записи общего хранилища
  заполнена, `scheduleAsync`, `scheduleAllAsync`, `cancelAsync`, `rescheduleAsync` и `findAsync` завершаются
  исключением `DatabaseException` (`DatabaseError.QUEUE_FULL`). Планировщик такие вызовы не повторяет:
  повторите их после разгрузки очереди или сохраняйте данные меньшими пакетами.
- **Служебные операции повторяются сами.** Подтверждение, встретившее полную очередь или не сумевшее
  отправиться, сохраняется и повторяется примерно через 250 мс, пока планировщик работает; обработчик для
  этого повтора заново не вызывается. Неудачный поиск задач повторяется примерно через секунду. Если хранилище
  закроется раньше, неотправленные подтверждения отбрасываются с записью в журнале.
- **Обработчики выполняются в игровом тике.** В них нельзя обращаться к SQLite и блокировать поток. Future
  может завершиться в фоновом потоке или, если результат уже готов либо вызов отклонён, в вызывающем потоке.
  Не вызывайте `get()` или `join()`; игровую работу передавайте в `Scheduler.get().runNextTick(...)`.
  Не храните в задаче игровые объекты: после перезапуска остаётся только строковый `payload`.
- **Отмена не гарантирует остановку.** `cancelAsync(id)` убирает ожидающую задачу, но обработчик, уже взятый
  на выполнение, может закончить работу; `unregister(handlerId)` не прерывает текущий запуск.
- **Неизвестный обработчик не теряет задачу.** Задача с незарегистрированным `handlerId` остаётся в базе
  и выполнится, когда обработчик зарегистрируют.
- **`id` устраняет дубликаты только среди ожидающих задач.** После выполнения или отмены `id` снова свободен.
  Не добавляйте завершённую разовую задачу при каждом запуске и не считайте `findAsync` доказательством:
  пустой результат означает также отмену или отсутствие задачи. Если нужно знать, состоялся ли запуск,
  храните надёжную запись идемпотентности, например в [Data API](wiki-data.md).
- **Пропущенные запуски** определяет `MissedRunPolicy`: `SKIP` отбрасывает сохранённый запуск, срок которого
  раньше запуска планировщика, а запуск, который лишь опоздал в текущем сеансе, всё равно выполняется; `RUN_ONCE`
  делает один догоняющий запуск и продолжает с ближайшего выровненного момента; `CATCH_UP` выполняет по одному
  запуску на каждый пропущенный, не более одного за тик, сохраняя исходный `scheduledAt` запуска и сдвигаясь
  ровно на один интервал, пока не догонит график.
- **Бюджет на тик.** За один тик выбирается не более 16 постоянных задач на владельца и 64 на все плагины
  независимо от политики; задачи, пропущенные по политике, тоже считаются, остальное ждёт следующих тиков.
  Владельцы обходятся по кругу, поэтому занятый плагин не задерживает остальные, даже если готовых задач больше
  64. Страница поиска содержит не более 64 задач. Сначала она резервирует по одной готовой задаче на каждый
  обработчик, затем заполняет оставшиеся места по ближайшему сроку и меняет начальный обработчик от страницы к
  странице, поэтому занятый обработчик не скрывает остальные, а обработчики после 64-го не пропускаются постоянно.
  Если полная страница содержит готовые задачи, задачи с более поздним сроком отбрасываются и загружаются позже,
  освобождая место готовым.
- **Время в UTC.** `Instant` хранится и сравнивается с точностью до миллисекунд; более мелкая разница
  отбрасывается, поэтому задавайте время целыми миллисекундами, если важен точный ключ.
- **Постоянные и обычные задачи независимы.** `cancelAll(owner)` отменяет только задачи игрового тика
  и отрисовки. Постоянные задачи удаляет `cancelAsync(id)`, а `unregister(handlerId)` убирает только обработчик.
- **Один файл хранилища.** Задачи лежат в том же `avrix-storage.db`, что и записи [Data API](wiki-data.md).
  Не открывайте его через SQL и не закрывайте сами: остановите источники работы, затем вызовите
  `Databases.closeAll(pluginData)`.
