package io.github.brov3r.survivex.backup;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.permissions.PermissionsManager;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.ZomboidFileSystem;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.network.GameServer;
import zombie.network.ServerMap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Registers the manual {@code /backup} command and its status views.
 * <p>
 * The command only queues a request and the normal world save. The save is completed by the game,
 * then the {@code ZipBackup.onPeriod} hook starts the background worker. The backup directory and
 * the server name are resolved lazily on the tick that starts the worker, never during plugin
 * initialization or command registration.
 */
public final class BackupCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(BackupCommands.class);
    private static final String PERMISSION_BACKUP = "survivex.backup";
    private static final String COMMAND_BACKUP = "backup";

    /**
     * Prevents instantiation of the static registration entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private BackupCommands() {
        throw new UnsupportedOperationException("This is an entrypoint class and cannot be instantiated.");
    }

    /**
     * Registers the {@code backup} command with the {@code worldbackup} alias.
     *
     * @param book       command book that owns registration, configuration and translations
     * @param database   open SurviveX database used for the {@code survivex.db} snapshot
     * @param checkpoint supplier that starts the history and counter checkpoint on the server tick
     * @throws NullPointerException if an argument is null
     */
    public static void register(CommandBook book, SqliteDatabase database,
                                Supplier<CompletableFuture<Void>> checkpoint) {
        Objects.requireNonNull(book, "Command book cannot be null");
        BackupCoordinator coordinator = new BackupCoordinator(database, checkpoint,
                () -> Path.of(ZomboidFileSystem.instance.getCacheDir(), "backups", "survivex"),
                () -> GameServer.serverName,
                () -> Path.of(ZomboidFileSystem.instance.getSaveDir(), "Multiplayer", GameServer.serverName));
        BackupCoordinator.install(coordinator);
        book.messages(messages());
        book.add(COMMAND_BACKUP, "worldbackup", "backup [status|list]", PERMISSION_BACKUP, 0,
                context -> execute(book, coordinator, context));
    }

    /**
     * Clears the coordinator installed by this plugin instance.
     * <p>
     * Call this during plugin shutdown after commands have been unregistered. A running worker is
     * left to the vanilla shutdown wait and publishes nothing after its database is closed.
     */
    public static void shutdown() {
        BackupCoordinator.shutdownActive();
    }

    private static String execute(CommandBook book, BackupCoordinator coordinator, CommandContext context) {
        if (context.length() > 1) {
            return book.text("backup-usage", book.syntax(COMMAND_BACKUP));
        }
        if (context.isPlayer()) {
            IsoPlayer player = context.player();
            if (player == null || !PermissionsManager.hasCapability(player, Capability.SaveWorld)) {
                return book.text("denied");
            }
        }

        if (context.length() == 0) {
            return request(book, coordinator);
        }
        String action = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if ("status".equals(action)) {
            return status(book, coordinator);
        }
        if ("list".equals(action)) {
            return list(book, coordinator, context);
        }
        return book.text("backup-usage", book.syntax(COMMAND_BACKUP));
    }

    private static String request(CommandBook book, BackupCoordinator coordinator) {
        BackupJob job = coordinator.request();
        if (job == null) {
            Optional<BackupJob.Snapshot> active = coordinator.activeSnapshot();
            if (active.isPresent()) {
                BackupJob.Snapshot snapshot = active.get();
                return book.text("backup-busy", coordinator.displayServerName(), snapshot.id(),
                        state(book, snapshot.state()));
            }
            return book.text("backup-unavailable", coordinator.displayServerName());
        }

        try {
            ServerMap.instance.QueueSaveAll();
        } catch (RuntimeException ex) {
            coordinator.cancel(job, "Could not queue the world save");
            LOGGER.error("Could not queue the world save for backup {}", job.id(), ex);
            return book.text("backup-failed", coordinator.displayServerName());
        }
        return book.text("backup-scheduled", job.id(), coordinator.displayServerName());
    }

    private static String status(CommandBook book, BackupCoordinator coordinator) {
        String serverName = coordinator.displayServerName();
        Optional<BackupJob.Snapshot> active = coordinator.activeSnapshot();
        if (active.isPresent()) {
            return status(book, serverName, active.get());
        }

        List<BackupJob.Snapshot> recent = coordinator.recentSnapshots();
        if (!recent.isEmpty()) {
            return status(book, serverName, recent.get(0));
        }

        try {
            List<BackupStore.BackupRecord> completed = coordinator.completedBackups();
            if (!completed.isEmpty()) {
                BackupStore.BackupRecord latest = completed.get(0);
                return book.text("backup-status", latest.id(), serverName,
                        book.fragment("backup-state-completed"));
            }
        } catch (IOException ex) {
            LOGGER.warn("Could not list completed backups", ex);
            return book.text("backup-list-failed", serverName);
        }
        return book.text("backup-none", serverName);
    }

    private static String status(CommandBook book, String serverName, BackupJob.Snapshot snapshot) {
        String reply = book.text("backup-status", snapshot.id(), serverName, state(book, snapshot.state()));
        if (snapshot.error() != null && !snapshot.error().isBlank()) {
            reply += "\n" + book.text("backup-status-error", snapshot.error());
        }
        return reply;
    }

    private static String list(CommandBook book, BackupCoordinator coordinator, CommandContext context) {
        String serverName = coordinator.displayServerName();
        if (!context.source().isConsole()) {
            return book.text("backup-list-console", serverName);
        }

        Map<UUID, Object> states = new LinkedHashMap<>();
        for (BackupJob.Snapshot snapshot : coordinator.recentSnapshots()) {
            states.putIfAbsent(snapshot.id(), state(book, snapshot.state()));
        }
        try {
            for (BackupStore.BackupRecord record : coordinator.completedBackups()) {
                states.putIfAbsent(record.id(), book.fragment("backup-state-completed"));
            }
        } catch (IOException ex) {
            LOGGER.warn("Could not list completed backups", ex);
            return book.text("backup-list-failed", serverName);
        }
        if (states.isEmpty()) {
            return book.text("backup-list-empty", serverName);
        }

        StringBuilder reply = new StringBuilder(book.text("backup-list-header", serverName));
        for (Map.Entry<UUID, Object> entry : states.entrySet()) {
            reply.append('\n').append(book.text("backup-list-entry", entry.getKey(), entry.getValue()));
        }
        return reply.toString();
    }

    private static Object state(CommandBook book, BackupJob.State state) {
        String key = switch (state) {
            case QUEUED -> "backup-state-queued";
            case RUNNING -> "backup-state-running";
            case COMPLETED -> "backup-state-completed";
            case FAILED -> "backup-state-failed";
        };
        return book.fragment(key);
    }

    private static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("backup-scheduled",
                "Backup job {0} scheduled on server {1}; the world save will finish before the archive starts.");
        defaults.put("backup-busy", "A backup is already active on server {0}: {1} ({2}).");
        defaults.put("backup-unavailable", "A backup cannot be started on server {0} right now.");
        defaults.put("backup-failed", "The backup on server {0} could not be queued.");
        defaults.put("backup-usage", "Usage: /{0}");
        defaults.put("backup-status", "Backup {0} on server {1}: {2}.");
        defaults.put("backup-status-error", "Last error: {0}");
        defaults.put("backup-none", "No backup jobs are known on server {0}.");
        defaults.put("backup-list-console", "The backup ID list is available only in the server console.");
        defaults.put("backup-list-header", "Recent backup IDs on server {0}:");
        defaults.put("backup-list-entry", "{0} - {1}");
        defaults.put("backup-list-empty", "No completed backups were found on server {0}.");
        defaults.put("backup-list-failed", "The backup list for server {0} could not be read.");
        defaults.put("backup-state-queued", "queued");
        defaults.put("backup-state-running", "running");
        defaults.put("backup-state-completed", "completed");
        defaults.put("backup-state-failed", "failed");
        return defaults;
    }
}
