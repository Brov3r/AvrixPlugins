package io.github.brov3r.survivex.reward;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.Reward;
import io.github.brov3r.survivex.kit.RewardEvents;
import io.github.brov3r.survivex.player.Accounts;
import io.github.brov3r.survivex.player.PlayerHistory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Registers and executes the {@code /ref} and {@code /refstats} commands.
 * <p>
 * {@code /ref} shows the personal code, links an inviter, claims one available reward, lists the
 * invited players page by page or shows the inviter of the player. {@code /refstats} shows
 * aggregated server counters or the counters of one player. Accounts are
 * always resolved from the attached player character, not from the connection sender name, so a
 * split-screen slot cannot inherit another player's referral identity.
 */
public final class ReferralCommands {

    private static final String REF_USAGE = "ref [code|claim|list [page]|info]";
    private static final String OLD_REF_USAGE = "ref [code|claim]";
    private static final String STATS_USAGE = "refstats [player]";
    private static final String REF_PERMISSION = "survivex.ref";
    private static final String STATS_PERMISSION = "survivex.refstats";
    private static final int TOP_INVITERS = 5;
    private static final int LIST_PAGE_SIZE = 5;
    private static final int MAX_LIST_PAGE = 10_000;

    /**
     * Prevents instantiation of the command registration helper.
     *
     * @throws UnsupportedOperationException always
     */
    private ReferralCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the referral commands and writes their default messages and settings.
     * <p>
     * The commands, messages and referral section are added to the book root; the caller persists
     * that tree together with the other command groups. The store keeps its own tables in the
     * supplied database, and playtime thresholds are read through the started history service.
     *
     * @param book     command book that owns registration, messages and permissions
     * @param database open database that stores referral codes and invitations
     * @param history  player-history service used for total playtime
     * @throws NullPointerException if {@code book}, {@code database} or {@code history} is {@code null}
     */
    public static void register(CommandBook book, SqliteDatabase database, PlayerHistory history) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(database, "Referral database cannot be null");
        Objects.requireNonNull(history, "Player history cannot be null");

        book.messages(defaultMessages());
        migrateUsage(book.root());
        ReferralSettings settings = ReferralSettings.load(book);
        ReferralStore store = new ReferralStore(database);

