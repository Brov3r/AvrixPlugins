package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntToLongFunction;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the ranking queries of the player statistics leaderboard.
 * <p>
 * Every case builds the production schema in a temporary database and fills it with 50,000 accounts
 * whose statistic values are known, so the expected ranking is computed independently in Java. The
 * tests also check that each metric is served by its covering index without a temporary sort and
 * that the metric whitelist rejects unknown names.
 */
class LeaderboardsTest extends DatabaseTest {

    private static final int ROW_COUNT = 50_000;
    private static final int TOP_LIMIT = 10;

    private static final String CREATE_REFERRALS = "CREATE TABLE referral_codes("
            + "account TEXT PRIMARY KEY NOT NULL, code TEXT NOT NULL UNIQUE, "
            + "invites INTEGER NOT NULL DEFAULT 0)";
    private static final String CREATE_REFERRAL_INDEX = "CREATE INDEX IF NOT EXISTS referral_top_idx "
            + "ON referral_codes(invites DESC, account ASC)";
    private static final String INSERT_PLAYER = "INSERT INTO players("
            + "account, playtime_seconds, zombie_kills, player_kills, deaths) VALUES (?, ?, ?, ?, ?)";
    private static final String INSERT_REFERRAL = "INSERT INTO referral_codes(account, code, invites) "
            + "VALUES (?, ?, ?)";

    @Test
    void ranksExactTopTenWithAccountTieBreakForEveryMetric(@TempDir Path directory) {
        SqliteDatabase database = populated(directory);
        Leaderboards leaderboards = new Leaderboards(database);

        assertRanking(leaderboards, Leaderboards.Metric.ZOMBIES, LeaderboardsTest::zombies);
        assertRanking(leaderboards, Leaderboards.Metric.KILLS, LeaderboardsTest::kills);
        assertRanking(leaderboards, Leaderboards.Metric.DEATHS, LeaderboardsTest::deaths);
        assertRanking(leaderboards, Leaderboards.Metric.PLAYTIME, LeaderboardsTest::playtime);
        assertRanking(leaderboards, Leaderboards.Metric.REFERRALS, LeaderboardsTest::invites);
    }

    @Test
    void ranksThroughCoveringIndicesWithoutTemporarySort(@TempDir Path directory) {
        SqliteDatabase database = populated(directory);
        new Leaderboards(database);

        assertPlan(database, Leaderboards.Metric.ZOMBIES, "players_zombie_kills_idx");
        assertPlan(database, Leaderboards.Metric.KILLS, "players_player_kills_idx");
        assertPlan(database, Leaderboards.Metric.DEATHS, "players_deaths_idx");
        assertPlan(database, Leaderboards.Metric.PLAYTIME, "players_playtime_idx");
        assertPlan(database, Leaderboards.Metric.REFERRALS, "referral_top_idx");
    }

    @Test
    void createsRankingIndicesOnStartupAndKeepsTheHistoryIndex(@TempDir Path directory) {
        SqliteDatabase database = open(directory.resolve("leaderboards.db"));
        new HistoryStore(database);

        new Leaderboards(database);
        new Leaderboards(database);

        List<String> names = database.query(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name IN (?, ?, ?, ?)",
                row -> row.getString(1),
                "players_playtime_idx", "players_zombie_kills_idx",
                "players_player_kills_idx", "players_deaths_idx");
        assertEquals(Set.of("players_playtime_idx", "players_zombie_kills_idx",
                        "players_player_kills_idx", "players_deaths_idx"), Set.copyOf(names),
                "The statistic indices must exist once after repeated startup");
    }

    @Test
    void resolvesOnlyWhitelistedMetricNames() {
        assertEquals(Optional.of(Leaderboards.Metric.DEATHS), Leaderboards.Metric.parse(" DEATHS "));
        assertEquals(Optional.of(Leaderboards.Metric.REFERRALS), Leaderboards.Metric.parse("referrals"));
        assertTrue(Leaderboards.Metric.parse("zombies DESC; DROP TABLE players").isEmpty());
        assertTrue(Leaderboards.Metric.parse(null).isEmpty());
        assertTrue(Leaderboards.Metric.parse("").isEmpty());
    }

    private static void assertRanking(Leaderboards leaderboards, Leaderboards.Metric metric,
                                      IntToLongFunction values) {
        assertEquals(expectedTop(values), leaderboards.top(metric),
                "Ranking of " + metric + " differs from the independent reference order");
        assertTrue(tiedTopRows(values) > TOP_LIMIT,
                "Metric " + metric + " must resolve a tie that is larger than the listed top ten");
    }

    private static void assertPlan(SqliteDatabase database, Leaderboards.Metric metric, String index) {
        List<String> plan = database.query("EXPLAIN QUERY PLAN " + metric.query(), row -> row.getString(4));
        String details = String.join(" | ", plan);
        assertTrue(details.contains("USING COVERING INDEX " + index),
                "Metric " + metric + " must be ranked through the covering index " + index + ": " + details);
        assertFalse(details.contains("TEMP B-TREE"),
                "Metric " + metric + " must not sort through a temporary tree: " + details);
    }

    private static List<Leaderboards.Ranked> expectedTop(IntToLongFunction values) {
        List<Leaderboards.Ranked> rows = new ArrayList<>(ROW_COUNT);
        for (int index = 1; index <= ROW_COUNT; index++) {
            rows.add(new Leaderboards.Ranked(account(index), values.applyAsLong(index)));
        }
        rows.sort(Comparator.comparingLong(Leaderboards.Ranked::value).reversed()
                .thenComparing(Leaderboards.Ranked::account));
        return List.copyOf(rows.subList(0, TOP_LIMIT));
    }

    private static long tiedTopRows(IntToLongFunction values) {
        long best = IntStream.rangeClosed(1, ROW_COUNT).mapToLong(values).max().orElseThrow();
        return IntStream.rangeClosed(1, ROW_COUNT).filter(index -> values.applyAsLong(index) == best).count();
    }

    private SqliteDatabase populated(Path directory) {
        SqliteDatabase database = open(directory.resolve("leaderboards.db"));
        new HistoryStore(database);
        database.execute(CREATE_REFERRALS);
        database.execute(CREATE_REFERRAL_INDEX);
        insertPlayers(database);
        insertReferrals(database);
        return database;
    }

    private static void insertPlayers(SqliteDatabase database) {
        database.transaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_PLAYER)) {
                for (int index = 1; index <= ROW_COUNT; index++) {
                    statement.setString(1, account(index));
                    statement.setLong(2, playtime(index));
                    statement.setLong(3, zombies(index));
                    statement.setLong(4, kills(index));
                    statement.setLong(5, deaths(index));
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }

    private static void insertReferrals(SqliteDatabase database) {
        database.transaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_REFERRAL)) {
                for (int index = 1; index <= ROW_COUNT; index++) {
                    statement.setString(1, account(index));
                    statement.setString(2, "code" + index);
                    statement.setLong(3, invites(index));
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }

    private static String account(int index) {
        return String.format(Locale.ROOT, "player%05d", index);
    }

    private static long zombies(int index) {
        return index * 37L % 500L;
    }

    private static long kills(int index) {
        return index * 53L % 400L;
    }

    private static long deaths(int index) {
        return index * 71L % 300L;
    }

    private static long playtime(int index) {
        return index * 97L % 2000L;
    }

    private static long invites(int index) {
        return index * 29L % 100L;
    }
}
