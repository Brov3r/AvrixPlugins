package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.command.CommandBook;
import zombie.characters.IsoPlayer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Registers the player statistics commands.
 * <p>
 * {@code /pstats} shows the kill, death and playtime totals of one account; the kill totals come
 * from the shared kill counters, so counters that are not flushed yet are included. {@code /top}
 * lists the leading accounts of one statistic from the committed database snapshot. {@code /rank}
 * places one account on every leaderboard with the same tie-break as {@code /top}, and
 * {@code /session} reports the online time and counter deltas of the running login session. All
 * commands perform short indexed reads synchronously and never scan a whole table.
 */
public final class StatsCommands {

    private static final String PSTATS_PERMISSION = "survivex.pstats";
    private static final String PSTATS_OTHERS_PERMISSION = "survivex.pstats.others";
    private static final String TOP_PERMISSION = "survivex.top";
    private static final String RANK_PERMISSION = "survivex.rank";
    private static final String RANK_OTHERS_PERMISSION = "survivex.rank.others";
    private static final String SESSION_PERMISSION = "survivex.session";
    private static final String SESSION_OTHERS_PERMISSION = "survivex.session.others";
    private static final String SELECT_KNOWN_ACCOUNT = "SELECT 1 FROM players WHERE account = ? LIMIT 1";

    /**
     * Prevents instantiation of the command registration helper.
     *
     * @throws UnsupportedOperationException always
     */
    private StatsCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Adds the player statistics commands to the command book.
     * <p>
     * {@code /pstats}, {@code /rank} and {@code /session} for another account require their
     * {@code survivex.<name>.others} permission in addition to the command permission. The history
     * service receives the counters, so a login session can capture its baseline counters.
     *
     * @param book     command book that owns registration, messages and permissions
     * @param database open database that stores the ranking columns
     * @param history  player-history service used for stored and live playtime and sessions
     * @param counters kill counters used for zombie kills, player kills and deaths
     * @throws NullPointerException if any argument is {@code null}
     */
    public static void register(CommandBook book, SqliteDatabase database, PlayerHistory history,
                                KillCounters counters) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(database, "Statistics database cannot be null");
        Objects.requireNonNull(history, "Player history cannot be null");
        Objects.requireNonNull(counters, "Kill counters cannot be null");

