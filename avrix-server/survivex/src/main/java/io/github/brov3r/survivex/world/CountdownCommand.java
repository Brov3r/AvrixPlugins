package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.RejectedExecutionException;

/**
 * Provides the server countdown command with broadcast announcements and a single active timer.
 */
final class CountdownCommand {
    private static final Logger LOGGER = LoggerFactory.getLogger(CountdownCommand.class);
    private static final String COMMAND_PERMISSION = "survivex.countdown";
    private static final String COMMAND_USAGE = "countdown <seconds|cancel|status>";

    private final CommandBook book;

    private Restart.Countdown countdown;
    private ScheduledTask task;

    /**
     * Creates the countdown command state for one command book.
     *
     * @param book command book that owns configuration and translations
     */
    private CountdownCommand(CommandBook book) {
        this.book = book;
    }

    /**
     * Registers the countdown command and binds its timer to this instance.
     *
     * @param book command book that owns registration, configuration and translations
     */
    static void register(CommandBook book) {
        CountdownCommand command = new CountdownCommand(book);
        book.add("countdown", "timer", COMMAND_USAGE, COMMAND_PERMISSION, 0, command::execute);
    }

    /**
     * Builds the message defaults used by the countdown command.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> messages() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("world-countdown-idle", "No countdown is active.");
        defaults.put("world-countdown-status", "Countdown ends in {0} second(s).");
        defaults.put("world-countdown-start", "Countdown started for {0} second(s).");
        defaults.put("world-countdown-alert-start", "Countdown started: {0} second(s) remaining.");
        defaults.put("world-countdown-alert-warning", "{0} second(s) remaining.");
        defaults.put("world-countdown-alert-finished", "Countdown finished.");
        defaults.put("world-countdown-cancel", "Countdown cancelled.");
        defaults.put("world-countdown-alert-cancel", "Countdown cancelled by an administrator.");
        defaults.put("world-countdown-invalid",
                "Pass a whole number of seconds between 1 and 86400, or status/cancel.");
        defaults.put("world-countdown-usage", "Usage: /{0}");
        return defaults;
    }

    /**
     * Executes the countdown command.
     *
     * @param context execution context of the sender
     * @return localized reply for the sender
     */
    private String execute(CommandContext context) {
        if (context.length() != 1) {
            return book.text("world-countdown-usage", book.syntax("countdown"));
        }
        String argument = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if ("status".equals(argument)) {
            return status();
        }
        if ("cancel".equals(argument)) {
            return cancel();
        }
        OptionalInt seconds = Restart.parseSeconds(argument);
        if (seconds.isEmpty()) {
            return book.text("world-countdown-invalid");
        }
        return schedule(seconds.getAsInt());
    }

    /**
     * Starts a new countdown, replacing a countdown that is already running.
     *
     * @param seconds validated countdown length in seconds
     * @return localized reply describing the started countdown or the failure
     */
    private String schedule(int seconds) {
        cancelCountdown();
        Restart.Countdown active = new Restart.Countdown(seconds);
        countdown = active;
        try {
            task = Scheduler.get().runRepeatingOnTick(book.owner(), Duration.ofSeconds(1),
                    Duration.ofSeconds(1), () -> tick(active));
        } catch (RejectedExecutionException failure) {
            countdown = null;
            LOGGER.warn("Could not schedule the server countdown", failure);
            return book.text("failed");
        }
        ChatOutput.alert(book.text("world-countdown-alert-start", seconds));
        return book.text("world-countdown-start", seconds);
    }

    /**
     * Reports the remaining seconds of the running countdown.
     *
     * @return localized status or idle reply
     */
    private String status() {
        Restart.Countdown active = countdown;
        return active == null
                ? book.text("world-countdown-idle")
                : book.text("world-countdown-status", active.remainingSeconds());
    }

    /**
     * Cancels the running countdown and announces the cancellation.
     *
     * @return localized cancellation or idle reply
     */
    private String cancel() {
        if (countdown == null) {
            return book.text("world-countdown-idle");
        }
        cancelCountdown();
        ChatOutput.alert(book.text("world-countdown-alert-cancel"));
        return book.text("world-countdown-cancel");
    }

    /**
     * Advances the countdown by one second and broadcasts warnings or completion.
     *
     * @param active countdown instance that owns this scheduled run
     */
    private void tick(Restart.Countdown active) {
        if (active != countdown) {
            return;
        }
        Restart.Step step = active.tick();
        if (step == Restart.Step.EXPIRED) {
            cancelTask();
            countdown = null;
            ChatOutput.alert(book.text("world-countdown-alert-finished"));
        } else if (step == Restart.Step.WARNING) {
            ChatOutput.alert(book.text("world-countdown-alert-warning", active.remainingSeconds()));
        }
    }

    /**
     * Stops the running countdown without announcing the cancellation.
     */
    private void cancelCountdown() {
        Restart.Countdown active = countdown;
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
}
