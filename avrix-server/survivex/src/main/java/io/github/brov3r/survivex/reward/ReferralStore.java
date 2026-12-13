package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.player.Accounts;

import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;

/**
 * Persists referral codes, invitation links and claim reservations in SQLite.
 * <p>
 * The store owns two tables. {@code referral_codes} keeps one unique, persistent code per
 * normalized account together with the number of successful invitations. {@code referral_links}
 * keeps at most one invitation per invited account and stores a reservation token for each side,
 * so both parties can separately claim their reward exactly once. A token also guards releases:
 * only the reservation that is still stored can be cleared, which makes repeated or stale
 * releases harmless.
 */
final class ReferralStore {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private static final int MAX_CODE_ATTEMPTS = 16;

    private static final String CREATE_CODES = "CREATE TABLE IF NOT EXISTS referral_codes("
            + "account TEXT PRIMARY KEY NOT NULL,"
            + "code TEXT NOT NULL UNIQUE,"
            + "invites INTEGER NOT NULL DEFAULT 0)";
    private static final String CREATE_TOP_INDEX = "CREATE INDEX IF NOT EXISTS referral_top_idx "
            + "ON referral_codes(invites DESC, account ASC)";
    private static final String CREATE_LINKS = "CREATE TABLE IF NOT EXISTS referral_links("
            + "invitee TEXT PRIMARY KEY NOT NULL,"
            + "inviter TEXT NOT NULL,"
            + "bound_at INTEGER NOT NULL,"
            + "invitee_claim TEXT,"
            + "inviter_claim TEXT)";
    private static final String CREATE_INVITER_INDEX = "CREATE INDEX IF NOT EXISTS referral_inviter_idx "
            + "ON referral_links(inviter, inviter_claim, bound_at, invitee)";
    private static final String CREATE_LIST_INDEX = "CREATE INDEX IF NOT EXISTS referral_list_idx "
            + "ON referral_links(inviter, bound_at, invitee)";
    private static final String INSERT_CODE = "INSERT INTO referral_codes(account, code, invites) "
            + "VALUES(?, ?, 0) ON CONFLICT DO NOTHING";
    private static final String SELECT_PROFILE = "SELECT code, invites FROM referral_codes WHERE account = ?";
    private static final String SELECT_INVITES = "SELECT invites FROM referral_codes WHERE account = ?";
    private static final String SELECT_CODE_OWNER = "SELECT account FROM referral_codes WHERE code = ?";
    private static final String INCREMENT_INVITES =
            "UPDATE referral_codes SET invites = invites + 1 WHERE account = ?";
    private static final String INSERT_LINK =
            "INSERT INTO referral_links(invitee, inviter, bound_at) VALUES(?, ?, ?)";
    private static final String SELECT_LINK = "SELECT 1 FROM referral_links WHERE invitee = ?";
    private static final String SELECT_CYCLE = "WITH RECURSIVE chain(account) AS ("
            + "SELECT ? UNION SELECT l.inviter FROM referral_links l JOIN chain c ON l.invitee = c.account)"
            + " SELECT 1 FROM chain WHERE account = ? LIMIT 1";
    static final String SELECT_PENDING = "SELECT invitee, inviter FROM referral_links "
            + "WHERE (invitee = ? AND invitee_claim IS NULL) OR (inviter = ? AND inviter_claim IS NULL) "
            + "ORDER BY bound_at ASC, invitee ASC";
    private static final String RESERVE_INVITEE_CLAIM =
            "UPDATE referral_links SET invitee_claim = ? WHERE invitee = ? AND invitee_claim IS NULL";
    private static final String RESERVE_INVITER_CLAIM =
            "UPDATE referral_links SET inviter_claim = ? WHERE invitee = ? AND inviter = ? "
                    + "AND inviter_claim IS NULL";
    private static final String RELEASE_INVITEE_CLAIM =
            "UPDATE referral_links SET invitee_claim = NULL WHERE invitee = ? AND invitee_claim = ?";
    private static final String RELEASE_INVITER_CLAIM =
            "UPDATE referral_links SET inviter_claim = NULL WHERE invitee = ? AND inviter_claim = ?";
    private static final String SELECT_SERVER_PLAYERS =
            "SELECT COUNT(*) FROM referral_codes";
    private static final String SELECT_SERVER_INVITATIONS =
            "SELECT COALESCE(SUM(invites), 0) FROM referral_codes";
    private static final String SELECT_INVITEE_CLAIMS = "SELECT COUNT(*) FROM referral_links "
            + "WHERE invitee_claim IS NOT NULL";
    private static final String SELECT_INVITER_CLAIMS = "SELECT COUNT(*) FROM referral_links "
            + "WHERE inviter_claim IS NOT NULL";
    private static final String SELECT_TOP_INVITERS = "SELECT account, invites FROM referral_codes "
            + "WHERE invites > 0 ORDER BY invites DESC, account ASC LIMIT ?";
    private static final String SELECT_PLAYER_STATS = "SELECT "
            + "COALESCE((SELECT invites FROM referral_codes WHERE account = ?), 0), "
            + "(SELECT COUNT(*) FROM referral_links WHERE invitee = ? AND invitee_claim IS NOT NULL) + "
            + "(SELECT COUNT(*) FROM referral_links WHERE inviter = ? AND inviter_claim IS NOT NULL)";
    private static final String SELECT_INVITEES = "SELECT invitee, invitee_claim IS NOT NULL, "
            + "inviter_claim IS NOT NULL FROM referral_links "
            + "WHERE inviter = ? ORDER BY bound_at ASC, invitee ASC LIMIT ? OFFSET ?";
    private static final String SELECT_INVITER =
            "SELECT inviter, invitee_claim IS NOT NULL FROM referral_links WHERE invitee = ?";

