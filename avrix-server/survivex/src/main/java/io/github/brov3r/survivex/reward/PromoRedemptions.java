package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.player.Accounts;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Persists promotional code usage in SQLite and reserves redemptions atomically.
 * <p>
 * Counters live in {@code promo_codes(code, uses)} and {@code promo_accounts(code, account, uses)}
 * so limit checks never scan the redemption log. Every granted reservation inserts one unique
 * {@code promo_redemptions} row with the redeeming account and time; a reservation is released only
 * after the reward reports that nothing was delivered. The {@code promo_disabled(code)} table
 * permanently blocks codes disabled by staff without touching their counters or history.
 */
final class PromoRedemptions {

    private static final String CREATE_CODES = "CREATE TABLE IF NOT EXISTS promo_codes("
            + "code TEXT PRIMARY KEY,"
            + "uses INTEGER NOT NULL)";
    private static final String CREATE_ACCOUNTS = "CREATE TABLE IF NOT EXISTS promo_accounts("
            + "code TEXT NOT NULL,"
            + "account TEXT NOT NULL,"
            + "uses INTEGER NOT NULL,"
            + "PRIMARY KEY(code, account))";
    private static final String CREATE_REDEMPTIONS = "CREATE TABLE IF NOT EXISTS promo_redemptions("
            + "id TEXT PRIMARY KEY,"
            + "code TEXT NOT NULL,"
            + "account TEXT NOT NULL,"
            + "reserved_at INTEGER NOT NULL)";
    private static final String CREATE_REDEMPTIONS_INDEX =
            "CREATE INDEX IF NOT EXISTS promo_redemptions_code_account"
                    + " ON promo_redemptions(code, account)";
    private static final String CREATE_HISTORY_INDEX =
            "CREATE INDEX IF NOT EXISTS promo_redemptions_code_time"
                    + " ON promo_redemptions(code, reserved_at DESC, id DESC)";
    private static final String CREATE_DISABLED = "CREATE TABLE IF NOT EXISTS promo_disabled("
            + "code TEXT PRIMARY KEY NOT NULL,"
            + "disabled_at INTEGER NOT NULL)";
    private static final String SELECT_COUNTERS = "SELECT"
            + " EXISTS(SELECT 1 FROM promo_disabled WHERE code = ?),"
            + " COALESCE((SELECT uses FROM promo_codes WHERE code = ?), 0),"
            + " COALESCE((SELECT uses FROM promo_accounts WHERE code = ? AND account = ?), 0)";
    private static final String UPSERT_CODE =
            "INSERT INTO promo_codes(code, uses) VALUES(?, 1)"
                    + " ON CONFLICT(code) DO UPDATE SET uses = uses + 1";
    private static final String UPSERT_ACCOUNT =
            "INSERT INTO promo_accounts(code, account, uses) VALUES(?, ?, 1)"
                    + " ON CONFLICT(code, account) DO UPDATE SET uses = uses + 1";
    private static final String DECREMENT_CODE =
            "UPDATE promo_codes SET uses = uses - 1 WHERE code = ? AND uses > 0";
    private static final String DECREMENT_ACCOUNT =
            "UPDATE promo_accounts SET uses = uses - 1 WHERE code = ? AND account = ? AND uses > 0";
    private static final String INSERT_REDEMPTION =
            "INSERT INTO promo_redemptions(id, code, account, reserved_at) VALUES(?, ?, ?, ?)";
    private static final String DELETE_REDEMPTION =
            "DELETE FROM promo_redemptions WHERE id = ? AND code = ? AND account = ?";
    private static final String INSERT_DISABLED =
            "INSERT INTO promo_disabled(code, disabled_at) VALUES(?, ?) ON CONFLICT DO NOTHING";
    private static final String SELECT_DISABLED = "SELECT 1 FROM promo_disabled WHERE code = ?";
    private static final String SELECT_STATS = "SELECT"
            + " COALESCE((SELECT uses FROM promo_codes WHERE code = ?), 0),"
            + " (SELECT COUNT(*) FROM promo_accounts WHERE code = ? AND uses > 0),"
            + " (SELECT COUNT(*) FROM promo_redemptions WHERE code = ?),"
            + " (SELECT MAX(reserved_at) FROM promo_redemptions WHERE code = ?)";
    private static final String SELECT_HISTORY = "SELECT account, reserved_at"
            + " FROM promo_redemptions WHERE code = ?"
            + " ORDER BY reserved_at DESC, id DESC LIMIT ? OFFSET ?";
    private static final String SELECT_USAGE_PREFIX = "WITH requested(code) AS (VALUES ";
    private static final String SELECT_USAGE_SUFFIX = ")"
            + " SELECT requested.code, COALESCE(c.uses, 0), d.code IS NOT NULL"
            + " FROM requested"
            + " LEFT JOIN promo_codes c ON c.code = requested.code"
            + " LEFT JOIN promo_disabled d ON d.code = requested.code";

