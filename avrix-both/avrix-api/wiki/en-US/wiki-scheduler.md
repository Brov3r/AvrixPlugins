[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Scheduler API

# ⏱️ Scheduler API

Use `Scheduler.get()` to queue short callbacks on the game thread (client or dedicated server) or on the
client render thread. You can submit and cancel tasks from any thread. For work that should happen in response
to a player joining, a world loading, or another game action, look for a [game event](wiki-events.md) first.

---

### 👥 Log the online player count every ten seconds

Set `environment: "server"` in your plugin's `metadata.yml` and register `com.example.online.OnlinePlayersPlugin`
under `entrypoints.main`. Read the count on each tick callback so it reflects connections and disconnections.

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

Look for `Online players: 0` in the empty server's log, then connect a player and check the next count.
The game queue runs even when the dedicated server is empty, paused, or receiving no packets.

### 📥 Read a file on a worker and post to server chat

Add the imports and members below to the server plugin above, replace its `onShutdown`, and call
`registerAnnouncementCommand()` in `onInitialize`. The [console command](wiki-commands.md) reads a file on a
worker and passes its text to `runNextTick`; the callback posts to chat on the game thread.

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

Place a non-empty `motd.txt` in the server's working directory, connect a player, and enter `announcemotd` in the
server console. The message should appear in server chat. If the file is missing, look for the file path and
exception in the server log. Keep disk and network I/O on the worker; avoid waiting for a worker with `get()` or
`join()` on the game or render thread. The synchronized methods prevent a file read from queuing an announcement
after the plugin has stopped.

### 🖼️ Choose between game ticks, render frames, and Avrix UI

- Use the **game queue** for game state. Client ticks also run in the menu; check that the world, player, or Lua
  state you need is ready before touching it.
- Use the **render queue** for client work that needs the game's current OpenGL context. `runNextFrame` runs before
  the buffer swap; use `runLaterOnRender` or `runRepeatingOnRender` for delayed or repeated render work. A dedicated
  server, including one with a GUI, rejects render submissions with `RejectedExecutionException`.
- Use [`AvrixUi.add(...)` or `AvrixUi.run(...)`](wiki-ui.md) for overlay widgets. `AvrixUi.run` waits for the overlay
  to be ready and a failed or closed overlay can drop the callback. Raw drawing belongs in a `RawDrawWidget` draw
  callback. Avrix UI queues work under its own owner, so `cancelAll(this)` does not cancel those callbacks.

### 🕒 Timing and cancellation

- `runNextTick` and `runNextFrame` always enqueue. Use `runLaterOnTick` for a one-off game task after a delay.
  Delays use monotonic time and run on the first queue pass at or after the deadline. Zero means the next pass.
  Durations must be non-negative and fit in a signed 64-bit nanosecond count; repeat intervals must be positive.
- Repeat intervals start when the callback finishes. A stall does not trigger catch-up runs. Callback failures
  are logged and the queue continues, including future repeats; `VirtualMachineError` propagates.
- Each pass only runs tasks already queued and due when it begins. Tasks queued during that pass wait for the next
  eligible pass, even on re-entry. Equal deadlines run in enqueue order within a queue. The two queues are independent
  and their callbacks can run concurrently.
- Save the returned `ScheduledTask` to cancel one task. `cancel()` returns `true` if the task was active.
  `isDone()` indicates completion or cancellation; `isCancelled()` distinguishes cancellation. A callback already
  claimed for execution can still finish, with no further runs after cancellation.
- Use the same non-null owner object (`==`) for tasks that share a lifetime. `cancelAll(owner)` returns the number
  of existing tasks it cancelled across both queues. Stop anything that can submit work for that owner and cancel
  the remaining tasks from `onShutdown` or your plugin's own stop path. When Avrix API stops, it cancels all
  outstanding tasks and permanently rejects new submissions with `RejectedExecutionException`.

### 💾 Keep tasks across restarts

`PersistentScheduler` (Avrix API `1.7.0+`, Avrix Loader `2.7.0+`) stores tasks in the plugin's `avrix-storage.db`
and calls a handler on the game tick when a task is due. Get the per-plugin instance with
`Scheduler.get().persistent(pluginData)`, register handlers, then await `readyAsync()` before scheduling or querying.
If `readyAsync()` fails, that handle cannot be used: call `Scheduler.get().persistent(pluginData)` again for a
fresh scheduler and re-register its handlers. Other plugins keep their schedulers.
The server plugin below (`environment: "server"`) offers the same repeating task on every start;
`scheduleAsync` inserts it only once.
`PersistentTask.once(id, handlerId, payload, scheduledAt)` creates a single run, while
`PersistentTask.repeating(id, handlerId, payload, scheduledAt, interval, policy)` repeats until cancelled.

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

| Method | Returns | Description |
|:-------|:--------|:------------|
| `register(handlerId, handler)` | `void` | Binds an id to a callback that receives the due task. |
| `unregister(handlerId)` | `boolean` | Removes the binding and reports whether it was registered; stored tasks wait for it again. |
| `scheduleAsync(task)` | `CompletableFuture<Boolean>` | Inserts the task if its id is absent; `false` when such a task already exists. |
| `cancelAsync(id)` | `CompletableFuture<Boolean>` | Removes a pending task; `true` when removed, `false` when none is stored. |
| `rescheduleAsync(id, instant)` | `CompletableFuture<Boolean>` | Moves a pending task to a new time and reports whether it was applied. |
| `findAsync(id)` | `CompletableFuture<Optional<PersistentTask>>` | Reads the stored task, including a repeat that is still pending. |
| `scheduleAllAsync(tasks)` | `CompletableFuture<Integer>` | Inserts a batch of at most 4096 tasks; completes with the number inserted. |

- **Delivery is at least once.** The idempotency key is `id` + `scheduledAt`. A crash between the handler run and
  the removal, or a handler that throws and is retried, repeats that run; keep the handler safe to run twice for
  one key. A failed handler is logged, keeps its due time, and its run becomes eligible again after about 5 seconds.
- **Rejected public calls fail instead of waiting.** When the shared storage queue is full, `scheduleAsync`,
  `scheduleAllAsync`, `cancelAsync`, `rescheduleAsync` and `findAsync` complete exceptionally with
  `DatabaseException` (`DatabaseError.QUEUE_FULL`). The scheduler does not retry these calls: retry after the queue
  drains, or split the work into smaller batches.
- **Internal bookkeeping retries itself.** An acknowledgement that hits a full queue, or cannot be submitted, is
  kept and retried about 250 ms later while the scheduler is active; the handler is not invoked again for that
  retry. A failed task lookup retries about one second later. If the store is closed first, unsent acknowledgements
  are dropped and an error is logged.
- **Handlers run on the game tick.** Do not query SQLite or block there. A scheduler future may complete on a
  worker thread or, when it is already ready or the call is rejected, on the calling thread. Never call `get()` or
  `join()`; hand game access to `Scheduler.get().runNextTick(...)`. Store no game objects: only the `String`
  payload survives a restart.
- **Cancellation is best effort.** `cancelAsync(id)` removes a pending task, but a callback already claimed for
  execution may still finish; `unregister(handlerId)` does not stop a run that is already in progress.
- **Unknown handlers keep tasks.** A stored task with an unregistered `handlerId` stays in the database and runs
  once the handler is registered.
- **Ids dedupe pending work only.** After a task completes or is cancelled, its id is free for new work. Do not
  re-add a finished one-shot at startup, and do not treat `findAsync` as proof: an empty result also means
  cancelled or never created. Keep a durable idempotency record, for example in the [Data API](wiki-data.md), when
  you must know whether a run happened.
- **Missed runs** follow the task's `MissedRunPolicy`: `SKIP` drops a stored run whose scheduled time is before the
  scheduler started, while a run that is merely late in the current session still executes; `RUN_ONCE` performs one
  catching-up run, then continues at the next aligned time; `CATCH_UP` runs once per missed occurrence, at most one
  per tick, and keeps the run's original `scheduledAt`, advancing by exactly one interval until it catches up.
- **Per-tick budget.** One tick claims at most 16 persistent tasks per owner and 64 across all plugins, whatever
  their policy; tasks skipped by their policy also count, and the remainder waits for later ticks. Owners are
  visited in rotation, so a busy plugin does not starve the others, even when due work exceeds the 64-task budget.
  A lookup page holds at most 64 tasks. It reserves one due task for each handler before filling the remaining
  slots by earliest deadline, and rotates the starting handler across lookups, so a busy handler cannot hide the
  others and handlers beyond 64 are not always skipped. When a full page contains due work, tasks with later
  deadlines are dropped from it and loaded again later, so due handlers get the capacity first.
- **Times are UTC.** Instants are stored and compared at millisecond resolution; smaller differences are dropped,
  so use whole milliseconds when the exact key matters.
- **Persistent and regular tasks are separate.** `cancelAll(owner)` cancels tick and render tasks only. Remove
  persistent tasks with `cancelAsync(id)`; `unregister(handlerId)` removes the handler alone.
- **One storage file.** Tasks share `avrix-storage.db` with [Data API](wiki-data.md) records. Do not open it with
  SQL or close it yourself: stop producers, then call `Databases.closeAll(pluginData)`.
