package io.github.brov3r.survivex.reward;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.Reward;
import io.github.brov3r.survivex.kit.RewardEvents;
import io.github.brov3r.survivex.player.Accounts;
import zombie.characters.IsoPlayer;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Registers and executes the {@code /daily} command.
 * <p>
 * The command claims one reward per local date in the configured time zone. Consecutive claims
 * advance the streak, a missed date resets it to day one, and the streak restarts after the highest
 * configured reward day. Accounts are resolved from the attached player character, so a split-screen
 * slot cannot inherit another player's streak.
 */
public final class DailyCommands {

    private static final String USAGE = "/daily [info]";
    private static final String PERMISSION = "survivex.daily";
    private static final String ALIASES = "dailyreward";

    /**
     * Prevents instantiation of the command registration helper.
     *
     * @throws UnsupportedOperationException always
     */
    private DailyCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the daily command and writes its default messages and configuration.
     * <p>
     * The {@code daily} section and messages are added to the book root; the caller persists that
     * tree together with the other command groups. Claims are stored in the supplied database, and
     * every delivery uses the existing kit or permission reward implementation.
     *
     * @param book     command book that owns registration, messages and permissions
     * @param database open database that stores daily streaks and reservations
     * @throws NullPointerException if {@code book} or {@code database} is {@code null}
     */
    public static void register(CommandBook book, SqliteDatabase database) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(database, "Daily database cannot be null");

        book.messages(defaultMessages());
        DailySettings settings = DailySettings.load(book);
        DailyStore store = new DailyStore(database);

        book.add("daily", ALIASES, USAGE, PERMISSION, 0,
                context -> execute(book, settings, store, context));
    }

    private static String execute(CommandBook book, DailySettings settings, DailyStore store,
                                  CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        String account = Accounts.key(player.getUsername());
        if (account == null) {
            return book.text("failed");
        }

        String[] args = context.args();
        if (args.length == 0) {
            return claim(book, settings, store, player, account);
        }
        if (args.length == 1 && "info".equalsIgnoreCase(args[0].strip())) {
            return info(book, settings, store, account);
        }
        return book.text("daily-usage", book.syntax("daily"));
    }

    private static String claim(CommandBook book, DailySettings settings, DailyStore store,
                                IsoPlayer player, String account) {
        LocalDate today = settings.today();
        DailyStore.Claim preview = store.preview(account, today, settings.cycleLength(),
                settings::hasReward);
        if (!preview.granted()) {
            return denied(book, preview.status());
        }

        Reward previewReward = settings.rewardFor(preview.day());
        if (previewReward == null) {
            return book.text("daily-no-reward");
        }
        String problem = previewReward.preflight(book, player);
        if (problem != null) {
            return problem;
        }

        DailyStore.Claim claim = store.reserve(account, today, settings.cycleLength(),
                settings::hasReward);
        if (!claim.granted()) {
            return denied(book, claim.status());
        }
        if (claim.day() != preview.day()) {
            store.release(account, claim);
            return book.text("daily-retry");
        }

        Reward reward = settings.rewardFor(claim.day());
        if (reward == null) {
            store.release(account, claim);
            return book.text("daily-no-reward");
        }

        Reward.Result result = reward.deliver(book, player);
        if (result == Reward.Result.NONE) {
            store.release(account, claim);
            return book.text("daily-failed");
        }
        boolean confirmed = store.confirm(account, claim);
        if (result == Reward.Result.SUCCESS) {
            if (confirmed) {
                RewardEvents.dailyClaimed(player, claim.day(), reward);
            }
            return book.text("daily-claimed", claim.day());
        }
        return book.text("daily-uncertain");
    }

    private static String info(CommandBook book, DailySettings settings, DailyStore store,
                               String account) {
        DailyStore.Snapshot snapshot = store.snapshot(account, settings.today(),
                settings.cycleLength(), settings::hasReward);
        DailyStore.State state = snapshot.state();
        if (state.lastDate() == null) {
            return book.text("daily-info-none");
        }
        DailyStore.Claim preview = snapshot.preview();
        String status = switch (preview.status()) {
            case GRANTED -> book.text("daily-status-ready", preview.day());
            case ALREADY_CLAIMED -> book.text("daily-status-claimed");
            case CLOCK_REVERSED -> book.text("daily-status-clock");
            case NO_REWARD -> book.text("daily-status-no-reward", preview.day());
            default -> book.text("failed");
        };
        return book.text("daily-info", state.streak(), state.lastDate()) + "\n" + status;
    }

    private static String denied(CommandBook book, DailyStore.Status status) {
        return switch (status) {
            case ALREADY_CLAIMED -> book.text("daily-already");
            case CLOCK_REVERSED -> book.text("daily-clock");
            case NO_REWARD -> book.text("daily-no-reward");
            default -> book.text("failed");
        };
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("daily-already", "You have already claimed today's daily reward.");
        messages.put("daily-claimed", "Daily reward for day {0} claimed.");
        messages.put("daily-clock", "The server clock moved backwards; daily rewards are "
                + "unavailable until the date catches up.");
        messages.put("daily-failed", "The daily reward could not be delivered; nothing was claimed.");
        messages.put("daily-info", "Daily streak: day {0}. Last claim: {1}.");
        messages.put("daily-info-none", "You have no daily streak yet. Use /daily to claim day 1.");
        messages.put("daily-no-reward", "No daily reward is configured for this day.");
        messages.put("daily-retry", "The daily reward day changed before delivery; nothing was "
                + "granted. Try again.");
        messages.put("daily-status-claimed", "Today's daily reward has already been claimed.");
        messages.put("daily-status-clock", "Daily rewards are unavailable because the server clock "
                + "moved backwards.");
        messages.put("daily-status-no-reward", "No daily reward is configured for day {0}.");
        messages.put("daily-status-ready", "Today's reward (day {0}) is ready. Use /daily to claim it.");
        messages.put("daily-uncertain", "The daily reward delivery could not be confirmed; the claim "
                + "was consumed.");
        messages.put("daily-usage", "Usage: {0}");
        return messages;
    }
}