        history.bindCounters(counters);
        Leaderboards leaderboards = new Leaderboards(database);
        book.messages(defaultMessages());
        book.add("pstats", "playerstats,ps", "pstats [player]", PSTATS_PERMISSION, 0,
                context -> pstats(book, database, history, counters, context));
        book.add("top", "leaderboard", "top [zombies|kills|deaths|playtime|referrals]", TOP_PERMISSION, 0,
                context -> top(book, leaderboards, context));
        book.add("rank", "ranks", "rank [player]", RANK_PERMISSION, 0,
                context -> rank(book, database, leaderboards, context));
        book.add("session", "mystats", "session [player]", SESSION_PERMISSION, 0,
                context -> session(book, database, history, context));
    }

    private static String pstats(CommandBook book, SqliteDatabase database, PlayerHistory history,
                                 KillCounters counters, CommandContext context) {
        if (context.length() > 1) {
            return book.text("stats-usage-pstats", book.syntax("pstats"));
        }

        String requested = context.getString(0, "").strip();
        if (requested.isEmpty()) {
            return selfStats(book, history, counters, context);
        }

        String key = Accounts.key(requested);
        if (key == null) {
            return book.text("stats-usage-pstats", book.syntax("pstats"));
        }
        IsoPlayer sender = context.player();
        boolean self = sender != null && key.equals(Accounts.key(sender.getUsername()));
        if (self) {
            return selfStats(book, history, counters, context);
        }
        if (!book.allowed(context, PSTATS_OTHERS_PERMISSION)) {
            return book.text("denied");
        }
        if (!known(database, key) && Accounts.online(requested).isEmpty()) {
            return book.text("not-found", requested);
        }

        KillCounters.Counts counts = counters.totals(key);
        return book.text("stats-pstats-other", requested, counts.zombies(), counts.kills(), counts.deaths(),
                playtime(history.playtimeSeconds(key)));
    }

    private static String selfStats(CommandBook book, PlayerHistory history, KillCounters counters,
                                    CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        String key = Accounts.key(player.getUsername());
        if (key == null) {
            return book.text("failed");
        }

        KillCounters.Counts counts = counters.totals(key);
        return book.text("stats-pstats-self", counts.zombies(), counts.kills(), counts.deaths(),
                playtime(history.playtimeSeconds(key)));
    }

    private static String top(CommandBook book, Leaderboards leaderboards, CommandContext context) {
        if (context.length() > 1) {
            return book.text("stats-usage-top", book.syntax("top"));
        }

        Optional<Leaderboards.Metric> parsed =
                Leaderboards.Metric.parse(context.getString(0, Leaderboards.Metric.ZOMBIES.key()));
        if (parsed.isEmpty()) {
            return book.text("stats-usage-top", book.syntax("top"));
        }

        Leaderboards.Metric metric = parsed.get();
        List<Leaderboards.Ranked> rows = leaderboards.top(metric);
        if (rows.isEmpty()) {
            return book.text("stats-top-empty");
        }

        StringBuilder reply = new StringBuilder(book.text("stats-top-header", rows.size(), metric.key()));
        for (int index = 0; index < rows.size(); index++) {
            Leaderboards.Ranked row = rows.get(index);
            reply.append('\n').append(book.text("stats-top-entry", index + 1, row.account(),
                    score(metric, row.value())));
        }
        return reply.toString();
    }

    private static String rank(CommandBook book, SqliteDatabase database, Leaderboards leaderboards,
                               CommandContext context) {
        if (context.length() > 1) {
            return book.text("stats-usage-rank", book.syntax("rank"));
        }

        String requested = context.getString(0, "").strip();
        IsoPlayer sender = context.player();
        String key;
        String label;
        boolean self;
        if (requested.isEmpty()) {
            if (sender == null) {
                return book.text("player-only");
            }
            key = Accounts.key(sender.getUsername());
            if (key == null) {
                return book.text("failed");
            }
            label = sender.getUsername() == null ? key : sender.getUsername().strip();
            self = true;
        } else {
            key = Accounts.key(requested);
            if (key == null) {
                return book.text("stats-usage-rank", book.syntax("rank"));
            }
            self = sender != null && key.equals(Accounts.key(sender.getUsername()));
            if (!self && !book.allowed(context, RANK_OTHERS_PERMISSION)) {
                return book.text("denied");
            }
            if (!known(database, key) && Accounts.online(requested).isEmpty()) {
                return book.text("not-found", requested);
            }
            label = requested;
        }

        StringBuilder reply = new StringBuilder(self
                ? book.text("stats-rank-self-header")
                : book.text("stats-rank-header", label));
        for (Leaderboards.Metric metric : Leaderboards.Metric.values()) {
            Optional<Leaderboards.Placement> placement = leaderboards.placement(metric, key);
            reply.append('\n');
            if (placement.isPresent()) {
                Leaderboards.Placement place = placement.get();
                reply.append(book.text("stats-rank-entry", metric.key(), place.rank(),
                        score(metric, place.value())));
            } else {
                reply.append(book.text("stats-rank-unranked", metric.key()));
            }
        }
        return reply.toString();
    }

    private static String session(CommandBook book, SqliteDatabase database, PlayerHistory history,
                                  CommandContext context) {
        if (context.length() > 1) {
            return book.text("stats-usage-session", book.syntax("session"));
        }

        String requested = context.getString(0, "").strip();
        IsoPlayer sender = context.player();
        String key;
        String target;
        boolean self;
        if (requested.isEmpty()) {
            if (sender == null) {
                return book.text("player-only");
            }
            target = sender.getUsername();
            key = Accounts.key(target);
            if (key == null) {
                return book.text("failed");
            }
            self = true;
        } else {
            key = Accounts.key(requested);
            if (key == null) {
                return book.text("stats-usage-session", book.syntax("session"));
            }
            self = sender != null && key.equals(Accounts.key(sender.getUsername()));
            if (!self && !book.allowed(context, SESSION_OTHERS_PERMISSION)) {
                return book.text("denied");
            }
            if (!self && !known(database, key) && Accounts.online(requested).isEmpty()) {
                return book.text("not-found", requested);
            }
            target = requested;
        }

        Optional<PlayerHistory.SessionData> running = history.session(target);
        if (running.isEmpty()) {
            return self
                    ? book.text("stats-session-none-self")
                    : book.text("stats-session-none", target);
        }

        PlayerHistory.SessionData data = running.get();
        String duration = PlayerHistory.formatDuration(data.nanos());
        return self
                ? book.text("stats-session-self", duration, data.zombies(), data.kills(), data.deaths())
                : book.text("stats-session-other", target, duration, data.zombies(), data.kills(),
                        data.deaths());
    }

    private static boolean known(SqliteDatabase database, String key) {
        return database.exists(SELECT_KNOWN_ACCOUNT, key);
    }

    private static String playtime(long seconds) {
        return PlayerHistory.formatDuration(TimeUnit.SECONDS.toNanos(seconds));
    }

    private static String score(Leaderboards.Metric metric, long value) {
        return metric == Leaderboards.Metric.PLAYTIME
                ? PlayerHistory.formatDuration(TimeUnit.SECONDS.toNanos(value))
                : Long.toString(value);
    }

    private static Map<String, String> defaultMessages() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("stats-usage-pstats", "Usage: /{0}");
        messages.put("stats-pstats-self",
                "Your stats: {0} zombie kills, {1} player kills, {2} deaths, {3} playtime.");
        messages.put("stats-pstats-other",
                "{0} stats: {1} zombie kills, {2} player kills, {3} deaths, {4} playtime.");
        messages.put("stats-usage-top", "Usage: /{0}");
        messages.put("stats-top-header", "Top {0} players by {1}:");
        messages.put("stats-top-entry", "#{0} {1} - {2}");
        messages.put("stats-top-empty", "No players are ranked yet.");
        messages.put("stats-usage-rank", "Usage: /{0}");
        messages.put("stats-rank-self-header", "Your ranks:");
        messages.put("stats-rank-header", "{0} ranks:");
        messages.put("stats-rank-entry", "{0}: #{1} ({2})");
        messages.put("stats-rank-unranked", "{0}: unranked");
        messages.put("stats-usage-session", "Usage: /{0}");
        messages.put("stats-session-self",
                "Your session: {0} online, {1} zombie kills, {2} player kills, {3} deaths.");
        messages.put("stats-session-other",
                "{0} session: {1} online, {2} zombie kills, {3} player kills, {4} deaths.");
        messages.put("stats-session-none-self", "You have no active session.");
        messages.put("stats-session-none", "{0} has no active session.");
        return messages;
    }
}
