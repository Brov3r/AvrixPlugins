package io.github.brov3r.survivex.backup;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.permissions.PermissionsManager;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.world.WipeCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Registers the chunk reset and restore commands and coordinates their persisted jobs.
 * <p>
 * The public {@link #register(CommandBook)} method only reads and writes configuration nodes; it
 * never touches the game world or the file system. {@link #beforeLoad()} runs from the server
 * entrypoint before the wipe hook and applies a pending chunk job before the world is loaded.
 */
public final class ChunkCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChunkCommands.class);

    private static final String COMMAND_RESET = "resetchunk";
    private static final String COMMAND_RESTORE = "restorechunk";
    private static final String PERMISSION_RESET = "survivex.resetchunk";
    private static final String PERMISSION_RESTORE = "survivex.restorechunk";
    private static final String NODE_CHUNKS = "chunks";
    private static final String NODE_MAX_COUNT = "max-count";
    private static final int DEFAULT_MAX_COUNT = 64;
    private static final int HARD_MAX_COUNT = 256;
    // Build 42 defines eight squares per chunk side; keep in sync with IsoChunkMap.
    private static final int CHUNK_SIZE = 8;

    private static volatile ChunkQueue queue;
    private static boolean bootHandled;

    /**
     * Prevents instantiation of the static command entrypoint.
     *
     * @throws UnsupportedOperationException always
     */
    private ChunkCommands() {
        throw new UnsupportedOperationException("This is an entrypoint class and cannot be instantiated.");
    }

    /**
     * Registers the chunk commands with their messages and configuration defaults.
     * <p>
     * This method performs no game or file-system access, so it is safe to call during plugin
     * startup before the server world exists.
     *
     * @param book command book that owns registration, configuration and translations
     */
    public static void register(CommandBook book) {
        ensureDefaults(book);
        book.messages(messages());
        book.add(COMMAND_RESET, "resetchunks",
                "resetchunk [<x> <y> [<x2> <y2>]] | status | cancel",
                PERMISSION_RESET, 0, context -> reset(book, context));
        book.add(COMMAND_RESTORE, "restorechunks",
                "restorechunk <backup-id> [<x> <y> [<x2> <y2>]] | status | cancel",
                PERMISSION_RESTORE, 0, context -> restore(book, context));
    }

    /**
     * Applies a pending chunk job before the world is loaded.
     * <p>
     * The server entrypoint calls this method before its wipe hook and before the world version
     * check. When a marker exists but its job cannot be resolved or applied, an
     * {@link IllegalStateException} is thrown so the server does not start with a partial or
     * unresolved chunk change. The marker is removed only after a successful application, and the
     * call is ignored after the first successful boot pass so the same job is never applied twice.
     *
     * @throws IllegalStateException if the pending job cannot be resolved or applied
     */
    public static void beforeLoad() {
        synchronized (ChunkCommands.class) {
            if (bootHandled) {
                return;
            }
            try {
                queue().applyPending();
                bootHandled = true;
            } catch (IOException ex) {
                throw new IllegalStateException(
                        "Failed to apply a pending SurviveX chunk job before world load", ex);
            } catch (RuntimeException ex) {
                throw new IllegalStateException(
                        "Failed to prepare the SurviveX chunk queue before world load", ex);
            }
        }
    }

    /**
     * Stops the background worker of the chunk queue and forgets it.
     * <p>
     * Call this during plugin shutdown after the commands have been unregistered. The queue is not
     * recreated by this method, so a later start opens a fresh queue for the then current world.
     * Calling the method more than once is safe.
     */
    public static synchronized void shutdown() {
        ChunkQueue current = queue;
        if (current == null) {
            return;
        }
        queue = null;
        bootHandled = false;
        current.close();
    }

    /**
     * Checks whether a chunk job is pending or being staged for the current world.
     * <p>
     * World-wipe scheduling uses this method under the same {@code ChunkCommands.class} monitor as
     * chunk submission, so a wipe and a chunk job cannot both start at the same time.
     *
     * @return {@code true} when a chunk operation is queued or in flight
     * @throws IOException if the queue state cannot be inspected
     */
    public static boolean pendingChunks() throws IOException {
        synchronized (ChunkCommands.class) {
            try {
                return queue().pending();
            } catch (RuntimeException ex) {
                throw new IOException("Could not inspect the SurviveX chunk queue", ex);
            }
        }
    }

    /**
     * Builds the message defaults used by the chunk commands.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("chunk-capability",
                "You need the SaveWorld capability to change world chunks.");
        defaults.put("chunk-console-coordinates",
                "Pass explicit chunk coordinates when running this command from the console.");
        defaults.put("chunk-invalid-coordinates",
                "Invalid chunk coordinates. Use non-negative whole numbers.");
        defaults.put("chunk-too-large",
                "The chunk rectangle contains more than the allowed {0} chunk(s).");
        defaults.put("chunk-invalid-backup",
                "Unknown backup id '{0}'. Use a UUID, period:N, startup:N or version:N.");
        defaults.put("chunk-busy",
                "Another chunk job is pending. Use /{0} status or /{0} cancel.");
        defaults.put("chunk-wipe-pending",
                "A world wipe is pending, so chunk changes are blocked.");
        defaults.put("chunk-queued",
                "Chunk reset job {0} queued for {1} chunk(s). It will be applied on the next server start.");
        defaults.put("chunk-staging",
                "Restore job {0} from backup {1} is staging {2} chunk(s); "
                        + "it becomes pending only after validation.");
        defaults.put("chunk-status-idle", "No chunk job is pending.");
        defaults.put("chunk-status-staging",
                "Chunk restore job {0} is staging from backup {1} ({2} chunk(s)).");
        defaults.put("chunk-status-queued",
                "Chunk {1} job {0} is pending for {2} chunk(s): {3},{4} to {5},{6}.");
        defaults.put("chunk-status-failed",
                "The last chunk job {0} failed: {1}.");
        defaults.put("chunk-cancel-idle", "There is no pending chunk job to cancel.");
        defaults.put("chunk-cancel-staging",
                "Cancelling chunk job {0}; the queue clears when staging stops.");
        defaults.put("chunk-cancel-done", "Cancelled chunk job {0}.");
        defaults.put("chunk-type-reset", "reset");
        defaults.put("chunk-type-restore", "restore");
        defaults.put("chunk-usage", "Usage: /{0}");
        return defaults;
    }

    /**
     * Materializes the configurable maximum chunk count for administrators.
     *
     * @param book command book that owns the configuration tree
     */
    private static void ensureDefaults(CommandBook book) {
        maxCount(book);
    }

    /**
     * Reads the configured maximum number of chunks in one job.
     * <p>
     * The value is clamped to the hard limit so a malformed or overly broad configuration cannot
     * widen the operation beyond the built-in safety bound.
     *
     * @param book command book that owns the configuration tree
     * @return configured count between {@code 1} and the hard limit
     */
    static int maxCount(CommandBook book) {
        CommentedConfigurationNode node = book.root().node(NODE_CHUNKS, NODE_MAX_COUNT);
        if (node.virtual()) {
            node.raw(DEFAULT_MAX_COUNT);
        }
        Object raw = node.raw();
        if (!(raw instanceof Number number)) {
            if (raw != null) {
                LOGGER.warn("Invalid chunks.{} value '{}'; default {} used",
                        NODE_MAX_COUNT, raw, DEFAULT_MAX_COUNT);
            }
            return DEFAULT_MAX_COUNT;
        }
        double numeric = number.doubleValue();
        if (!Double.isFinite(numeric) || numeric != Math.floor(numeric)) {
            LOGGER.warn("Invalid chunks.{} value '{}'; default {} used",
                    NODE_MAX_COUNT, raw, DEFAULT_MAX_COUNT);
            return DEFAULT_MAX_COUNT;
        }
        long value = number.longValue();
        if (value < 1L) {
            LOGGER.warn("Out of range chunks.{} value '{}'; default {} used",
                    NODE_MAX_COUNT, raw, DEFAULT_MAX_COUNT);
            return DEFAULT_MAX_COUNT;
        }
        if (value > HARD_MAX_COUNT) {
            LOGGER.warn("chunks.{} value '{}' exceeds the hard limit {}; clamped",
                    NODE_MAX_COUNT, raw, HARD_MAX_COUNT);
            return HARD_MAX_COUNT;
        }
        return (int) value;
    }

    /**
     * Executes the chunk reset command.
     *
     * @param book    command book used for translations, syntax and configuration
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private static String reset(CommandBook book, CommandContext context) {
        String action = action(context);
        if ("status".equals(action)) {
            return status(book);
        }
        if (!hasSaveWorld(context)) {
            return book.text("chunk-capability");
        }
        if ("cancel".equals(action)) {
            return cancel(book);
        }

        ChunkArea area;
        if (context.length() == 0) {
            area = currentArea(context);
            if (area == null) {
                return book.text("chunk-console-coordinates");
            }
        } else if (context.length() == 2) {
            area = parseArea(context.getString(0, ""), context.getString(1, ""),
                    context.getString(0, ""), context.getString(1, ""));
            if (area == null) {
                return book.text("chunk-invalid-coordinates");
            }
        } else if (context.length() == 4) {
            area = parseArea(context.getString(0, ""), context.getString(1, ""),
                    context.getString(2, ""), context.getString(3, ""));
            if (area == null) {
                return book.text("chunk-invalid-coordinates");
            }
        } else {
            return book.text("chunk-usage", book.syntax(COMMAND_RESET));
        }
        return submit(book, false, null, area);
    }

    /**
     * Executes the chunk restore command.
     *
     * @param book    command book used for translations, syntax and configuration
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private static String restore(CommandBook book, CommandContext context) {
        String action = action(context);
        if ("status".equals(action)) {
            return status(book);
        }
        if (!hasSaveWorld(context)) {
            return book.text("chunk-capability");
        }
        if ("cancel".equals(action)) {
            return cancel(book);
        }
        if (context.length() == 0) {
            return book.text("chunk-usage", book.syntax(COMMAND_RESTORE));
        }

        String backupId = context.getString(0, "").strip();
        if (!ChunkSource.validId(backupId)) {
            return book.text("chunk-invalid-backup", backupId);
        }

        int coordinates = context.length() - 1;
        ChunkArea area;
        if (coordinates == 0) {
            area = currentArea(context);
            if (area == null) {
                return book.text("chunk-console-coordinates");
            }
        } else if (coordinates == 2) {
            area = parseArea(context.getString(1, ""), context.getString(2, ""),
                    context.getString(1, ""), context.getString(2, ""));
            if (area == null) {
                return book.text("chunk-invalid-coordinates");
            }
        } else if (coordinates == 4) {
            area = parseArea(context.getString(1, ""), context.getString(2, ""),
                    context.getString(3, ""), context.getString(4, ""));
            if (area == null) {
                return book.text("chunk-invalid-coordinates");
            }
        } else {
            return book.text("chunk-usage", book.syntax(COMMAND_RESTORE));
        }
        return submit(book, true, backupId, area);
    }

    /**
     * Parses a status or cancel argument.
     *
     * @param context execution context of the sender
     * @return {@code status}, {@code cancel}, or {@code null} when the command has another form
     */
    private static String action(CommandContext context) {
        if (context.length() != 1) {
            return null;
        }
        String value = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        return "status".equals(value) || "cancel".equals(value) ? value : null;
    }

    /**
     * Resolves the chunk that contains the sending player.
     *
     * @param context execution context of the sender
     * @return one-chunk rectangle, or {@code null} when no player is attached
     */
    private static ChunkArea currentArea(CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return null;
        }
        int x = PZMath.fastfloor(player.getX() / (float) CHUNK_SIZE);
        int y = PZMath.fastfloor(player.getY() / (float) CHUNK_SIZE);
        if (x < 0 || y < 0) {
            return null;
        }
        return ChunkArea.single(new ChunkPoint(x, y));
    }

    /**
     * Parses two opposite chunk corners.
     *
     * @param x1 first horizontal argument
     * @param y1 first vertical argument
     * @param x2 second horizontal argument
     * @param y2 second vertical argument
     * @return parsed rectangle, or {@code null} when any value is invalid
     */
    private static ChunkArea parseArea(String x1, String y1, String x2, String y2) {
        return ChunkArea.parse(x1, y1, x2, y2).orElse(null);
    }

    /**
     * Checks the additional world-saving capability required from players.
     *
     * @param context execution context of the sender
     * @return {@code true} for console senders and players with {@link Capability#SaveWorld};
     * {@code false} for a player context without an attached player
     */
    private static boolean hasSaveWorld(CommandContext context) {
        if (!context.isPlayer()) {
            return true;
        }
        IsoPlayer player = context.player();
        return player != null && PermissionsManager.hasCapability(player, Capability.SaveWorld);
    }

    /**
     * Validates the rectangle against the configured limit and submits the job.
     *
     * @param book     command book used for translations and configuration
     * @param restore  {@code true} for a restore job
     * @param backupId backup identifier for a restore job, or {@code null}
     * @param area     rectangle of chunks covered by the job
     * @return localized reply for the sender
     */
    private static String submit(CommandBook book, boolean restore, String backupId, ChunkArea area) {
        int maximum = maxCount(book);
        if (area.count() > maximum) {
            return book.text("chunk-too-large", maximum);
        }

        synchronized (ChunkCommands.class) {
            ChunkQueue target;
            try {
                target = queue();
            } catch (RuntimeException ex) {
                LOGGER.error("Could not resolve the SurviveX chunk queue", ex);
                return book.text("failed");
            }
            try {
                if (WipeCommands.pendingWipe()) {
                    return book.text("chunk-wipe-pending");
                }
                if (target.pending()) {
                    return book.text("chunk-busy", restore ? COMMAND_RESTORE : COMMAND_RESET);
                }
                UUID id = target.submit(restore, backupId, area);
                return restore
                        ? book.text("chunk-staging", id, backupId, area.count())
                        : book.text("chunk-queued", id, area.count());
            } catch (IllegalStateException ex) {
                LOGGER.warn("A chunk job was rejected: {}", ex.getMessage());
                return book.text("chunk-busy", restore ? COMMAND_RESTORE : COMMAND_RESET);
            } catch (IOException ex) {
                LOGGER.error("Could not submit a SurviveX chunk job", ex);
                return book.text("failed");
            } catch (RuntimeException ex) {
                LOGGER.error("Could not submit a SurviveX chunk job", ex);
                return book.text("failed");
            }
        }
    }

    /**
     * Reports the current queue state.
     *
     * @param book command book used for translations
     * @return localized status reply
     */
    private static String status(CommandBook book) {
        try {
            synchronized (ChunkCommands.class) {
                ChunkQueue.Status status = queue().status();
                return switch (status.state()) {
                    case IDLE -> book.text("chunk-status-idle");
                    case STAGING -> book.text("chunk-status-staging", status.id(), status.backupId(),
                            count(status));
                    case QUEUED -> book.text("chunk-status-queued",
                            status.id(),
                            book.fragment(status.restore() ? "chunk-type-restore" : "chunk-type-reset"),
                            count(status),
                            status.area().minX(), status.area().minY(),
                            status.area().maxX(), status.area().maxY());
                    case FAILED -> book.text("chunk-status-failed",
                            status.id() == null ? "unknown" : status.id(), status.error());
                    default -> book.text("failed");
                };
            }
        } catch (RuntimeException ex) {
            LOGGER.error("Could not read the SurviveX chunk queue status", ex);
            return book.text("failed");
        }
    }

    /**
     * Cancels the staging or pending job.
     *
     * @param book command book used for translations
     * @return localized cancellation reply
     */
    private static String cancel(CommandBook book) {
        try {
            synchronized (ChunkCommands.class) {
                ChunkQueue.CancelResult result = queue().cancel();
                return switch (result.kind()) {
                    case IDLE -> book.text("chunk-cancel-idle");
                    case CANCELLING -> book.text("chunk-cancel-staging", result.id());
                    case CANCELLED -> book.text("chunk-cancel-done",
                            result.id() == null ? "unknown" : result.id());
                    default -> book.text("failed");
                };
            }
        } catch (IOException ex) {
            LOGGER.error("Could not cancel the SurviveX chunk job", ex);
            return book.text("failed");
        } catch (RuntimeException ex) {
            LOGGER.error("Could not cancel the SurviveX chunk job", ex);
            return book.text("failed");
        }
    }

    /**
     * Counts the chunks covered by a status snapshot.
     *
     * @param status status snapshot
     * @return number of chunks, or zero when the snapshot has no rectangle
     */
    private static long count(ChunkQueue.Status status) {
        return status.area() == null ? 0L : status.area().count();
    }

    /**
     * Lazily creates the queue for the current world.
     * <p>
     * Lazy creation keeps command registration free of game access; the first command execution,
     * boot hook or wipe coordination call creates the queue.
     *
     * @return queue for the current server world
     */
    private static ChunkQueue queue() {
        ChunkQueue current = queue;
        if (current == null) {
            synchronized (ChunkCommands.class) {
                current = queue;
                if (current == null) {
                    current = ChunkQueue.openCurrentWorld();
                    queue = current;
                }
            }
        }
        return current;
    }
}