    private final SqliteDatabase database;

    /**
     * Creates the store and ensures its schema exists.
     *
     * @param database open database that owns the referral tables
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if the schema cannot be created
     */
    ReferralStore(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        database.execute(CREATE_CODES);
        database.execute(CREATE_TOP_INDEX);
        database.execute(CREATE_LINKS);
        database.execute(CREATE_INVITER_INDEX);
        database.execute(CREATE_LIST_INDEX);
    }

    /**
     * Returns the persistent code of an account together with its invitation count.
     * <p>
     * A code is generated on first use and never changes afterwards.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @return immutable code and invitation count snapshot
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Profile profile(String playerName) {
        String account = requireAccount(playerName);
        Profile existing = loadProfile(account);
        if (existing != null) {
            return existing;
        }
        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            String code = randomCode();
            if (database.execute(INSERT_CODE, account, code) > 0) {
                return new Profile(code, 0);
            }
            Profile stored = loadProfile(account);
            if (stored != null) {
                return stored;
            }
        }
        throw new IllegalStateException("Could not allocate a unique referral code for " + account);
    }

    /**
     * Returns how many accounts successfully linked this player as their inviter.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @return number of stored invitations, or zero when the account has no code yet
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    int invites(String playerName) {
        String account = requireAccount(playerName);
        return database.queryValue(SELECT_INVITES, Integer.class, account).orElse(0);
    }

    /**
     * Links an invited account to the owner of the given code when every rule allows it.
     * <p>
     * The inviter only has to be stored in the database, so an offline player can be linked.
     * The link is written together with the invitation counter in one transaction. Self links,
     * repeated links and links that would close a chain of invitations are rejected.
     *
     * @param playerName      invited player username; normalized with {@link Accounts#key(String)}
     * @param rawCode         referral code as typed by the player; surrounding spaces and ASCII
     *                        case are ignored
     * @param playtimeSeconds current total playtime of the invited account
     * @param bindSeconds     playtime window in seconds during which linking is allowed
     * @return outcome of the attempt and the normalized inviter account for a stored link
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    BindResult bind(String playerName, String rawCode, long playtimeSeconds, long bindSeconds) {
        String invitee = requireAccount(playerName);
        String code = normalizeCode(rawCode);
        return database.inTransaction(session -> {
            if (session.exists(SELECT_LINK, invitee)) {
                return new BindResult(BindStatus.ALREADY_LINKED, null);
            }
            if (Math.max(0L, playtimeSeconds) >= bindSeconds) {
                return new BindResult(BindStatus.TOO_LATE, null);
            }
            if (code == null) {
                return new BindResult(BindStatus.UNKNOWN_CODE, null);
            }
            String inviter = session.queryValue(SELECT_CODE_OWNER, String.class, code).orElse(null);
            if (inviter == null) {
                return new BindResult(BindStatus.UNKNOWN_CODE, null);
            }
            if (inviter.equals(invitee)) {
                return new BindResult(BindStatus.SELF, null);
            }
            if (session.exists(SELECT_CYCLE, inviter, invitee)) {
                return new BindResult(BindStatus.CYCLE, null);
            }
            session.execute(INSERT_LINK, invitee, inviter, System.currentTimeMillis());
            session.execute(INCREMENT_INVITES, inviter);
            return new BindResult(BindStatus.BOUND, inviter);
        });
    }

    /**
     * Selects at most one reward that the player may claim now.
     * <p>
     * Only invitations whose respective side was not claimed before are considered. The invited
     * player's total playtime is read through the supplied lookup, which keeps the selection in
     * memory instead of issuing one SQL read per invitation.
     *
     * @param playerName      player username; normalized with {@link Accounts#key(String)}
     * @param rewardSeconds   total playtime the invited account needs before a reward unlocks
     * @param playtimeSeconds lookup returning total playtime for an account name
     * @return the first eligible invitation, or an empty selection with the number of pending sides
     * @throws NullPointerException     if {@code playerName} or {@code playtimeSeconds} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    ClaimSelection claimCandidate(String playerName, long rewardSeconds,
                                  ToLongFunction<String> playtimeSeconds) {
        return claimCandidate(playerName, rewardSeconds, playtimeSeconds, null);
    }

    /**
     * Selects one claim side while skipping an already rejected role.
     * <p>
     * A player can be both the inviter and the invitee of different invitations. When the reward
     * of the first eligible side is unavailable, the caller can exclude that role and ask for the
     * other side instead. At most one candidate of each side is returned.
     *
     * @param playerName      player username; normalized with {@link Accounts#key(String)}
     * @param rewardSeconds   total playtime the invited account needs before a reward unlocks
     * @param playtimeSeconds lookup returning total playtime for an account name
     * @param excluded        role that must not be selected, or {@code null} to allow both sides
     * @return the first eligible invitation of an allowed side, or an empty selection with the
     *         number of pending sides
     * @throws NullPointerException     if {@code playerName} or {@code playtimeSeconds} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    ClaimSelection claimCandidate(String playerName, long rewardSeconds,
                                  ToLongFunction<String> playtimeSeconds, ClaimRole excluded) {
        Objects.requireNonNull(playtimeSeconds, "Playtime lookup cannot be null");
        String account = requireAccount(playerName);
        List<ClaimCandidate> candidates = database.query(SELECT_PENDING,
                row -> candidate(row, account), account, account);
        for (ClaimCandidate candidate : candidates) {
            if (candidate.role() == excluded) {
                continue;
            }
            if (playtimeSeconds.applyAsLong(candidate.invitee()) >= rewardSeconds) {
                return new ClaimSelection(candidate, candidates.size());
            }
        }
        return new ClaimSelection(null, candidates.size());
    }

    /**
     * Reserves one claim side before its reward is delivered.
     * <p>
     * The token is stored atomically and committed before the caller grants anything. A side that
     * already has a token cannot be reserved again.
     *
     * @param candidate  invitation and side to reserve
     * @param playerName claiming player username; normalized with {@link Accounts#key(String)}
     * @return reservation token, or {@code null} when the side is already reserved or stale
     * @throws NullPointerException     if {@code candidate} or {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank or does not own the side
     */
    String reserve(ClaimCandidate candidate, String playerName) {
        Objects.requireNonNull(candidate, "Claim candidate cannot be null");
        String account = requireAccount(playerName);
        requireOwner(candidate, account);
        String token = UUID.randomUUID().toString();
        int updated;
        if (candidate.role() == ClaimRole.INVITEE) {
            updated = database.execute(RESERVE_INVITEE_CLAIM, token, candidate.invitee());
        } else {
            updated = database.execute(RESERVE_INVITER_CLAIM, token,
                    candidate.invitee(), candidate.inviter());
        }
        return updated == 1 ? token : null;
    }