        book.add("ref", "referral", REF_USAGE, REF_PERMISSION, 0,
                context -> ref(book, store, settings, history, context));
        book.add("refstats", "invites,rs", STATS_USAGE, STATS_PERMISSION, 0,
                context -> stats(book, store, context));
    }

    private static String ref(CommandBook book, ReferralStore store, ReferralSettings settings,
                              PlayerHistory history, CommandContext context) {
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
            ReferralStore.Profile profile = store.profile(account);
            return book.text("referral-code", profile.code(), profile.invites());
        }

        String argument = args[0].strip();
        if ("claim".equalsIgnoreCase(argument)) {
            if (args.length > 1) {
                return usage(book);
            }
            return claim(book, store, settings, history, player, account);
        }
        if ("list".equalsIgnoreCase(argument)) {
            if (args.length > 2) {
                return usage(book);
            }
            return list(book, store, settings, history, account, args.length == 2 ? args[1] : null);
        }
        if ("info".equalsIgnoreCase(argument)) {
            if (args.length > 1) {
                return usage(book);
            }
            return info(book, store, settings, history, account);
        }
        if (args.length > 1 || argument.isEmpty()) {
            return usage(book);
        }
        return bind(book, store, settings, history, player, account, argument);
    }

    private static String list(CommandBook book, ReferralStore store, ReferralSettings settings,
                               PlayerHistory history, String account, String rawPage) {
        int page;
        try {
            page = parsePage(rawPage);
        } catch (IllegalArgumentException ex) {
            return usage(book);
        }

        ReferralStore.InviteePage result = store.invitees(account, LIST_PAGE_SIZE,
                (page - 1) * LIST_PAGE_SIZE);
        int pageCount = pages(result.total());
        if (page > pageCount) {
            return book.text("referral-list-page-out", page, pageCount);
        }
        if (result.entries().isEmpty()) {
            return book.text("referral-list-empty");
        }

        long rewardSeconds = settings.rewardSeconds();
        StringBuilder reply = new StringBuilder(
                book.text("referral-list-header", result.total(), page, pageCount));
        for (ReferralStore.Invitee invitee : result.entries()) {
            long playtime = Math.max(0L, history.playtimeSeconds(invitee.invitee()));
            reply.append('\n').append(book.text("referral-list-entry", invitee.invitee(),
                    Math.min(playtime, rewardSeconds) / 60L, rewardSeconds / 60L,
                    rewardStatus(book, settings.reward(ReferralStore.ClaimRole.INVITER),
                            invitee.inviterClaimed(), playtime, rewardSeconds),
                    rewardStatus(book, settings.reward(ReferralStore.ClaimRole.INVITEE),
                            invitee.inviteeClaimed(), playtime, rewardSeconds)));
        }
        return reply.toString();
    }

    private static String info(CommandBook book, ReferralStore store, ReferralSettings settings,
                               PlayerHistory history, String account) {
        long playtime = Math.max(0L, history.playtimeSeconds(account));
        Optional<ReferralStore.InviterInfo> link = store.inviter(account);
        if (link.isPresent()) {
            ReferralStore.InviterInfo inviter = link.get();
            if (inviter.inviteeClaimed()) {
                return book.text("referral-info-bound", inviter.inviter(),
                        book.fragment("referral-info-status-claimed"));
            }
            if (settings.reward(ReferralStore.ClaimRole.INVITEE) == null) {
                return book.text("referral-info-bound", inviter.inviter(),
                        book.fragment("referral-info-status-unavailable"));
            }
            long remaining = settings.rewardSeconds() - playtime;
            if (remaining <= 0L) {
                return book.text("referral-info-bound", inviter.inviter(),
                        book.fragment("referral-info-status-ready"));
            }
            return book.text("referral-info-bound-locked", inviter.inviter(),
                    minutesUntil(remaining));
        }
        if (playtime >= settings.bindSeconds()) {
            return book.text("referral-info-window-closed", settings.bindSeconds() / 60L);
        }
        return book.text("referral-info-unbound",
                minutesUntil(settings.bindSeconds() - playtime));
    }

    private static Object rewardStatus(CommandBook book, Reward reward, boolean claimed, long playtime,
                                       long rewardSeconds) {
        if (claimed) {
            return book.fragment("referral-list-reward-claimed");
        }
        if (reward == null) {
            return book.fragment("referral-list-reward-unavailable");
        }
        if (playtime >= rewardSeconds) {
            return book.fragment("referral-list-reward-ready");
        }
        return book.fragment("referral-list-reward-locked");
    }

    private static long minutesUntil(long seconds) {
        return Math.max(1L, (seconds + 59L) / 60L);
    }

    private static String usage(CommandBook book) {
        return book.text("referral-usage", book.syntax("ref"));
    }

    /**
     * Parses a one-based page number with a bounded, digits-only format.
     *
     * @param raw configured page text, {@code null} selects the first page
     * @return positive page number within the supported range
     * @throws IllegalArgumentException if the text is blank, not made of digits, or out of range
     */
    static int parsePage(String raw) {
        String value = raw == null ? "1" : raw.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Page cannot be blank");
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException("Page must be a positive integer");
            }
        }
        long parsed;
        try {
            parsed = Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Page is out of range", ex);
        }
        if (parsed < 1L || parsed > MAX_LIST_PAGE) {
            throw new IllegalArgumentException("Page is out of range");
        }
        return (int) parsed;
    }

    /**
     * Returns the number of pages needed for a number of list entries.
     *
     * @param total number of entries
     * @return at least one page, capped at the supported page range
     */
    static int pages(int total) {
        if (total <= 0) {
            return 1;
        }
        long pages = total / LIST_PAGE_SIZE + (total % LIST_PAGE_SIZE == 0 ? 0 : 1);
        return pages > MAX_LIST_PAGE ? MAX_LIST_PAGE : (int) pages;
    }

    /**
     * Replaces the previous default usage of {@code /ref} with the extended syntax.
     * <p>
     * Only an unchanged old default is migrated, so a custom usage that merely contains the old
     * text is preserved.
     *
     * @param root raw root node of the plugin configuration
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static void migrateUsage(CommentedConfigurationNode root) {
        Objects.requireNonNull(root, "Configuration root cannot be null");
        CommentedConfigurationNode usage = root.node("commands", "ref", "usage");
        Object raw = usage.raw();
        if (raw instanceof String text && OLD_REF_USAGE.equals(text.strip())) {
            usage.raw(REF_USAGE);
        }
    }

    private static String bind(CommandBook book, ReferralStore store, ReferralSettings settings,
                               PlayerHistory history, IsoPlayer player, String account, String code) {
        ReferralStore.BindResult result = store.bind(account, code,
                history.playtimeSeconds(account), settings.bindSeconds());
        return switch (result.status()) {
            case BOUND -> {
                RewardEvents.referralBound(player, result.inviter(), account,
                        code.toUpperCase(Locale.ROOT));
                yield book.text("referral-bound", result.inviter());
            }
            case UNKNOWN_CODE -> book.text("referral-bind-unknown", code);
            case SELF -> book.text("referral-bind-self");
            case ALREADY_LINKED -> book.text("referral-bind-already");
            case TOO_LATE -> book.text("referral-bind-late", settings.bindSeconds() / 60L);
            case CYCLE -> book.text("referral-bind-cycle");
            default -> book.text("failed");
        };
    }

    private static String claim(CommandBook book, ReferralStore store, ReferralSettings settings,
                                PlayerHistory history, IsoPlayer player, String account) {
        ReferralStore.ClaimSelection selection = store.claimCandidate(account,
                settings.rewardSeconds(), history::playtimeSeconds);
        ReferralStore.ClaimCandidate candidate = selection.candidate();
        if (candidate == null) {
            if (selection.pending() == 0) {
                return book.text("referral-claim-none");
            }
            return book.text("referral-claim-locked", settings.rewardSeconds() / 60L);
        }

        Reward reward = settings.reward(candidate.role());
        String problem = claimProblem(book, reward, player);
        if (problem != null) {
            ReferralStore.ClaimSelection alternative = store.claimCandidate(account,
                    settings.rewardSeconds(), history::playtimeSeconds, candidate.role());
            ReferralStore.ClaimCandidate fallback = alternative.candidate();
            if (fallback == null) {
                return problem;
            }
            Reward fallbackReward = settings.reward(fallback.role());
            if (claimProblem(book, fallbackReward, player) != null) {
                return problem;
            }
            candidate = fallback;
            reward = fallbackReward;
        }

        String token = store.reserve(candidate, account);
        if (token == null) {
            return book.text("referral-claim-none");
        }
        Reward.Result result = reward.deliver(book, player);
        if (result == Reward.Result.SUCCESS) {
            RewardEvents.referralClaimed(player, candidate.inviter(), candidate.invitee(),
                    candidate.role() == ReferralStore.ClaimRole.INVITER, reward);
            return book.text("referral-claim-success");
        }
        if (result == Reward.Result.NONE) {
            store.release(candidate, token);
            return book.text("referral-claim-failed");
        }
        return book.text("referral-claim-uncertain");
    }

    private static String claimProblem(CommandBook book, Reward reward, IsoPlayer player) {
        if (reward == null) {
            return book.text("referral-claim-unavailable");
        }
        return reward.preflight(book, player);
    }

    private static String stats(CommandBook book, ReferralStore store, CommandContext context) {
        if (context.length() > 1) {
            return book.text("referral-stats-usage", book.syntax("refstats"));
        }
        if (context.length() == 0) {
            return serverStats(book, store);
        }
        String requested = context.getString(0, "").strip();
        if (requested.isEmpty()) {
            return book.text("referral-stats-usage", book.syntax("refstats"));
        }
        ReferralStore.PlayerStats stats = store.playerStats(requested);
        return book.text("referral-stats-player", requested, stats.invitations(), stats.rewards());
    }

    private static String serverStats(CommandBook book, ReferralStore store) {
        ReferralStore.ServerStats stats = store.stats();
        List<ReferralStore.TopInviter> top = store.topInviters(TOP_INVITERS);
        String leaderboard = top.isEmpty()
                ? book.text("referral-stats-top-empty")
                : topText(book, top);
        return book.text("referral-stats-server", stats.players(), stats.invitations(),
                stats.inviteeClaimed(), stats.inviterClaimed())
                + "\n" + book.text("referral-stats-top", leaderboard);
    }

    private static String topText(CommandBook book, List<ReferralStore.TopInviter> top) {
        StringBuilder entries = new StringBuilder();
        for (ReferralStore.TopInviter inviter : top) {
            if (entries.length() > 0) {
                entries.append(", ");
            }
            entries.append(book.text("referral-stats-top-entry", inviter.account(), inviter.invites()));
        }
        return entries.toString();
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("referral-bind-already", "You have already linked an inviter.");
        messages.put("referral-bind-cycle", "This referral would create a loop of invitations.");
        messages.put("referral-bind-late",
                "An inviter can only be linked within the first {0} minutes of playtime.");
        messages.put("referral-bind-self", "You cannot use your own referral code.");
        messages.put("referral-bind-unknown", "No account uses the referral code {0}.");
        messages.put("referral-bound", "You linked your account to {0}.");
        messages.put("referral-claim-failed",
                "The reward could not be delivered; nothing was claimed.");
        messages.put("referral-claim-locked", "This referral reward unlocks after {0} minutes of the "
                + "invited player's total playtime.");
        messages.put("referral-claim-none", "You have no referral rewards to claim.");
        messages.put("referral-claim-success", "Referral reward claimed.");
        messages.put("referral-claim-uncertain",
                "The reward delivery could not be confirmed; the claim stays reserved.");
        messages.put("referral-claim-unavailable", "No reward is configured for this invitation.");
        messages.put("referral-code", "Your referral code is {0}. Players who linked you: {1}.");
        messages.put("referral-info-bound", "Your inviter is {0}. Your referral reward: {1}.");
        messages.put("referral-info-bound-locked", "Your inviter is {0}. Your referral reward "
                + "unlocks after {1} more minute(s) of playtime.");
        messages.put("referral-info-status-claimed", "claimed");
        messages.put("referral-info-status-ready", "ready to claim");
        messages.put("referral-info-status-unavailable", "unavailable");
        messages.put("referral-info-unbound", "You have no inviter yet. You can still link one "
                + "within {0} more minute(s) of playtime.");
        messages.put("referral-info-window-closed",
                "You have no inviter, and the {0}-minute linking window has closed.");
        messages.put("referral-list-empty", "You have not invited any players yet.");
        messages.put("referral-list-entry", "{0}: playtime {1}/{2} min, your reward {3}, "
                + "invitee reward {4}.");
        messages.put("referral-list-header", "Your invited players ({0} total, page {1}/{2}):");
        messages.put("referral-list-page-out", "Page {0} is out of range; the last page is {1}.");
        messages.put("referral-list-reward-claimed", "claimed");
        messages.put("referral-list-reward-locked", "locked");
        messages.put("referral-list-reward-ready", "ready");
        messages.put("referral-list-reward-unavailable", "unavailable");
        messages.put("referral-stats-player",
                "Referral statistics for {0}: invitations {1}, rewards claimed {2}.");
        messages.put("referral-stats-server", "Referral statistics: {0} player(s), {1} invitation(s), "
                + "{2} invitee reward(s) claimed, {3} inviter reward(s) claimed.");
        messages.put("referral-stats-top", "Top inviters: {0}");
        messages.put("referral-stats-top-empty", "none");
        messages.put("referral-stats-top-entry", "{0} ({1})");
        messages.put("referral-stats-usage", "Usage: {0}");
        messages.put("referral-usage", "Usage: {0}");
        return messages;
    }
}