    private final SqliteDatabase database;

    /**
     * Creates a redemption store and ensures its tables and indexes exist.
     *
     * @param database open database that owns the promotional code tables
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if the schema cannot be created
     */
    PromoRedemptions(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        database.execute(CREATE_CODES);
        database.execute(CREATE_ACCOUNTS);
        database.execute(CREATE_REDEMPTIONS);
        database.execute(CREATE_REDEMPTIONS_INDEX);
        database.execute(CREATE_HISTORY_INDEX);
        database.execute(CREATE_DISABLED);
    }

    /**
     * Atomically reserves one redemption when the code is enabled, the availability window allows
     * it and both limits have room.
     * <p>
     * The disabled marker is checked inside the same transaction as the counters, so a code
     * disabled by staff is never consumed even when the live definition map still contains it.
     *
     * @param code       code being redeemed
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param now        redemption time used for the availability window
     * @return reservation outcome; only a {@link Status#GRANTED} result may deliver a reward
     * @throws NullPointerException     if {@code code}, {@code playerName} or {@code now} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Reservation reserve(PromoCode code, String playerName, Instant now) {
        Objects.requireNonNull(code, "Promo code cannot be null");
        Objects.requireNonNull(now, "Redemption time cannot be null");
        String account = normalize(playerName);
        Instant reservedAt = Instant.ofEpochMilli(now.toEpochMilli());
        return database.inTransaction(session -> {
            if (!code.availableAt(now)) {
                return denied(Status.UNAVAILABLE);
            }
            Counters counters = session.queryOne(SELECT_COUNTERS,
                    row -> new Counters(row.getInt(1) != 0, row.getLong(2), row.getLong(3)),
                    code.id(), code.id(), code.id(), account).orElseThrow();
            if (counters.disabled()) {
                return denied(Status.DISABLED);
            }
            long maxUses = code.maxUses();
            if (maxUses > 0 && counters.code() >= maxUses) {
                return denied(Status.LIMIT);
            }
            if (counters.account() >= code.maxUsesPerAccount()) {
                return denied(Status.ACCOUNT_LIMIT);
            }

            session.execute(UPSERT_CODE, code.id());
            session.execute(UPSERT_ACCOUNT, code.id(), account);
            String redemptionId = UUID.randomUUID().toString();
            session.execute(INSERT_REDEMPTION, redemptionId, code.id(), account,
                    reservedAt.toEpochMilli());
            return new Reservation(Status.GRANTED, redemptionId);
        });
    }

    /**
     * Releases a reservation whose reward reported that nothing was delivered.
     * <p>
     * The release deletes exactly the stored redemption row and decrements both counters only when
     * that row still exists, so repeated releases and uncertain deliveries can never refund twice.
     *
     * @param code        code whose reservation is released
     * @param playerName  player username; normalized with {@link Accounts#key(String)}
     * @param reservation reservation returned by {@link #reserve(PromoCode, String, Instant)}
     * @throws NullPointerException     if {@code code}, {@code playerName} or {@code reservation}
     *                                  is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    void release(PromoCode code, String playerName, Reservation reservation) {
        Objects.requireNonNull(code, "Promo code cannot be null");
        Objects.requireNonNull(reservation, "Reservation cannot be null");
        if (!reservation.granted()) {
            return;
        }
        String account = normalize(playerName);
        database.inTransaction(session -> {
            int removed = session.execute(DELETE_REDEMPTION, reservation.id(), code.id(), account);
            if (removed == 0) {
                return null;
            }
            session.execute(DECREMENT_CODE, code.id());
            session.execute(DECREMENT_ACCOUNT, code.id(), account);
            return null;
        });
    }

    /**
     * Checks whether a promotional code was permanently disabled for this world.
     *
     * @param code promotional code identifier; normalized with {@link PromoCode#canonicalId(String)}
     * @return {@code true} when the code is disabled
     * @throws NullPointerException     if {@code code} is {@code null}
     * @throws IllegalArgumentException if {@code code} is blank
     */
    boolean disabled(String code) {
        return database.exists(SELECT_DISABLED, requireCode(code));
    }

