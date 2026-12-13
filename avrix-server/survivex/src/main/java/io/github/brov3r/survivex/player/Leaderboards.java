package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Ranks the accounts of a player statistic.
 * <p>
 * A leaderboard reads the committed database state with one short indexed read: the query returns
 * only the account name and the ranked column, orders by the metric descending with the account name
 * as the tie-breaker, and stops after ten rows. The constructor creates the statistic indices that
 * make these reads covering and remove the temporary sort. The playtime index belongs to the history
 * store and the referral index to the referral store, so they are not created here.
 * <p>
 * A single account can be placed with the same ordering: the number of higher scores plus the number
 * of equal scores with a smaller account name, plus one. Ranking only counts committed rows and never
 * scans a whole table.
 */
final class Leaderboards {

    private static final int TOP_LIMIT = 10;

    private static final String CREATE_ZOMBIE_KILLS_INDEX = "CREATE INDEX IF NOT EXISTS players_zombie_kills_idx "
            + "ON players(zombie_kills DESC, account ASC)";
    private static final String CREATE_PLAYER_KILLS_INDEX = "CREATE INDEX IF NOT EXISTS players_player_kills_idx "
            + "ON players(player_kills DESC, account ASC)";
    private static final String CREATE_DEATHS_INDEX = "CREATE INDEX IF NOT EXISTS players_deaths_idx "
            + "ON players(deaths DESC, account ASC)";

    private final SqliteDatabase database;

    /**
     * Creates the leaderboard reader and ensures the statistic indices exist.
     * <p>
     * The player-history schema must already exist, because the indices are created on the
     * {@code players} table owned by the history store. Creating an existing index has no effect.
     *
     * @param database open database that stores the ranking columns
     * @throws NullPointerException if the database is {@code null}
     */
    Leaderboards(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Leaderboard database cannot be null");
        database.execute(CREATE_ZOMBIE_KILLS_INDEX);
        database.execute(CREATE_PLAYER_KILLS_INDEX);
        database.execute(CREATE_DEATHS_INDEX);
    }

    /**
     * Returns the leading accounts of one statistic in ranking order.
     *
     * @param metric statistic to rank
     * @return up to ten ranked rows, highest score first and equal scores ordered by account name
     * @throws NullPointerException if the metric is {@code null}
     */
    List<Ranked> top(Metric metric) {
        Objects.requireNonNull(metric, "Leaderboard metric cannot be null");
        return database.query(metric.query(), row -> new Ranked(row.getString(1), row.getLong(2)));
    }

    /**
     * Places one account on a leaderboard with the same ordering as {@link #top(Metric)}.
     * <p>
     * The rank is the count of higher scores plus the count of equal scores with a smaller account
     * name plus one, so equal scores are ordered by account name. Both counts are correlated
     * subqueries of one indexed statement, so the score and its rank come from the same database
     * snapshot. The account must have a committed row for the metric; an account without stats in
     * that table has no placement.
     *
     * @param metric  statistic to rank
     * @param account account name, normalized with {@link Accounts#key(String)}
     * @return rank and stored score of the account, or empty when it has no committed row
     * @throws NullPointerException if the metric is {@code null}
     */
    Optional<Placement> placement(Metric metric, String account) {
        Objects.requireNonNull(metric, "Leaderboard metric cannot be null");
        String key = Accounts.key(account);
        if (key == null) {
            return Optional.empty();
        }
        return database.queryOne(metric.placementQuery(),
                row -> new Placement(row.getLong(2), row.getLong(1)), key);
    }

    /**
     * Statistics that can be ranked.
     * <p>
     * The list is a strict whitelist of constant table and column names, so a command argument can
     * never become part of a SQL statement. Every query of an entry is derived from these constants.
     */
    enum Metric {

        /**
         * Zombies killed by the account, read from {@code players.zombie_kills}.
         */
        ZOMBIES("zombies", "players", "zombie_kills"),

        /**
         * Players killed by the account, read from {@code players.player_kills}.
         */
        KILLS("kills", "players", "player_kills"),

        /**
         * Deaths of the account, read from {@code players.deaths}.
         */
        DEATHS("deaths", "players", "deaths"),

        /**
         * Stored playtime of the account in seconds, read from {@code players.playtime_seconds}.
         */
        PLAYTIME("playtime", "players", "playtime_seconds"),

        /**
         * Successful invites of the account, read from {@code referral_codes.invites}.
         */
        REFERRALS("referrals", "referral_codes", "invites");

        private final String key;
        private final String table;
        private final String column;

        Metric(String key, String table, String column) {
            this.key = key;
            this.table = table;
            this.column = column;
        }

        /**
         * Resolves a command argument to a ranked statistic.
         *
         * @param argument raw command argument, may be {@code null}
         * @return the matching statistic, or empty when the name is not whitelisted
         */
        static Optional<Metric> parse(String argument) {
            String value = argument == null ? "" : argument.strip().toLowerCase(Locale.ROOT);
            for (Metric metric : values()) {
                if (metric.key.equals(value)) {
                    return Optional.of(metric);
                }
            }
            return Optional.empty();
        }

        /**
         * Returns the command argument that selects this statistic.
         *
         * @return lowercase statistic name used by the command
         */
        String key() {
            return key;
        }

        /**
         * Returns the ranking query of this statistic.
         *
         * @return complete query with the row limit already applied
         */
        String query() {
            return "SELECT account, " + column + " FROM " + table
                    + " ORDER BY " + column + " DESC, account ASC LIMIT " + TOP_LIMIT;
        }

        /**
         * Returns the query that reads the stored score and rank of one account.
         * <p>
         * The correlated subqueries count the higher scores and the equal scores with a smaller
         * account name, which keeps the tie order of {@link #query()} in a single snapshot.
         *
         * @return query with one account placeholder
         */
        String placementQuery() {
            String outer = table + " o";
            String inner = table + " i";
            return "SELECT o." + column + ", "
                    + "(SELECT COUNT(*) FROM " + inner + " WHERE i." + column + " > o." + column + ") "
                    + "+ (SELECT COUNT(*) FROM " + inner + " WHERE i." + column + " = o." + column
                    + " AND i.account < o.account) + 1 "
                    + "FROM " + outer + " WHERE o.account = ?";
        }
    }

    /**
     * One ranked account together with its stored score.
     *
     * @param account normalized account key
     * @param value   stored score of the ranked statistic
     */
    record Ranked(String account, long value) {
    }

    /**
     * Rank of one account together with its stored score.
     *
     * @param rank  one-based position, with equal scores ordered by account name
     * @param value stored score of the ranked statistic
     */
    record Placement(long rank, long value) {
    }
}
