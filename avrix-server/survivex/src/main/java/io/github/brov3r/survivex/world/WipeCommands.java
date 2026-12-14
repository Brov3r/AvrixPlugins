package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import io.github.brov3r.survivex.backup.ChunkCommands;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.ZomboidFileSystem;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.network.GameServer;
import zombie.network.ServerMap;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers the scheduled full wipe commands and restores the persisted schedule on server startup.
 * <p>
 * A scheduled wipe is persisted through the wipe archive with an identifier, so the shutdown can be
 * queued when it becomes due and the save archive can apply the wipe on the next startup. Remaining
 * time is announced through milestones without reading the archive on every tick. Scheduling is
 * refused while a chunk reset or chunk restore is queued or in progress, because both operations
 * rewrite the same world save.
 * <p>
 * The production entrypoint constructs one instance per command book, calls {@link #register()} during
 * command registration and calls {@link #resume()} once during server startup. The static overloads
 * share one instance per owner for callers that do not keep the instance.
 */
public final class WipeCommands {
    private static final Logger LOGGER = LoggerFactory.getLogger(WipeCommands.class);

    private static final String PERMISSION_WIPE = "survivex.wipe";
    private static final String PERMISSION_WIPE_INFO = "survivex.wipeinfo";
    private static final String NODE_WIPE = "wipe";
    private static final String NODE_MINIMUM_LEAD = "minimum-lead-seconds";
    private static final String WIPE_COMMENT =
            "Full wipe scheduling. The persisted schedule is restored on every server startup even when "
                    + "the wipe command is disabled; disable the command only to block new schedules.";
    private static final String LEAD_COMMENT =
            "Minimum number of seconds between the schedule command and the wipe. The wipe must be at least "
                    + "this far in the future.";
    private static final int[] WARNING_SECONDS = {
            86_400, 43_200, 21_600, 3_600, 1_800, 600, 300, 60, 30, 10, 5, 4, 3, 2, 1
    };
    private static final Map<Object, WipeCommands> INSTANCES = new IdentityHashMap<>();

    /**
     * Default minimum lead time between scheduling a wipe and the wipe itself, in seconds.
     */
    static final int DEFAULT_MINIMUM_LEAD_SECONDS = 60;

    /**
     * Archive opened once during server startup, used by the chunk conflict check without reopening it.
     */
    private static volatile WipeArchive activeArchive;

    /**
     * Server name that owns the opened archive.
     */
    private static volatile String activeServer;

    private final CommandBook book;
    private final Object lock = new Object();
    private final List<ScheduledTask> milestoneTasks = new ArrayList<>();

    private WipeArchive archive;
    private UUID scheduledId;
    private Instant scheduledDue;
    private ScheduledTask dueTask;
    private boolean triggered;
    private boolean registered;
    private boolean resumed;

    /**
     * Creates the wipe state for one command book.
     *
     * @param book command book that owns registration, configuration and translations
     * @throws NullPointerException if {@code book} is null
     */
    public WipeCommands(CommandBook book) {
        this.book = Objects.requireNonNull(book, "Command book cannot be null");
    }

    /**
     * Registers the wipe commands through the shared instance of the command book owner.
     *
     * @param book command book that owns registration, configuration and translations
     * @throws NullPointerException if {@code book} is null
     */
    public static void register(CommandBook book) {
        shared(book).register();
    }

    /**
     * Restores the persisted wipe schedule through the shared instance of the command book owner.
     * <p>
     * This must run once at server startup, after the world save is available and before players can
     * execute commands. It is safe to call more than once for the same instance.
     *
     * @param book command book that owns registration, configuration and translations
     * @throws NullPointerException if {@code book} is null
     */
    public static void resume(CommandBook book) {
        shared(book).resume();
    }

    /**
     * Reports whether a persisted full wipe is pending for the current server.
     * <p>
     * Chunk reset and restore commands use this check to avoid rewriting the world save while a wipe is
     * already scheduled. The archive is opened during server startup, so this method never opens it and
     * never triggers the startup archive move.
     *
     * @return {@code true} when a wipe marker exists for the current server
     * @throws IOException if the archive was not opened at startup, belongs to another server, or cannot
     *                     be read
     */
    public static boolean pendingWipe() throws IOException {
        WipeArchive store = activeArchive;
        if (store == null) {
            throw new IOException("The wipe archive is not open for the current server");
        }
        String server = GameServer.serverName;
        String openedFor = activeServer;
        if (server != null && openedFor != null && !server.equals(openedFor)) {
            throw new IOException("The wipe archive was opened for server '" + openedFor + "'");
        }
        return store.pending().isPresent();
    }

    /**
     * Registers the wipe and wipeinfo commands with their message defaults.
     * <p>
     * Registration does not access the game world. Missing configuration values are written into the
     * command book and persisted by the plugin entrypoint after all command groups are registered.
     */
    public void register() {
        synchronized (lock) {
            if (registered) {
                return;
            }
            ensureDefaults();
            book.messages(messages());
            book.add("wipe", "worldwipe", "wipe schedule <ISO-8601-instant>|cancel|status",
                    PERMISSION_WIPE, 0, this::executeWipe);
            book.add("wipeinfo", "nextwipe", "wipeinfo", PERMISSION_WIPE_INFO, 0, this::executeInfo);
            registered = true;
        }
    }

    /**
     * Restores the persisted wipe schedule once at server startup.
     * <p>
     * A pending schedule in the future starts the countdown and milestone broadcasts. A wipe that became
     * due while the server was offline is normally applied by the archive before the world is loaded, so
     * it is no longer pending here. A plan that is still overdue at this point queues a shutdown so the
     * next boot applies it. The restore runs even when the wipe command is disabled in the configuration.
     */
    public void resume() {
        ensureDefaults();
        synchronized (lock) {
            if (resumed) {
                return;
            }
            resumed = true;
        }

        WipeArchive store;
        try {
            store = archive();
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not open the wipe archive while restoring the full wipe schedule", failure);
            return;
        }

        Optional<WipeArchive.Plan> pending;
        try {
            pending = store.pending();
        } catch (IOException failure) {
            LOGGER.warn("Could not read the persisted full wipe schedule", failure);
            return;
        }
        if (pending.isEmpty()) {
            return;
        }

        WipeArchive.Plan plan = pending.get();
        if (!plan.due().isAfter(Instant.now())) {
            LOGGER.warn("The persisted full wipe {} is overdue at {}; queueing a shutdown so the next boot "
                    + "applies it", plan.id(), plan.due());
            synchronized (lock) {
                scheduledId = plan.id();
                scheduledDue = plan.due();
                triggered = true;
            }
            queueQuit();
            return;
        }

        synchronized (lock) {
            if (triggered) {
                return;
            }
            scheduledId = plan.id();
            scheduledDue = plan.due();
            triggered = false;
            try {
                startTimersLocked(plan.id(), plan.due());
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not restore the full wipe timers", failure);
                clearScheduleLocked();
            }
        }
    }

    /**
     * Builds the message defaults used by the wipe commands.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("world-wipe-usage", "Usage: /{0}");
        defaults.put("world-wipe-idle", "No full wipe is scheduled.");
        defaults.put("world-wipe-status",
                "Full wipe at next boot is scheduled for {0} ({1} second(s) remaining).");
        defaults.put("world-wipe-scheduled",
                "Full wipe at next boot scheduled for {0} ({1} second(s) from now).");
        defaults.put("world-wipe-alert-start",
                "Full wipe at next boot scheduled for {0} ({1} second(s) from now).");
        defaults.put("world-wipe-alert-warning", "Full wipe at next boot in {0} second(s).");
        defaults.put("world-wipe-queued",
                "Full wipe is due now. The server is saving and stopping; the full wipe is applied at the "
                        + "next boot.");
        defaults.put("world-wipe-alert-queued",
                "Full wipe is due now. The server is saving and stopping; the full wipe is applied at the "
                        + "next boot.");
        defaults.put("world-wipe-overdue",
                "The full wipe at next boot was due at {0}. It is applied on the next startup.");
        defaults.put("world-wipe-cancelled", "The scheduled full wipe was cancelled.");
        defaults.put("world-wipe-alert-cancelled",
                "The scheduled full wipe was cancelled by an administrator.");
        defaults.put("world-wipe-triggered",
                "The full wipe is already due, so it can no longer be cancelled.");
        defaults.put("world-wipe-exists",
                "A full wipe handoff already exists for this server. Cancel the scheduled wipe or wait for the "
                        + "previous wipe to finish before scheduling a new one.");
        defaults.put("world-wipe-invalid",
                "Invalid wipe time \"{0}\". Use an ISO-8601 instant such as 2026-12-13T18:00:00Z.");
        defaults.put("world-wipe-too-soon",
                "The full wipe must be scheduled at least {0} second(s) from now.");
        defaults.put("world-wipe-too-far",
                "The wipe time is too far in the future for the server scheduler.");
        defaults.put("world-wipe-failed",
                "Could not update the persisted full wipe schedule. Check the server log for details.");
        defaults.put("world-wipe-unavailable",
                "The server world or wipe archive is not available, so the full wipe cannot be scheduled.");
        defaults.put("world-wipe-chunk-conflict",
                "A chunk reset or restore is queued or in progress for this world, so the wipe schedule "
                        + "was not changed.");
        return defaults;
    }

    /**
     * Parses an ISO-8601 instant with an explicit offset.
     *
     * @param value raw command argument
     * @return parsed instant, or empty when the value is not a valid ISO-8601 instant
     */
    static Optional<Instant> parseInstant(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(trimmed));
        } catch (DateTimeParseException instantFailure) {
            try {
                return Optional.of(OffsetDateTime.parse(trimmed).toInstant());
            } catch (DateTimeParseException offsetFailure) {
                return Optional.empty();
            }
        }
    }

    /**
     * Checks whether a wipe time respects the configured minimum lead and lies in the future.
     *
     * @param due                  requested wipe time
     * @param now                  current time
     * @param minimumLeadSeconds   configured minimum lead in seconds
     * @return {@code true} if the wipe is strictly in the future and at least the minimum lead away
     */
    static boolean hasEnoughLead(Instant due, Instant now, int minimumLeadSeconds) {
        Objects.requireNonNull(due, "Wipe time cannot be null");
        Objects.requireNonNull(now, "Current time cannot be null");
        int lead = clampMinimumLead(minimumLeadSeconds);
        return due.isAfter(now) && !due.isBefore(now.plusSeconds(lead));
    }

    /**
     * Clamps a configured minimum lead to a non-negative value.
     *
     * @param seconds configured lead in seconds
     * @return non-negative lead in seconds
     */
    static int clampMinimumLead(int seconds) {
        return Math.max(0, seconds);
    }

    /**
     * Returns the whole seconds left until a wipe.
     *
     * @param due wipe time
     * @param now current time
     * @return remaining whole seconds, or {@code 0} when the wipe is due or overdue
     */
    static long remainingSeconds(Instant due, Instant now) {
        Duration remaining = Duration.between(now, due);
        return remaining.isNegative() ? 0 : remaining.toSeconds();
    }

    /**
     * Selects the warning milestones that still lie in the future.
     *
     * @param due wipe time
     * @param now current time
     * @return warning offsets in descending order, excluding milestones that already passed
     */
    static List<Integer> dueMilestones(Instant due, Instant now) {
        List<Integer> milestones = new ArrayList<>();
        for (int seconds : WARNING_SECONDS) {
            if (due.minusSeconds(seconds).isAfter(now)) {
                milestones.add(seconds);
            }
        }
        return milestones;
    }

    /**
     * Formats an instant as an ISO-8601 UTC value.
     *
     * @param instant instant to format
     * @return ISO-8601 instant text
     */
    static String formatInstant(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }

    /**
     * Executes the wipe command.
     *
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private String executeWipe(CommandContext context) {
        IsoPlayer player = context.player();
        if (player != null && !PermissionsManager.hasCapability(player, Capability.QuitWorld)) {
            return book.text("denied");
        }
        if (context.length() == 0) {
            return wipeUsage();
        }
        String action = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        return switch (action) {
            case "status" -> context.length() == 1 ? status() : wipeUsage();
            case "cancel" -> context.length() == 1 ? cancel() : wipeUsage();
            case "schedule" -> context.length() == 2 ? schedule(context.getString(1, "")) : wipeUsage();
            default -> wipeUsage();
        };
    }

    /**
     * Executes the wipeinfo command.
     *
     * @param context execution context of the sender
     * @return localized status reply for the sender
     */
    private String executeInfo(CommandContext context) {
        return context.length() == 0 ? status() : book.text("world-wipe-usage", book.syntax("wipeinfo"));
    }

    /**
     * Schedules a full wipe and starts its timer.
     *
     * @param rawValue raw ISO-8601 instant argument
     * @return localized reply describing the schedule or the reason it was refused
     */
    private String schedule(String rawValue) {
        Optional<Instant> parsed = parseInstant(rawValue);
        if (parsed.isEmpty()) {
            return book.text("world-wipe-invalid", rawValue == null ? "" : rawValue.strip());
        }
        Instant due = parsed.get();
        Instant now = Instant.now();
        int minimumLead = minimumLeadSeconds();
        if (!hasEnoughLead(due, now, minimumLead)) {
            return book.text("world-wipe-too-soon", minimumLead);
        }
        if (!fitsScheduler(Duration.between(now, due))) {
            return book.text("world-wipe-too-far");
        }

        WipeArchive store = readyArchive();
        if (store == null) {
            return book.text("world-wipe-unavailable");
        }
        synchronized (lock) {
            if (triggered) {
                return book.text("world-wipe-triggered");
            }
        }

        UUID id = UUID.randomUUID();
        synchronized (ChunkCommands.class) {
            try {
                if (ChunkCommands.pendingChunks()) {
                    return book.text("world-wipe-chunk-conflict");
                }
            } catch (IOException failure) {
                LOGGER.warn("Could not check pending chunk operations before scheduling a full wipe", failure);
                return book.text("world-wipe-chunk-conflict");
            }
            try {
                if (hasWipeHandoff(store)) {
                    return book.text("world-wipe-exists");
                }
                store.schedule(id, due);
            } catch (IOException failure) {
                try {
                    if (hasWipeHandoff(store)) {
                        return book.text("world-wipe-exists");
                    }
                } catch (IOException checkFailure) {
                    failure.addSuppressed(checkFailure);
                }
                LOGGER.warn("Could not persist the full wipe schedule for {}", due, failure);
                return book.text("world-wipe-failed");
            }
        }

        synchronized (lock) {
            scheduledId = id;
            scheduledDue = due;
            triggered = false;
            try {
                startTimersLocked(id, due);
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not start the full wipe timers", failure);
                clearScheduleLocked();
                try {
                    store.cancel();
                } catch (IOException cancelFailure) {
                    LOGGER.warn("Could not cancel the unstarted full wipe schedule", cancelFailure);
                }
                return book.text("world-wipe-failed");
            }
        }

        long remaining = remainingSeconds(due, Instant.now());
        ChatOutput.alert(book.text("world-wipe-alert-start", formatInstant(due), remaining));
        return book.text("world-wipe-scheduled", formatInstant(due), remaining);
    }

    /**
     * Reports the next wipe or the idle state.
     *
     * @return localized status reply
     */
    private String status() {
        Instant due;
        boolean queued;
        synchronized (lock) {
            due = scheduledDue;
            queued = triggered;
        }
        if (due == null) {
            WipeArchive store = readyArchive();
            if (store == null) {
                return book.text("world-wipe-unavailable");
            }
            try {
                Optional<WipeArchive.Plan> pending = store.pending();
                if (pending.isPresent()) {
                    due = pending.get().due();
                    queued = false;
                }
            } catch (IOException failure) {
                LOGGER.warn("Could not read the persisted full wipe schedule", failure);
                return book.text("world-wipe-failed");
            }
        }
        if (due == null) {
            return book.text("world-wipe-idle");
        }
        if (queued) {
            return book.text("world-wipe-queued");
        }
        Instant now = Instant.now();
        if (!due.isAfter(now)) {
            return book.text("world-wipe-overdue", formatInstant(due));
        }
        return book.text("world-wipe-status", formatInstant(due), remainingSeconds(due, now));
    }

    /**
     * Cancels the persisted wipe and its timer.
     *
     * @return localized cancellation, idle or refusal reply
     */
    private String cancel() {
        WipeArchive store = readyArchive();
        if (store == null) {
            return book.text("world-wipe-unavailable");
        }
        synchronized (lock) {
            if (triggered) {
                return book.text("world-wipe-triggered");
            }
        }

        boolean cancelled;
        try {
            cancelled = store.cancel();
        } catch (IOException failure) {
            LOGGER.warn("Could not cancel the persisted full wipe schedule", failure);
            return book.text("world-wipe-failed");
        }
        boolean hadLocal;
        synchronized (lock) {
            hadLocal = clearScheduleLocked();
        }
        if (cancelled || hadLocal) {
            ChatOutput.alert(book.text("world-wipe-alert-cancelled"));
            return book.text("world-wipe-cancelled");
        }
        return book.text("world-wipe-idle");
    }

    /**
     * Starts the due timer and all future milestone broadcasts.
     *
     * @param id  identifier of the scheduled wipe
     * @param due wipe time
     */
    private void startTimersLocked(UUID id, Instant due) {
        cancelTimerHandlesLocked();
        Instant now = Instant.now();
        Duration delay = Duration.between(now, due);
        if (delay.isNegative() || delay.isZero()) {
            onDue(id);
            return;
        }

        dueTask = Scheduler.get().runLaterOnTick(schedulerOwner(), delay, () -> onDue(id));
        try {
            for (int seconds : dueMilestones(due, now)) {
                Duration warningDelay = Duration.between(now, due.minusSeconds(seconds));
                milestoneTasks.add(Scheduler.get().runLaterOnTick(schedulerOwner(), warningDelay,
                        () -> onMilestone(id, seconds)));
            }
        } catch (RuntimeException failure) {
            cancelTimerHandlesLocked();
            throw failure;
        }
    }

    /**
     * Handles the wipe becoming due.
     * <p>
     * The scheduler may fire a tick early, so the handler rechecks the UTC instant and reschedules the
     * remaining time instead of shutting the server down before the scheduled moment.
     *
     * @param id identifier of the scheduled wipe
     */
    private void onDue(UUID id) {
        synchronized (lock) {
            if (!id.equals(scheduledId) || triggered) {
                return;
            }
            Instant due = scheduledDue;
            Instant now = Instant.now();
            if (due != null && now.isBefore(due)) {
                dueTask = Scheduler.get().runLaterOnTick(schedulerOwner(), Duration.between(now, due),
                        () -> onDue(id));
                return;
            }
            triggered = true;
            cancelMilestonesLocked();
            dueTask = null;
        }
        queueQuit();
    }

    /**
     * Broadcasts one warning milestone.
     *
     * @param id      identifier of the scheduled wipe
     * @param seconds seconds left until the wipe
     */
    private void onMilestone(UUID id, int seconds) {
        synchronized (lock) {
            if (!id.equals(scheduledId) || triggered) {
                return;
            }
        }
        ChatOutput.alert(book.text("world-wipe-alert-warning", seconds));
    }

    /**
     * Queues the vanilla graceful quit that saves the world before stopping the process.
     */
    private void queueQuit() {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            LOGGER.error("Could not queue the full wipe shutdown: the server map is not available");
            ChatOutput.alert(book.text("world-wipe-unavailable"));
            return;
        }
        map.QueueQuit();
        ChatOutput.alert(book.text("world-wipe-alert-queued"));
    }

    /**
     * Stops and clears the local schedule without touching the persisted marker.
     *
     * @return {@code true} if a local schedule was present
     */
    private boolean clearScheduleLocked() {
        boolean hadSchedule = scheduledId != null;
        cancelTimerHandlesLocked();
        scheduledId = null;
        scheduledDue = null;
        triggered = false;
        return hadSchedule;
    }

    /**
     * Cancels the due timer and every milestone timer.
     */
    private void cancelTimerHandlesLocked() {
        cancelMilestonesLocked();
        ScheduledTask current = dueTask;
        dueTask = null;
        if (current != null) {
            current.cancel();
        }
    }

    /**
     * Cancels every milestone timer.
     */
    private void cancelMilestonesLocked() {
        for (ScheduledTask task : milestoneTasks) {
            task.cancel();
        }
        milestoneTasks.clear();
    }

    /**
     * Returns the archive opened during startup or the archive shared by another instance for the same server.
     *
     * @return open archive, or {@code null} before startup or for another server
     */
    private WipeArchive readyArchive() {
        synchronized (lock) {
            if (archive != null) {
                return archive;
            }
        }
        WipeArchive shared = activeArchive;
        if (shared == null) {
            return null;
        }
        String server = GameServer.serverName;
        String openedFor = activeServer;
        if (server == null || openedFor == null || !server.equals(openedFor)) {
            return null;
        }
        return shared;
    }

    /**
     * Opens the wipe archive for the current save and server.
     * <p>
     * The archive is opened during startup so command handlers and the chunk conflict check reuse one
     * instance. The archive move itself is handled before the world load and is not triggered here.
     *
     * @return opened archive
     * @throws IOException if the server name or save directory is unavailable, the running world does not
     *                     match the server, or the archive cannot be opened
     */
    private WipeArchive archive() throws IOException {
        synchronized (lock) {
            if (archive == null) {
                String server = GameServer.serverName;
                if (server == null || server.isBlank()) {
                    throw new IOException("The server name is not available");
                }
                String world = Core.gameSaveWorld();
                if (world == null || !world.equals(server)) {
                    throw new IOException(
                            "The running world '" + world + "' does not match server '" + server + "'");
                }
                String saveDirectory = ZomboidFileSystem.instance.getSaveDir();
                if (saveDirectory == null || saveDirectory.isBlank()) {
                    throw new IOException("The save directory is not available");
                }
                WipeArchive opened = new WipeArchive(Path.of(saveDirectory), server);
                archive = opened;
                activeServer = server;
                activeArchive = opened;
            }
            return archive;
        }
    }

    /**
     * Reads the configured minimum lead in seconds.
     *
     * @return configured non-negative lead in seconds
     */
    private int minimumLeadSeconds() {
        CommentedConfigurationNode node = book.root().node(NODE_WIPE, NODE_MINIMUM_LEAD);
        if (node.virtual()) {
            node.raw(DEFAULT_MINIMUM_LEAD_SECONDS);
        }
        return clampMinimumLead(node.getInt(DEFAULT_MINIMUM_LEAD_SECONDS));
    }

    /**
     * Materializes the wipe settings and their explanatory comments in the configuration.
     */
    private void ensureDefaults() {
        CommentedConfigurationNode wipe = book.root().node(NODE_WIPE);
        CommentedConfigurationNode lead = wipe.node(NODE_MINIMUM_LEAD);
        if (lead.virtual()) {
            lead.raw(DEFAULT_MINIMUM_LEAD_SECONDS);
        }
        wipe.comment(WIPE_COMMENT);
        lead.comment(LEAD_COMMENT);
    }

    /**
     * Returns the owner token used by the scheduler for this command book.
     *
     * @return command book owner, or this instance when the book has no owner
     */
    private Object schedulerOwner() {
        Object owner = book.owner();
        return owner != null ? owner : this;
    }

    /**
     * Returns the usage text of the wipe command.
     *
     * @return localized usage text
     */
    private String wipeUsage() {
        return book.text("world-wipe-usage", book.syntax("wipe"));
    }

    /**
     * Reports whether the archive already holds a scheduled or completed wipe handoff.
     *
     * @param store open wipe archive
     * @return {@code true} when a handoff exists
     * @throws IOException if the handoff cannot be read
     */
    private static boolean hasWipeHandoff(WipeArchive store) throws IOException {
        return store.pending().isPresent() || store.completed().isPresent();
    }

    /**
     * Checks that a delay fits into the scheduler nanosecond range.
     *
     * @param delay delay to validate
     * @return {@code true} if the scheduler accepts the delay
     */
    private static boolean fitsScheduler(Duration delay) {
        try {
            delay.toNanos();
            return true;
        } catch (ArithmeticException failure) {
            return false;
        }
    }

    /**
     * Returns the shared instance for one command book owner.
     *
     * @param book command book that owns the instance
     * @return shared instance for the book owner
     * @throws NullPointerException if {@code book} is null
     */
    private static synchronized WipeCommands shared(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Object key = book.owner() != null ? book.owner() : book;
        return INSTANCES.computeIfAbsent(key, ignored -> new WipeCommands(book));
    }
}
