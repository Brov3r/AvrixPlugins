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
