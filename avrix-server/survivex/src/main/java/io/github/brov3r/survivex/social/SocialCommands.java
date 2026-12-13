package io.github.brov3r.survivex.social;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.survivex.command.ChatOutput;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.RejectedExecutionException;

/**
 * Registers the social commands for one command book and keeps their runtime state.
 * <p>
 * The staff listing and help requests use the dedicated {@code survivex.staff.receive} permission
 * to find recipients, while the commands themselves are guarded by their generated
 * {@code survivex.<name>} permissions. Poll creation and cancellation require the separate
 * {@code survivex.poll.manage} permission. A book owns at most one active poll at a time, so
 * registering another book never shares votes or deadlines with the first one.
 */
public final class SocialCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(SocialCommands.class);

    static final String STAFF_PERMISSION = "survivex.staff";
    static final String HELPOP_PERMISSION = "survivex.helpop";
    static final String VOTE_PERMISSION = "survivex.vote";
    static final String POLL_PERMISSION = "survivex.poll";
    static final String POLL_MANAGE_PERMISSION = "survivex.poll.manage";
    static final String STAFF_RECEIVE_PERMISSION = "survivex.staff.receive";

    static final int MIN_HELP_LENGTH = 1;
    static final int MAX_HELP_LENGTH = 500;

    private static final int STAFF_COOLDOWN_SECONDS = 5;
    private static final int HELPOP_COOLDOWN_SECONDS = 60;
    private static final int VOTE_COOLDOWN_SECONDS = 5;

    private final CommandBook book;

    private Poll activePoll;
    private ScheduledTask closeTask;

    /**
     * Creates the social command state for one command book.
     *
     * @param book command book that owns configuration, messages and permissions
     */
    private SocialCommands(CommandBook book) {
        this.book = book;
    }

    /**
     * Adds the staff, help request and voting commands to the command book.
     * <p>
     * Registration only writes configuration defaults and command metadata; it does not touch
     * online players, the scheduler or the game world.
     *
     * @param book command book that owns registration, messages and permissions
     * @throws NullPointerException if {@code book} is {@code null}
     */
    public static void register(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        SocialCommands commands = new SocialCommands(book);
        book.messages(defaultMessages());

        book.add("staff", "staffonline", "staff", STAFF_PERMISSION, STAFF_COOLDOWN_SECONDS,
                commands::staff);
        book.add("helpop", "staffhelp", "helpop <text>", HELPOP_PERMISSION, HELPOP_COOLDOWN_SECONDS,
                commands::helpOp);
        book.add("vote", "castvote", "vote <yes|no>", VOTE_PERMISSION, VOTE_COOLDOWN_SECONDS,
                commands::vote);
        book.add("poll", "voting", "poll [start <seconds> <question>|cancel]", POLL_PERMISSION, 0,
                commands::poll);
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("social-staff-usage", "Usage: /{0}");
        messages.put("social-staff-empty", "No staff members are currently visible online.");
        messages.put("social-staff-header", "Visible staff online ({0}):");
        messages.put("social-staff-entry", "- {0}");
        messages.put("social-helpop-usage", "Usage: /{0}");
        messages.put("social-helpop-invalid", "Your help request must be between {0} and {1} characters.");
        messages.put("social-helpop-sent", "Your help request was sent to {0} staff member(s).");
        messages.put("social-helpop-empty", "No staff members are online right now. Please try again later.");
        messages.put("social-helpop-notify", "[HelpOp] {0}: {1}");
        messages.put("social-vote-usage", "Usage: /{0}");
        messages.put("social-vote-accepted", "Your vote '{0}' has been recorded.");
        messages.put("social-vote-already", "You have already voted in this poll.");
        messages.put("social-vote-none", "There is no active poll to vote on.");
        messages.put("social-poll-usage", "Usage: /{0}");
        messages.put("social-poll-idle", "No poll is active.");
        messages.put("social-poll-status", "Poll: {0} | yes: {1} | no: {2} | closes in {3} second(s).");
        messages.put("social-poll-started", "Poll started for {0} second(s): {1}");
        messages.put("social-poll-alert-start", "Poll started for {0} second(s): {1}");
        messages.put("social-poll-vote-hint", "Vote with /vote yes or /vote no.");
        messages.put("social-poll-vote-disabled",
                "The /vote command is disabled, so a poll cannot be started.");
        messages.put("social-poll-already", "A poll is already active. Cancel it before starting another one.");
        messages.put("social-poll-invalid-seconds",
                "Poll duration must be a whole number of seconds between {0} and {1}.");
        messages.put("social-poll-invalid-question",
                "The poll question must be between {0} and {1} characters after trimming.");
        messages.put("social-poll-cancelled", "Poll cancelled.");
        messages.put("social-poll-cancel-idle", "No poll is active.");
        messages.put("social-poll-alert-cancel", "The active poll was cancelled.");
        messages.put("social-poll-alert-closed",
                "Poll closed: {0} | yes: {1} | no: {2} | total: {3}");
        return messages;
    }

    private String staff(CommandContext context) {
        if (context.length() > 0) {
            return book.text("social-staff-usage", book.syntax("staff"));
        }
        List<String> names = new ArrayList<>();
        for (IsoPlayer player : PlayerLookupUtils.getPlayersWithPermission(STAFF_RECEIVE_PERMISSION)) {
            if (player == null || player.isInvisible() || player.getUsername() == null) {
                continue;
            }
            names.add(player.getUsername());
        }
        names = names.stream()
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
        return staffList(book, names);
    }

    /**
     * Formats the visible staff list for chat delivery.
     *
     * @param book  command book that supplies the configured messages
     * @param names visible staff account names in display order
     * @return single-line empty message or a multi-line listing
     */
    static String staffList(CommandBook book, List<String> names) {
        if (names.isEmpty()) {
            return book.text("social-staff-empty");
        }
        StringBuilder message = new StringBuilder(book.text("social-staff-header", names.size()));
        for (String name : names) {
            message.append('\n').append(book.text("social-staff-entry", name));
        }
        return message.toString();
    }

    private String helpOp(CommandContext context) {
        if (context.length() < 1) {
            return book.text("social-helpop-usage", book.syntax("helpop"));
        }
        IsoPlayer sender = context.player();
        if (sender == null) {
            return book.text("player-only");
        }
        Optional<String> request = normalizeHelpRequest(context.joinArgs(0));
        if (request.isEmpty()) {
            return book.text("social-helpop-invalid", MIN_HELP_LENGTH, MAX_HELP_LENGTH);
        }

        List<IsoPlayer> recipients = staffRecipients(sender);
        if (recipients.isEmpty()) {
            return book.text("social-helpop-empty");
        }
        String notification = book.text("social-helpop-notify", sender.getUsername(), request.get());
        for (IsoPlayer member : recipients) {
            ChatOutput.send(member, notification);
        }
        return book.text("social-helpop-sent", recipients.size());
    }

    private static List<IsoPlayer> staffRecipients(IsoPlayer sender) {
        List<IsoPlayer> recipients = new ArrayList<>();
        for (IsoPlayer player : PlayerLookupUtils.getPlayersWithPermission(STAFF_RECEIVE_PERMISSION)) {
            if (player != null && player != sender) {
                recipients.add(player);
            }
        }
        return recipients;
    }

    /**
     * Trims a help request and checks its length.
     *
     * @param raw raw request text, may be {@code null}
     * @return trimmed request, or empty when it is outside the accepted range
     */
    static Optional<String> normalizeHelpRequest(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String request = raw.strip();
        if (request.length() < MIN_HELP_LENGTH || request.length() > MAX_HELP_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(request);
    }

    private String vote(CommandContext context) {
        if (context.length() != 1) {
            return book.text("social-vote-usage", book.syntax("vote"));
        }
        Optional<Poll.Choice> choice = Poll.parseChoice(context.getString(0, ""));
        if (choice.isEmpty()) {
            return book.text("social-vote-usage", book.syntax("vote"));
        }
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }

        Poll current = currentPoll();
        if (current == null) {
            return book.text("social-vote-none");
        }
        String account = Accounts.key(player.getUsername());
        if (account == null) {
            return book.text("failed");
        }

        Poll.VoteResult result = current.vote(account, choice.get());
        return switch (result) {
            case ACCEPTED -> book.text("social-vote-accepted",
                    choice.get().name().toLowerCase(Locale.ROOT));
            case ALREADY_VOTED -> book.text("social-vote-already");
            case CLOSED -> book.text("social-vote-none");
        };
    }

    private String poll(CommandContext context) {
        if (context.length() == 0) {
            return pollStatus();
        }
        String action = context.getString(0, "").strip().toLowerCase(Locale.ROOT);
        if (context.length() == 1 && "status".equals(action)) {
            return pollStatus();
        }
        if (context.length() == 1 && "cancel".equals(action)) {
            return cancelPoll(context);
        }
        if (context.length() >= 3 && "start".equals(action)) {
            return startPoll(context);
        }
        return book.text("social-poll-usage", book.syntax("poll"));
    }

    private String pollStatus() {
        Poll current = currentPoll();
        if (current == null) {
            return book.text("social-poll-idle");
        }
        return book.text("social-poll-status", current.question(), current.yesCount(), current.noCount(),
                current.remainingSeconds(System.currentTimeMillis()));
    }

    private String startPoll(CommandContext context) {
        if (!book.allowed(context, POLL_MANAGE_PERMISSION)) {
            return book.text("denied");
        }
        OptionalInt seconds = Poll.parseSeconds(context.getString(1, ""));
        if (seconds.isEmpty()) {
            return book.text("social-poll-invalid-seconds", Poll.MIN_SECONDS, Poll.MAX_SECONDS);
        }
        Optional<String> question = Poll.normalizeQuestion(context.joinArgs(2));
        if (question.isEmpty()) {
            return book.text("social-poll-invalid-question", Poll.MIN_QUESTION_LENGTH,
                    Poll.MAX_QUESTION_LENGTH);
        }
        if (!voteAvailable()) {
            return book.text("social-poll-vote-disabled");
        }

        if (currentPoll() != null) {
            return book.text("social-poll-already");
        }
        int duration = seconds.getAsInt();
        Poll started = new Poll(question.get(), duration, System.currentTimeMillis());
        synchronized (this) {
            if (activePoll != null) {
                return book.text("social-poll-already");
            }
            activePoll = started;
        }
        scheduleClose(started, duration);
        ChatOutput.alert(pollStartMessage(book, "social-poll-alert-start", duration, started.question()));
        return pollStartMessage(book, "social-poll-started", duration, started.question());
    }

    /**
     * Formats a poll start line and appends the localized voting hint.
     * <p>
     * The hint is concatenated at runtime instead of being a placeholder, so configurations that only
     * define an older start template still show the vote syntax. The question stays an untrusted
     * placeholder value and keeps its escaping.
     *
     * @param book     command book that supplies the configured messages
     * @param key      message key of the start template, either the alert or the reply variant
     * @param duration configured poll duration in seconds
     * @param question normalized poll question
     * @return rendered start message followed by the vote hint on a new line
     */
    static String pollStartMessage(CommandBook book, String key, int duration, String question) {
        String message = book.text(key, duration, question);
        String hint = book.text("social-poll-vote-hint");
        return hint.isBlank() ? message : message + '\n' + hint;
    }

    /**
     * Checks whether the voting command is currently registered.
     * <p>
     * A disabled {@code /vote}, including one disabled by a configuration reload, is absent from the
     * command manager, so a poll must not advertise or depend on it.
     *
     * @return {@code true} when {@code /vote} is registered
     */
    private static boolean voteAvailable() {
        return CommandManager.getCommands().containsKey("vote");
    }

    private String cancelPoll(CommandContext context) {
        if (!book.allowed(context, POLL_MANAGE_PERMISSION)) {
            return book.text("denied");
        }
        if (!cancelActivePoll()) {
            return book.text("social-poll-cancel-idle");
        }
        ChatOutput.alert(book.text("social-poll-alert-cancel"));
        return book.text("social-poll-cancelled");
    }

    /**
     * Returns the active poll and closes it first when its deadline has passed.
     *
     * @return open poll, or {@code null} when no poll is active
     */
    private Poll currentPoll() {
        Poll.Result closed = expireIfDue();
        if (closed != null) {
            announceClosed(closed);
        }
        synchronized (this) {
            return activePoll;
        }
    }

    private void scheduleClose(Poll started, int seconds) {
        try {
            ScheduledTask task = Scheduler.get().runRepeatingOnTick(book.owner(),
                    Duration.ofSeconds(seconds), Duration.ofSeconds(1), this::autoCloseTick);
            synchronized (this) {
                if (activePoll == started) {
                    closeTask = task;
                } else {
                    task.cancel();
                }
            }
        } catch (RejectedExecutionException ex) {
            LOGGER.warn("Could not schedule automatic closing of the social poll", ex);
        }
    }

    private void autoCloseTick() {
        Poll.Result closed = expireIfDue();
        if (closed != null) {
            announceClosed(closed);
        }
    }

    private Poll.Result expireIfDue() {
        synchronized (this) {
            Poll current = activePoll;
            if (current == null || !current.isDue(System.currentTimeMillis())) {
                return null;
            }
            Poll.Result result = current.close();
            activePoll = null;
            cancelCloseTask();
            return result;
        }
    }

    private boolean cancelActivePoll() {
        synchronized (this) {
            Poll current = activePoll;
            if (current == null) {
                return false;
            }
            current.close();
            activePoll = null;
            cancelCloseTask();
            return true;
        }
    }

    private void cancelCloseTask() {
        ScheduledTask current = closeTask;
        closeTask = null;
        if (current != null) {
            current.cancel();
        }
    }

    private void announceClosed(Poll.Result result) {
        ChatOutput.alert(book.text("social-poll-alert-closed", result.question(), result.yes(),
                result.no(), result.total()));
    }
}