    /**
     * Clears a reservation after delivery confirmed that nothing was granted.
     * <p>
     * The update only matches the exact token stored by {@link #reserve(ClaimCandidate, String)},
     * so a repeated, superseded or stale release never affects a newer reservation.
     *
     * @param candidate invitation and side whose reservation is released
     * @param token     reservation token returned by the matching reservation
     */
    void release(ClaimCandidate candidate, String token) {
        if (candidate == null || token == null) {
            return;
        }
        if (candidate.role() == ClaimRole.INVITEE) {
            database.execute(RELEASE_INVITEE_CLAIM, candidate.invitee(), token);
        } else {
            database.execute(RELEASE_INVITER_CLAIM, candidate.invitee(), token);
        }
    }

    /**
     * Returns server-wide referral totals.
     *
     * @return aggregated code, invitation and claim counters
     */
    ServerStats stats() {
        return new ServerStats(scalar(SELECT_SERVER_PLAYERS), scalar(SELECT_SERVER_INVITATIONS),
                scalar(SELECT_INVITEE_CLAIMS), scalar(SELECT_INVITER_CLAIMS));
    }

    /**
     * Returns the players with the most successful invitations.
     *
     * @param limit maximum number of entries to return
     * @return inviters ordered by invitation count descending and account ascending
     */
    List<TopInviter> topInviters(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return database.query(SELECT_TOP_INVITERS,
                row -> new TopInviter(row.getString(1), row.getInt(2)), limit);
    }

