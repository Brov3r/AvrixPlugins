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
