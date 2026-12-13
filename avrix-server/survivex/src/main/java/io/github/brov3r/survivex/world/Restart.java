package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.network.ServerMap;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.RejectedExecutionException;

/**
 * Provides the restart command with a single countdown, milestone warnings and a graceful server quit.
 * <p>
 * A restart only ends the server process. Starting the server again requires an external supervisor,
 * so scheduling is gated behind the {@code restart.supervisor-enabled} configuration flag.
 */
final class Restart {
    private static final Logger LOGGER = LoggerFactory.getLogger(Restart.class);
    private static final String COMMAND_PERMISSION = "survivex.restart";
    private static final String NODE_SUPERVISOR = "supervisor-enabled";
    private static final String NODE_DELAY = "delay-seconds";
    private static final String NODE_RESTART = "restart";
    private static final int[] WARNING_SECONDS = {60, 30, 10, 5, 4, 3, 2, 1};

    /**
     * Smallest accepted restart delay in seconds.
     */
    static final int MIN_DELAY_SECONDS = 1;

    /**
     * Largest accepted restart delay in seconds.
     */
    static final int MAX_DELAY_SECONDS = 86_400;

    /**
     * Fallback restart delay in seconds used when the configuration value is missing.
     */
    static final int DEFAULT_DELAY_SECONDS = 60;

    private final CommandBook book;

    private Countdown countdown;
    private ScheduledTask task;

    /**
     * Creates the restart command state for one command book.
     *
     * @param book command book that owns configuration and translations
     */
    private Restart(CommandBook book) {
        this.book = book;
    }

    /**
     * Registers the restart command and binds its countdown to this instance.
     *
     * @param book command book that owns registration, configuration and translations
     */
    static void register(CommandBook book) {
        Restart restart = new Restart(book);
        restart.ensureDefaults();
        book.add("restart", "reboot", "restart [status|cancel|<seconds>]", COMMAND_PERMISSION, 0,
                restart::execute);
    }

    /**
     * Materializes the restart settings so administrators can edit them in the generated configuration.
     */
    private void ensureDefaults() {
        supervisorEnabled();
        defaultDelaySeconds();
    }

    /**
     * Builds the message defaults used by the restart command.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("world-restart-idle", "No restart countdown is active.");
        defaults.put("world-restart-status", "Server restart in {0} second(s).");
        defaults.put("world-restart-start", "Server restart scheduled in {0} second(s).");
        defaults.put("world-restart-alert-start", "Server restart scheduled in {0} second(s).");
        defaults.put("world-restart-alert-warning", "Server restart in {0} second(s).");
        defaults.put("world-restart-cancel", "Server restart countdown cancelled.");
        defaults.put("world-restart-alert-cancel", "Server restart countdown cancelled by an administrator.");
        defaults.put("world-restart-invalid",
                "Pass a whole number of seconds between 1 and 86400, or status/cancel.");
        defaults.put("world-restart-disabled",
                "Server restart is disabled. Configure an external supervisor, then enable "
                        + "restart.supervisor-enabled.");
        defaults.put("world-restart-unavailable",
                "The server world is not available, so the restart cannot be queued.");
        defaults.put("world-restart-queued",
                "Server restart queued. The world is shutting down for a graceful save.");
        defaults.put("world-restart-usage", "Usage: /{0}");
        return defaults;
    }

    /**
     * Parses an optional countdown value in whole seconds.
     *
     * @param value raw command argument
     * @return parsed delay in the supported range, or empty when the value is not a whole number in range
     */
    static OptionalInt parseSeconds(String value) {
        if (value == null) {
            return OptionalInt.empty();
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty() || !trimmed.chars().allMatch(Character::isDigit)) {
            return OptionalInt.empty();
        }
        try {
            int seconds = Integer.parseInt(trimmed);
            return seconds >= MIN_DELAY_SECONDS && seconds <= MAX_DELAY_SECONDS
                    ? OptionalInt.of(seconds) : OptionalInt.empty();
        } catch (NumberFormatException overflow) {
            return OptionalInt.empty();
        }
    }

    /**
     * Clamps a configured delay to the supported restart range.
     *
     * @param seconds configured delay in seconds
     * @return delay between {@link #MIN_DELAY_SECONDS} and {@link #MAX_DELAY_SECONDS}
     */
    static int clampDelay(int seconds) {
        return Math.min(MAX_DELAY_SECONDS, Math.max(MIN_DELAY_SECONDS, seconds));
    }

    /**
     * Executes the restart command.
     *
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private String execute(CommandContext context) {
        if (context.length() > 1) {
            return book.text("world-restart-usage", book.syntax("restart"));
        }
        IsoPlayer player = context.player();
        if (player != null && !PermissionsManager.hasCapability(player, Capability.QuitWorld)) {
            return book.text("denied");
        }
        if (context.length() == 0) {
            return schedule(defaultDelaySeconds());
        }
        String argument = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if ("status".equals(argument)) {
            return status();
        }
        if ("cancel".equals(argument)) {
            return cancel();
        }
        OptionalInt seconds = parseSeconds(argument);
        if (seconds.isEmpty()) {
            return book.text("world-restart-invalid");
        }
        return schedule(seconds.getAsInt());
    }

    /**
     * Starts a new countdown, replacing any countdown that is already running.
     *
     * @param seconds validated countdown length in seconds
     * @return localized reply describing the started countdown or the reason it was refused
     */
    private String schedule(int seconds) {
        if (!supervisorEnabled()) {
            return book.text("world-restart-disabled");
        }
        cancelCountdown();
        Countdown active = new Countdown(seconds);
        countdown = active;
        try {
            task = Scheduler.get().runRepeatingOnTick(book.owner(), Duration.ofSeconds(1), Duration.ofSeconds(1),
                    () -> tick(active));
        } catch (RejectedExecutionException failure) {
            countdown = null;
            LOGGER.warn("Could not schedule the server restart countdown", failure);
            return book.text("failed");
        }
        ChatOutput.alert(book.text("world-restart-alert-start", seconds));
        return book.text("world-restart-start", seconds);
    }