    /**
     * Returns the invitation and reward counters of one player.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @return number of invitations sent and rewards claimed on either side
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    PlayerStats playerStats(String playerName) {
        String account = requireAccount(playerName);
        return database.queryOne(SELECT_PLAYER_STATS,
                row -> new PlayerStats(row.getInt(1), row.getLong(2)), account, account, account)
                .orElse(new PlayerStats(0, 0L));
    }

    /**
     * Returns one page of accounts that linked the player as their inviter.
     * <p>
     * The invitation counter of the player's code supplies the total, so the page never loads every
     * invitation. The ordering by binding time and account is stable, which keeps pages from
     * overlapping when several invitations share a timestamp.
     *
     * @param playerName inviter username; normalized with {@link Accounts#key(String)}
     * @param limit      maximum number of entries to return, non-positive values return no entries
     * @param offset     number of entries to skip, negative values are treated as zero
     * @return one page of invited accounts together with the total number of invitations
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    InviteePage invitees(String playerName, int limit, int offset) {
        String account = requireAccount(playerName);
        int total = database.queryValue(SELECT_INVITES, Integer.class, account).orElse(0);
        if (limit <= 0) {
            return new InviteePage(List.of(), total);
        }
        List<Invitee> entries = database.query(SELECT_INVITEES,
                row -> new Invitee(row.getString(1), row.getInt(2) != 0, row.getInt(3) != 0),
                account, limit, Math.max(0, offset));
        return new InviteePage(entries, total);
    }

    /**
     * Returns the inviter of an invited account and whether its reward side was claimed.
     *
     * @param playerName invited player username; normalized with {@link Accounts#key(String)}
     * @return stored inviter, or empty when the account was never invited
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Optional<InviterInfo> inviter(String playerName) {
        String account = requireAccount(playerName);
        return database.queryOne(SELECT_INVITER,
                row -> new InviterInfo(row.getString(1), row.getInt(2) != 0), account);
    }

    private Profile loadProfile(String account) {
        return database.queryOne(SELECT_PROFILE,
                row -> new Profile(row.getString(1), row.getInt(2)), account).orElse(null);
    }

    private long scalar(String sql) {
        return database.queryValue(sql, Long.class).orElse(0L);
    }

    private static ClaimCandidate candidate(ResultSet row, String account) throws SQLException {
        String invitee = row.getString("invitee");
        String inviter = row.getString("inviter");
        ClaimRole role = account.equals(invitee) ? ClaimRole.INVITEE : ClaimRole.INVITER;
        return new ClaimCandidate(invitee, inviter, role);
    }

    private static void requireOwner(ClaimCandidate candidate, String account) {
        String owner = candidate.role() == ClaimRole.INVITEE ? candidate.invitee() : candidate.inviter();
        if (!account.equals(owner)) {
            throw new IllegalArgumentException("Player does not own the selected claim side");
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

    private static String normalizeCode(String rawCode) {
        if (rawCode == null) {
            return null;
        }
        String code = rawCode.strip().toUpperCase(Locale.ROOT);
        return code.isEmpty() ? null : code;
    }

    private static String randomCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int index = 0; index < CODE_LENGTH; index++) {
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    /**
     * Persistent referral code with its invitation count.
     *
     * @param code    unique code assigned to the account
     * @param invites number of players who linked this account as their inviter
     */
    record Profile(String code, int invites) {
    }

