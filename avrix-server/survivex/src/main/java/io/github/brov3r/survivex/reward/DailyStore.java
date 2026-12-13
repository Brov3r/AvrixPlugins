package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntPredicate;

/**
 * Persists daily reward streaks in SQLite and reserves one claim per local date.
 * <p>
 * A claim is written before its reward is delivered, so two concurrent requests cannot both pass
 * the eligibility check. The previous date and streak are kept next to the reservation token;
 * only the caller that owns the token can clear or roll the reservation back. A reservation is
 * rolled back only when the reward reports that nothing was delivered, which keeps a lost response
 * or a clock reversal from granting the same day twice.
 */
final class DailyStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(DailyStore.class);

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS daily_streaks("
            + "account TEXT PRIMARY KEY NOT NULL,"
            + "last_date TEXT,"
            + "streak INTEGER NOT NULL DEFAULT 0,"
            + "token TEXT,"
            + "previous_date TEXT,"
            + "previous_streak INTEGER NOT NULL DEFAULT 0)";
    private static final String SELECT_STATE = "SELECT last_date, streak, token FROM daily_streaks "
            + "WHERE account = ?";
    private static final String INSERT_STATE = "INSERT INTO daily_streaks("
            + "account, last_date, streak, token, previous_date, previous_streak) "
            + "VALUES(?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_STATE = "UPDATE daily_streaks SET last_date = ?, streak = ?, "
            + "token = ?, previous_date = ?, previous_streak = ? WHERE account = ?";
    private static final String CONFIRM_STATE = "UPDATE daily_streaks SET token = NULL, "
            + "previous_date = NULL, previous_streak = 0 WHERE account = ? AND token = ?";
    private static final String RELEASE_STATE = "UPDATE daily_streaks SET "
            + "last_date = previous_date, streak = previous_streak, token = NULL, "
            + "previous_date = NULL, previous_streak = 0 WHERE account = ? AND token = ?";

    private final SqliteDatabase database;

    /**
     * Creates the store and ensures its streak table exists.
     *
     * @param database open database that owns the daily streak table
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if the table cannot be created
     */
    DailyStore(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        database.execute(CREATE_TABLE);
    }

    /**
     * Returns the persisted streak state of one account without changing it.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @return stored date, streak and reservation flag; an absent account has no date and streak
     *         {@code 0}
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    State state(String playerName) {
        String account = requireAccount(playerName);
        return stateOf(load(account));
    }

    /**
     * Reads the persisted streak state once and derives the claim preview from the same row.
     * <p>
     * The returned state and preview are always consistent with each other. The preview remains
     * advisory because a concurrent claim can still change the outcome before
     * {@link #reserve(String, LocalDate, int, IntPredicate)} runs.
     *
     * @param playerName  player username; normalized with {@link Accounts#key(String)}
     * @param today       local date of the claim
     * @param cycleLength number of streak days before the sequence restarts, at least {@code 1}
     * @param hasReward   predicate that reports whether a streak day has a configured reward
     * @return stored state together with the claim that the same row allows
     * @throws NullPointerException     if {@code today}, {@code hasReward} or {@code playerName}
     *                                  is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Snapshot snapshot(String playerName, LocalDate today, int cycleLength, IntPredicate hasReward) {
        Objects.requireNonNull(today, "Claim date cannot be null");
        Objects.requireNonNull(hasReward, "Reward predicate cannot be null");
        String account = requireAccount(playerName);
        Stored stored = load(account);
        return new Snapshot(stateOf(stored), evaluate(stored, today, cycleLength, hasReward));
    }

    /**
     * Evaluates the claim that the account would be allowed to make on the given date.
     * <p>
     * The preview does not write anything and may be used to preflight a reward. A concurrent
     * claim can still change the outcome, so {@link #reserve(String, LocalDate, int, IntPredicate)}
     * repeats the same evaluation inside its transaction.
     *
     * @param playerName  player username; normalized with {@link Accounts#key(String)}
     * @param today       local date of the claim
     * @param cycleLength number of streak days before the sequence restarts, at least {@code 1}
     * @param hasReward   predicate that reports whether a streak day has a configured reward
     * @return claim status and the day that would be claimed
     * @throws NullPointerException     if {@code today}, {@code hasReward} or {@code playerName}
     *                                  is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Claim preview(String playerName, LocalDate today, int cycleLength, IntPredicate hasReward) {
        Objects.requireNonNull(today, "Claim date cannot be null");
        Objects.requireNonNull(hasReward, "Reward predicate cannot be null");
        String account = requireAccount(playerName);
        return evaluate(load(account), today, cycleLength, hasReward);
    }

    /**
     * Atomically reserves one daily claim when the account did not claim today yet.
     * <p>
     * A consecutive claim advances the streak, a missed date restarts it at day one, and a date
     * older than the stored claim is rejected instead of resetting the streak. The new state is
     * stored together with a reservation token before this method returns; the caller must later
     * call {@link #confirm(String, Claim)} or {@link #release(String, Claim)}.
     *
     * @param playerName  player username; normalized with {@link Accounts#key(String)}
     * @param today       local date of the claim
     * @param cycleLength number of streak days before the sequence restarts, at least {@code 1}
     * @param hasReward   predicate that reports whether a streak day has a configured reward
     * @return granted claim with its token, or a denied status without a token
     * @throws NullPointerException     if {@code today}, {@code hasReward} or {@code playerName}
     *                                  is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Claim reserve(String playerName, LocalDate today, int cycleLength, IntPredicate hasReward) {
        Objects.requireNonNull(today, "Claim date cannot be null");
        Objects.requireNonNull(hasReward, "Reward predicate cannot be null");
        String account = requireAccount(playerName);
        return database.inTransaction(session -> {
            Stored stored = session.queryOne(SELECT_STATE, DailyStore::stored, account).orElse(null);
            Claim evaluated = evaluate(stored, today, cycleLength, hasReward);
            if (!evaluated.granted()) {
                return evaluated;
            }

            String token = UUID.randomUUID().toString();
            String previousDate = stored == null ? null : stored.lastDate();
            int previousStreak = stored == null ? 0 : stored.streak();
            if (stored == null) {
                session.execute(INSERT_STATE, account, today.toString(), evaluated.day(), token,
                        previousDate, previousStreak);
            } else {
                session.execute(UPDATE_STATE, today.toString(), evaluated.day(), token,
                        previousDate, previousStreak, account);
            }
            return new Claim(Status.GRANTED, evaluated.day(), token);
        });
    }

    /**
     * Confirms a delivered claim and discards its rollback data.
     * <p>
     * The update matches only the exact reservation token, so a stale or repeated confirmation
     * cannot alter a newer claim. A success or an uncertain delivery must be confirmed; only a
     * result that delivered nothing may be released.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param claim      claim returned by {@link #reserve(String, LocalDate, int, IntPredicate)}
     * @return {@code true} when the stored reservation token matched this claim and was cleared;
     *         {@code false} when the claim is missing, already confirmed or superseded by a newer one
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    boolean confirm(String playerName, Claim claim) {
        String account = requireAccount(playerName);
        if (claim == null || !claim.granted() || claim.token() == null) {
            return false;
        }
        return database.execute(CONFIRM_STATE, account, claim.token()) == 1;
    }

    /**
     * Rolls back a reservation whose reward reported that nothing was delivered.
     * <p>
     * The update matches only the exact reservation token and restores the date and streak that
     * were stored before the reservation. A repeated, superseded or stale release is harmless.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param claim      claim returned by {@link #reserve(String, LocalDate, int, IntPredicate)}
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    void release(String playerName, Claim claim) {
        String account = requireAccount(playerName);
        if (claim == null || !claim.granted() || claim.token() == null) {
            return;
        }
        database.execute(RELEASE_STATE, account, claim.token());
    }

    private Stored load(String account) {
        return database.queryOne(SELECT_STATE, DailyStore::stored, account).orElse(null);
    }

    private static State stateOf(Stored stored) {
        if (stored == null) {
            return new State(null, 0, false);
        }
        return new State(stored.lastDate(), stored.streak(), stored.token() != null);
    }

    private static Stored stored(ResultSet row) throws SQLException {
        return new Stored(row.getString(1), row.getInt(2), row.getString(3));
    }

    private static Claim evaluate(Stored stored, LocalDate today, int cycleLength,
                                  IntPredicate hasReward) {
        int cycle = Math.max(1, cycleLength);
        LocalDate last = stored == null ? null : parseDate(stored.lastDate());
        int streak = stored == null ? 0 : stored.streak();
        if (last != null && last.isAfter(today)) {
            return new Claim(Status.CLOCK_REVERSED, Math.max(0, streak), null);
        }
        if (last != null && last.equals(today)) {
            return new Claim(Status.ALREADY_CLAIMED, Math.max(0, streak), null);
        }

        int day = 1;
        if (last != null && last.equals(today.minusDays(1)) && streak >= 1 && streak < cycle) {
            day = streak + 1;
        }
        if (!hasReward.test(day) && !hasReward.test(1)) {
            return new Claim(Status.NO_REWARD, day, null);
        }
        return new Claim(Status.GRANTED, day, null);
    }

    private static LocalDate parseDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            LOGGER.warn("Ignoring invalid stored daily claim date '{}'", value, ex);
            return null;
        }
    }

    private static String requireAccount(String playerName) {
        Objects.requireNonNull(playerName, "Player name cannot be null");
        String account = Accounts.key(playerName);
        if (account == null) {
            throw new IllegalArgumentException("Player name cannot be blank");
        }
        return account;
    }

    /**
     * Persisted streak row read from the database.
     *
     * @param lastDate ISO date of the last stored claim, or {@code null} when none exists
     * @param streak   streak day of the last stored claim, or {@code 0} when none exists
     * @param token    reservation token of an unconfirmed claim, or {@code null}
     */
    private record Stored(String lastDate, int streak, String token) {
    }

    /**
     * Result of a previewed or reserved daily claim.
     *
     * @param status outcome of the attempt
     * @param day    streak day that was claimed or would be claimed; the stored streak for an
     *               already claimed or clock-reversed result
     * @param token  reservation token, or {@code null} for a preview or a denied claim
     */
    record Claim(Status status, int day, String token) {

        /**
         * Reports whether this claim may deliver a reward.
         *
         * @return {@code true} only when the status is {@link Status#GRANTED}
         */
        boolean granted() {
            return status == Status.GRANTED;
        }
    }

    /**
     * Snapshot of the stored streak state of one account.
     *
     * @param lastDate ISO date of the last stored claim, or {@code null} when none exists
     * @param streak   streak day of the last stored claim, or {@code 0} when none exists
     * @param reserved whether a claim is stored but not confirmed yet
     */
    record State(String lastDate, int streak, boolean reserved) {
    }

    /**
     * Persisted streak state together with a preview derived from the same database row.
     *
     * @param state   stored date, streak and reservation flag
     * @param preview claim that the stored row allows on the evaluated date
     */
    record Snapshot(State state, Claim preview) {
    }

    /**
     * Outcome of a daily claim attempt.
     */
    enum Status {
        /** The claim was reserved and a reward may be delivered. */
        GRANTED,
        /** The account already claimed its reward for this local date. */
        ALREADY_CLAIMED,
        /** The stored claim is newer than the requested date because the clock moved backwards. */
        CLOCK_REVERSED,
        /** No reward is configured for the evaluated day or for the day one fallback. */
        NO_REWARD
    }
}