    /**
     * Permanently disables a promotional code for this world.
     * <p>
     * Only the disabled marker is written; counters, successful redemptions and stored world code
     * definitions are kept so the code cannot be reused and its history stays available. Repeated
     * calls are harmless.
     *
     * @param code promotional code identifier; normalized with {@link PromoCode#canonicalId(String)}
     * @param now  moment when the code was disabled
     * @return {@code true} when this call stored the marker, {@code false} when it was already disabled
     * @throws NullPointerException     if {@code code} or {@code now} is {@code null}
     * @throws IllegalArgumentException if {@code code} is blank
     */
    boolean disable(String code, Instant now) {
        Objects.requireNonNull(now, "Disable time cannot be null");
        return database.execute(INSERT_DISABLED, requireCode(code), now.toEpochMilli()) > 0;
    }

    /**
     * Returns the persisted counters of one promotional code.
     * <p>
     * The counters survive disabling and restarts because disabling never deletes the counter
     * rows. The result is zeroed when the code has no persisted usage.
     *
     * @param code promotional code identifier; normalized with {@link PromoCode#canonicalId(String)}
     * @return immutable snapshot of the global uses, distinct accounts, logged redemptions and the
     *         latest successful redemption time
     * @throws NullPointerException     if {@code code} is {@code null}
     * @throws IllegalArgumentException if {@code code} is blank
     */
    Stats stats(String code) {
        String id = requireCode(code);
        return database.queryOne(SELECT_STATS, row -> {
            long last = row.getLong(4);
            boolean missing = row.wasNull();
            return new Stats(row.getLong(1), row.getLong(2), row.getLong(3),
                    missing ? null : last);
        }, id, id, id, id).orElse(new Stats(0L, 0L, 0L, null));
    }

    /**
     * Returns one bounded page of successful redemptions for a promotional code.
     * <p>
     * Entries are ordered by redemption time descending, so the newest successful redemption is
     * first. The query uses the {@code promo_redemptions_code_time} index and never scans the whole
     * log for the requested code.
     *
     * @param code   promotional code identifier; normalized with {@link PromoCode#canonicalId(String)}
     * @param limit  maximum number of entries to return, must be positive
     * @param offset number of newest entries to skip, negative values are treated as zero
     * @return persisted counters together with the requested page
     * @throws NullPointerException     if {@code code} is {@code null}
     * @throws IllegalArgumentException if {@code code} is blank or {@code limit} is not positive
     */
    History history(String code, int limit, int offset) {
        String id = requireCode(code);
        List<Entry> page = entries(id, limit, offset);
        return new History(stats(id), page);
    }

    /**
     * Returns one bounded page of successful redemptions without reading the counters again.
     * <p>
     * This method exists for callers that already read {@link #stats(String)} to compute the page
     * count, so the counters are not queried twice.
     *
     * @param code   promotional code identifier; normalized with {@link PromoCode#canonicalId(String)}
     * @param limit  maximum number of entries to return, must be positive
     * @param offset number of newest entries to skip, negative values are treated as zero
     * @return immutable page of successful redemptions, newest first
     * @throws NullPointerException     if {@code code} is {@code null}
     * @throws IllegalArgumentException if {@code code} is blank or {@code limit} is not positive
     */
    List<Entry> entries(String code, int limit, int offset) {
        if (limit < 1) {
            throw new IllegalArgumentException("History limit must be positive");
        }
        String id = requireCode(code);
        List<Entry> page = database.query(SELECT_HISTORY,
                row -> new Entry(row.getString(1), row.getLong(2)), id, limit, Math.max(0, offset));
        return List.copyOf(page);
    }