    /**
     * One unclaimed side of a stored invitation.
     *
     * @param invitee normalized account of the invited player
     * @param inviter normalized account of the inviting player
     * @param role    side of this invitation owned by the querying account
     */
    record ClaimCandidate(String invitee, String inviter, ClaimRole role) {
    }

    /**
     * Result of selecting a claim, including whether any reward is pending at all.
     *
     * @param candidate eligible invitation that may be reserved, or {@code null} when none is ready
     * @param pending   total number of unclaimed invitation sides owned by the player
     */
    record ClaimSelection(ClaimCandidate candidate, int pending) {
    }

    /**
     * Result of an accepted or rejected invitation link.
     *
     * @param status  outcome of the attempt
     * @param inviter normalized inviter account, or {@code null} when no link was stored
     */
    record BindResult(BindStatus status, String inviter) {
    }

    /**
     * Server-wide referral counters.
     *
     * @param players         number of accounts that own a referral code
     * @param invitations     total number of stored invitation links
     * @param inviteeClaimed  invited-side rewards that were claimed
     * @param inviterClaimed  inviter-side rewards that were claimed
     */
    record ServerStats(long players, long invitations, long inviteeClaimed, long inviterClaimed) {
    }

    /**
     * Counters of one player.
     *
     * @param invitations invitations sent through the player's code
     * @param rewards     rewards claimed on either side of the player's invitations
     */
    record PlayerStats(int invitations, long rewards) {
    }

    /**
     * Entry of the most successful inviters list.
     *
     * @param account normalized player account
     * @param invites number of successful invitations
     */
    record TopInviter(String account, int invites) {
    }

    /**
     * One page of accounts invited by a player.
     *
     * @param entries invited accounts of this page in stable order
     * @param total   total number of accounts invited by the player
     */
    record InviteePage(List<Invitee> entries, int total) {
    }

    /**
     * One invited account with its reward claim state.
     *
     * @param invitee        normalized account of the invited player
     * @param inviteeClaimed whether the invited player's reward side was claimed
     * @param inviterClaimed whether the inviter's reward side was claimed
     */
    record Invitee(String invitee, boolean inviteeClaimed, boolean inviterClaimed) {
    }

    /**
     * Inviter of one invited account.
     *
     * @param inviter        normalized account of the inviting player
     * @param inviteeClaimed whether the invited player's reward side was claimed
     */
    record InviterInfo(String inviter, boolean inviteeClaimed) {
    }

    /**
     * Side of an invitation that can be claimed.
     */
    enum ClaimRole {
        /** Reward granted to the invited player. */
        INVITEE,
        /** Reward granted to the player who owns the code. */
        INVITER
    }

    /**
     * Outcome of an attempted invitation link.
     */
    enum BindStatus {
        /** The invitation was stored and counted. */
        BOUND,
        /** No stored code matches the value typed by the player. */
        UNKNOWN_CODE,
        /** The player tried to use their own code. */
        SELF,
        /** The player already linked an inviter. */
        ALREADY_LINKED,
        /** The playtime window for linking has already passed. */
        TOO_LATE,
        /** The link would close a chain of invitations. */
        CYCLE
    }
}
