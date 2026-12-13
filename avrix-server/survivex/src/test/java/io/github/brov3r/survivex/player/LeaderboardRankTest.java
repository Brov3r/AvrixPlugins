package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.ToLongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the single-account placement of the player statistics leaderboards.
 * <p>
 * The database contains tied scores in every ranked column, so a rank must count the accounts with
 * a higher score and the tied accounts with a smaller account name, exactly like the leaderboard
 * ordering. The expected ranks are computed independently in Java, and every placement is compared
 * with the position of the same account in the top list.
 */
class LeaderboardRankTest extends DatabaseTest {

    private static final int ROW_COUNT = 60;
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
    void placesEveryAccountWithTheLeaderboardTieBreak(@TempDir Path directory) {
        SqliteDatabase database = populated(directory);
        Leaderboards leaderboards = new Leaderboards(database);
        List<Row> rows = rows();

        assertPlacements(leaderboards, rows, Leaderboards.Metric.ZOMBIES, Row::zombies);
        assertPlacements(leaderboards, rows, Leaderboards.Metric.KILLS, Row::kills);
        assertPlacements(leaderboards, rows, Leaderboards.Metric.DEATHS, Row::deaths);
        assertPlacements(leaderboards, rows, Leaderboards.Metric.PLAYTIME, Row::playtime);
        assertPlacements(leaderboards, rows.subList(0, ROW_COUNT - 1), Leaderboards.Metric.REFERRALS,
                Row::invites);
    }

    @Test
    void skipsAccountsWithoutARowInTheMetricTable(@TempDir Path directory) {
        SqliteDatabase database = populated(directory);
        Leaderboards leaderboards = new Leaderboards(database);
        Row withoutReferral = rows().get(ROW_COUNT - 1);

        assertTrue(leaderboards.placement(Leaderboards.Metric.REFERRALS, withoutReferral.account()).isEmpty(),
                "An account without a referral row must not receive a referral rank");
        assertTrue(leaderboards.placement(Leaderboards.Metric.ZOMBIES, withoutReferral.account()).isPresent(),
                "The same account must still be ranked by its player row");
    }

    @Test
    void ignoresUnknownAndBlankAccounts(@TempDir Path directory) {
        SqliteDatabase database = populated(directory);
        Leaderboards leaderboards = new Leaderboards(database);

        assertTrue(leaderboards.placement(Leaderboards.Metric.ZOMBIES, "ghost").isEmpty());
        assertTrue(leaderboards.placement(Leaderboards.Metric.ZOMBIES, null).isEmpty());
        assertTrue(leaderboards.placement(Leaderboards.Metric.ZOMBIES, "   ").isEmpty());
    }

    private static void assertPlacements(Leaderboards leaderboards, List<Row> rows,
                                         Leaderboards.Metric metric, ToLongFunction<Row> score) {
        List<Leaderboards.Ranked> top = leaderboards.top(metric);
        assertTrue(top.size() == TOP_LIMIT, "The leaderboard must return its full top ten");
        for (int index = 0; index < top.size(); index++) {
            Leaderboards.Ranked ranked = top.get(index);
            Leaderboards.Placement placement = leaderboards.placement(metric, ranked.account()).orElseThrow();
            assertEquals(index + 1L, placement.rank(),
                    "The rank of a listed account must match its leaderboard position for " + metric);
        }

        for (Row row : rows) {
            long value = score.applyAsLong(row);
            Leaderboards.Placement expected = new Leaderboards.Placement(expectedRank(rows, row, score), value);
            assertEquals(Optional.of(expected), leaderboards.placement(metric, row.account()),
                    "Unexpected placement of " + row.account() + " for " + metric);
            assertEquals(Optional.of(expected),
                    leaderboards.placement(metric, row.account().toUpperCase(Locale.ROOT)),
                    "The placement must use the normalized account key for " + metric);
        }
    }

    private static long expectedRank(List<Row> rows, Row target, ToLongFunction<Row> score) {
        long targetScore = score.applyAsLong(target);
        long higher = rows.stream().filter(row -> score.applyAsLong(row) > targetScore).count();
        long tiedBefore = rows.stream().filter(row -> score.applyAsLong(row) == targetScore
                && row.account().compareTo(target.account()) < 0).count();
        return 1L + higher + tiedBefore;
    }

    private static List<Row> rows() {
        List<Row> rows = new ArrayList<>(ROW_COUNT);
        for (int index = 0; index < ROW_COUNT; index++) {
            rows.add(new Row(account(index), zombies(index), kills(index), deaths(index),
                    playtime(index), invites(index)));
        }
        return List.copyOf(rows);
    }

    private SqliteDatabase populated(Path directory) {
        SqliteDatabase database = open(directory.resolve("rank.db"));
        new HistoryStore(database);
        database.execute(CREATE_REFERRALS);
        database.execute(CREATE_REFERRAL_INDEX);
        List<Row> rows = rows();
        insertPlayers(database, rows);
        insertReferrals(database, rows);
        return database;
    }

    private static void insertPlayers(SqliteDatabase database, List<Row> rows) {
        database.transaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_PLAYER)) {
                for (Row row : rows) {
                    statement.setString(1, row.account());
                    statement.setLong(2, row.playtime());
                    statement.setLong(3, row.zombies());
                    statement.setLong(4, row.kills());
                    statement.setLong(5, row.deaths());
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }

    private static void insertReferrals(SqliteDatabase database, List<Row> rows) {
        database.transaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT_REFERRAL)) {
                for (int index = 0; index < rows.size() - 1; index++) {
                    Row row = rows.get(index);
                    statement.setString(1, row.account());
                    statement.setString(2, "code" + index);
                    statement.setLong(3, row.invites());
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }

    private static String account(int index) {
        return String.format(Locale.ROOT, "player%03d", index);
    }

    private static long zombies(int index) {
        return index * 7L % 11L;
    }

    private static long kills(int index) {
        return index * 3L % 9L;
    }

    private static long deaths(int index) {
        return index * 5L % 13L;
    }

    private static long playtime(int index) {
        return index * 11L % 17L;
    }

    private static long invites(int index) {
        return index * 5L % 7L;
    }

    /**
     * One generated account with all ranked values.
     *
     * @param account  normalized account key
     * @param zombies  zombie kill score
     * @param kills    player kill score
     * @param deaths   death score
     * @param playtime stored playtime in seconds
     * @param invites  successful referral invites
     */
    private record Row(String account, long zombies, long kills, long deaths, long playtime, long invites) {
    }
}