    /**
     * Reports the remaining seconds of the running countdown.
     *
     * @return localized status reply
     */
    private String status() {
        Countdown active = countdown;
        return active == null
                ? book.text("world-restart-idle")
                : book.text("world-restart-status", active.remainingSeconds());
    }

    /**
     * Cancels the running countdown and announces the cancellation.
     *
     * @return localized cancellation or idle reply
     */
    private String cancel() {
        if (countdown == null) {
            return book.text("world-restart-idle");
        }
        cancelCountdown();
        ChatOutput.alert(book.text("world-restart-alert-cancel"));
        return book.text("world-restart-cancel");
    }

    /**
     * Advances the countdown by one second and emits warnings or the graceful quit.
     *
     * @param active countdown instance that owns this scheduled run
     */
    private void tick(Countdown active) {
        if (active != countdown) {
            return;
        }
        Step step = active.tick();
        if (step == Step.EXPIRED) {
            cancelTask();
            countdown = null;
            queueQuit();
        } else if (step == Step.WARNING) {
            ChatOutput.alert(book.text("world-restart-alert-warning", active.remainingSeconds()));
        }
    }

    /**
     * Queues the vanilla graceful server quit, which saves the world before stopping the process.
     */
    private void queueQuit() {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            LOGGER.error("Could not queue the server restart: the server map is not available");
            ChatOutput.alert(book.text("world-restart-unavailable"));
            return;
        }
        map.QueueQuit();
        ChatOutput.alert(book.text("world-restart-queued"));
    }

    /**
     * Stops the running countdown without announcing the cancellation.
     */
    private void cancelCountdown() {
        Countdown active = countdown;
        if (active != null) {
            active.cancel();
            countdown = null;
        }
        cancelTask();
    }

    /**
     * Cancels the scheduled repeating run, if any.
     */
    private void cancelTask() {
        ScheduledTask current = task;
        task = null;
        if (current != null) {
            current.cancel();
        }
    }

    /**
     * Reads whether an external supervisor is configured to start the server again.
     *
     * @return configured flag, defaulting to {@code false}
     */
    private boolean supervisorEnabled() {
        CommentedConfigurationNode node = book.root().node(NODE_RESTART, NODE_SUPERVISOR);
        if (node.virtual()) {
            node.raw(false);
        }
        return node.getBoolean(false);
    }

    /**
     * Reads the configured default countdown length for a restart without an explicit delay.
     *
     * @return configured delay clamped to the supported range
     */
    private int defaultDelaySeconds() {
        CommentedConfigurationNode node = book.root().node(NODE_RESTART, NODE_DELAY);
        if (node.virtual()) {
            node.raw(DEFAULT_DELAY_SECONDS);
        }
        return clampDelay(node.getInt(DEFAULT_DELAY_SECONDS));
    }

    /**
     * One-second countdown state that is independent from the game runtime.
     */
    static final class Countdown {
        private int remainingSeconds;
        private boolean cancelled;
        private boolean expired;

        /**
         * Creates a running countdown.
         *
         * @param seconds countdown length in seconds
         * @throws IllegalArgumentException if the length is outside the supported range
         */
        Countdown(int seconds) {
            if (seconds < MIN_DELAY_SECONDS || seconds > MAX_DELAY_SECONDS) {
                throw new IllegalArgumentException("A restart countdown must last between 1 and 86400 seconds");
            }
            this.remainingSeconds = seconds;
        }

        /**
         * Returns the seconds left until the restart.
         *
         * @return remaining whole seconds, or {@code 0} after expiry
         */
        int remainingSeconds() {
            return remainingSeconds;
        }

        /**
         * Reports whether the countdown was cancelled.
         *
         * @return {@code true} if cancellation stopped further ticks
         */
        boolean isCancelled() {
            return cancelled;
        }

        /**
         * Reports whether the countdown reached zero.
         *
         * @return {@code true} if the restart became due
         */
        boolean isExpired() {
            return expired;
        }

        /**
         * Cancels the countdown so that later ticks cannot expire it.
         *
         * @return {@code true} if this call stopped a running countdown
         */
        boolean cancel() {
            if (cancelled || expired) {
                return false;
            }
            cancelled = true;
            return true;
        }

        /**
         * Advances the countdown by one second.
         *
         * @return {@link Step#EXPIRED} when the countdown reached zero, {@link Step#WARNING} when the new
         *         remaining value is a warning milestone, or {@link Step#NONE} otherwise
         */
        Step tick() {
            if (cancelled || expired) {
                return Step.NONE;
            }
            remainingSeconds--;
            if (remainingSeconds <= 0) {
                remainingSeconds = 0;
                expired = true;
                return Step.EXPIRED;
            }
            return isWarningMilestone(remainingSeconds) ? Step.WARNING : Step.NONE;
        }

        /**
         * Checks whether a remaining value is a warning milestone.
         *
         * @param seconds remaining whole seconds
         * @return {@code true} if players should be warned at this value
         */
        private static boolean isWarningMilestone(int seconds) {
            for (int warning : WARNING_SECONDS) {
                if (warning == seconds) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Outcome of advancing a countdown by one second.
     */
    enum Step {
        /**
         * The tick produced no announcement.
         */
        NONE,

        /**
         * The remaining value matches a warning milestone.
         */
        WARNING,

        /**
         * The countdown reached zero and the restart is due.
         */
        EXPIRED
    }
}