    /**
     * Reads the counters and disabled markers of several codes in one bounded query.
     * <p>
     * The codes are supplied through a {@code VALUES} list and joined against the counter and
     * disabled tables, so an administrative page does not issue two reads per code. Missing
     * counters are reported as zero and missing markers as enabled, but rows for codes without
     * stored state are still returned.
     *
     * @param codes promotional code identifiers to read; normalized with
     *              {@link PromoCode#canonicalId(String)}
     * @return canonical code to usage mapping in query order
     * @throws NullPointerException     if {@code codes} or one of its elements is {@code null}
     * @throws IllegalArgumentException if one code is blank
     */
    Map<String, Usage> usages(List<String> codes) {
        Objects.requireNonNull(codes, "Promo codes cannot be null");
        if (codes.isEmpty()) {
            return Map.of();
        }
        List<String> canonical = codes.stream().map(PromoRedemptions::requireCode).toList();
        String placeholders = "(?)" + ", (?)".repeat(canonical.size() - 1);
        String sql = SELECT_USAGE_PREFIX + placeholders + SELECT_USAGE_SUFFIX;
        List<Usage> rows = database.query(sql,
                row -> new Usage(row.getString(1), row.getLong(2), row.getInt(3) != 0),
                canonical.toArray());
        Map<String, Usage> usages = new LinkedHashMap<>();
        for (Usage usage : rows) {
            usages.put(usage.code(), usage);
        }
        return usages;
    }

    private static String requireCode(String code) {
        String canonical = PromoCode.canonicalId(Objects.requireNonNull(code,
                "Promo code cannot be null"));
        if (canonical.isEmpty()) {
            throw new IllegalArgumentException("Promo code cannot be blank");
        }
        return canonical;
    }

    private static Reservation denied(Status status) {
        return new Reservation(status, null);
    }

    /**
     * Use counters and the disabled marker read in one statement before any write.
     *
     * @param disabled whether the code is disabled
     * @param code     global uses recorded for the code, or {@code 0} when no row exists
     * @param account  uses recorded for the account and code, or {@code 0} when no row exists
     */
    private record Counters(boolean disabled, long code, long account) {
    }

    private static String normalize(String playerName) {
        String normalized = Accounts.key(playerName);
        if (normalized == null) {
            throw new IllegalArgumentException("Player name cannot be blank");
        }
        return normalized;
    }

    /**
     * Persisted counters of one promotional code.
     *
     * @param uses           global successful redemptions recorded for the code
     * @param accounts       number of accounts with a positive redemption counter
     * @param entries        number of successful redemption rows kept in the log
     * @param lastReservedAt epoch milliseconds of the latest successful redemption, or {@code null}
     */
    record Stats(long uses, long accounts, long entries, Long lastReservedAt) {
    }

    /**
     * One successful redemption shown in the administrative log.
     *
     * @param account    normalized player account that redeemed the code
     * @param reservedAt epoch milliseconds when the redemption was reserved
     */
    record Entry(String account, long reservedAt) {
    }

    /**
     * Counters and disabled state of one code read for an administrative page.
     *
     * @param code     canonical code identifier
     * @param uses     global successful redemptions, or {@code 0} when no counter exists
     * @param disabled whether the code is disabled
     */
    record Usage(String code, long uses, boolean disabled) {
    }

    /**
     * Persisted counters together with one bounded page of the redemption log.
     *
     * @param stats   counters of the requested code
     * @param entries requested page of successful redemptions, newest first
     */
    record History(Stats stats, List<Entry> entries) {
    }

    /**
     * Result of an attempted atomic reservation.
     */
    enum Status {
        /** The redemption was reserved and may deliver a reward. */
        GRANTED,
        /** The code has reached its global use limit. */
        LIMIT,
        /** The account has reached its per-account use limit. */
        ACCOUNT_LIMIT,
        /** The code is outside its configured availability window. */
        UNAVAILABLE,
        /** The code was permanently disabled by staff. */
        DISABLED
    }

    /**
     * Result of a promotional code reservation attempt.
     *
     * @param status reservation outcome
     * @param id     unique persistent redemption identifier, or {@code null} when denied
     */
    record Reservation(Status status, String id) {

        /**
         * Checks whether the reservation allows reward delivery.
         *
         * @return {@code true} when the redemption was reserved successfully
         */
        boolean granted() {
            return status == Status.GRANTED;
        }
    }
}
