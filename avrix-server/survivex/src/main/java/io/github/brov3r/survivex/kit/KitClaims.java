package io.github.brov3r.survivex.kit;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.player.Accounts;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Persists per-player kit usage in SQLite and reserves claims atomically.
 * <p>
 * Rows live in {@code kit_claims(account, kit, uses, last_claim)} with the normalized
 * player account and canonical kit identifier as the primary key.
 */
final class KitClaims {

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS kit_claims("
            + "account TEXT NOT NULL,"
            + "kit TEXT NOT NULL,"
            + "uses INTEGER NOT NULL,"
            + "last_claim INTEGER,"
            + "PRIMARY KEY(account,kit))";
    private static final String SELECT_CLAIM =
            "SELECT uses, last_claim FROM kit_claims WHERE account = ? AND kit = ?";
    private static final String SELECT_ACCOUNT_CLAIMS =
            "SELECT kit, uses, last_claim FROM kit_claims WHERE account = ?";
    private static final String UPSERT_CLAIM =
            "INSERT OR REPLACE INTO kit_claims(account, kit, uses, last_claim) VALUES(?, ?, ?, ?)";
    private static final String UPDATE_CLAIM =
            "UPDATE kit_claims SET uses = ?, last_claim = ? WHERE account = ? AND kit = ?";
    private static final String UPDATE_CLAIM_WITHOUT_TIME =
            "UPDATE kit_claims SET uses = ?, last_claim = NULL WHERE account = ? AND kit = ?";
    private static final String CLEAR_ACTIVE_DELAY =
            "UPDATE kit_claims SET last_claim = NULL WHERE account = ? AND kit = ? "
                    + "AND last_claim = ? AND uses = ?";
    private static final String DELETE_CLAIM =
            "DELETE FROM kit_claims WHERE account = ? AND kit = ?";

    private final SqliteDatabase database;

    /**
     * Creates a claim store and ensures its table exists.
     *
     * @param database open database that owns the {@code kit_claims} table
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if the table cannot be created
     */
    KitClaims(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        database.execute(CREATE_TABLE);
    }

    /**
     * Returns the recorded usage of one kit by one player.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param kitId      kit identifier; normalized with {@link Kit#canonicalId(String)}
     * @return current usage snapshot
     * @throws NullPointerException     if {@code playerName} or {@code kitId} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} or {@code kitId} is blank
     */
    ClaimState state(String playerName, String kitId) {
        return stateFor(normalize(playerName), canonicalKit(kitId));
    }

    /**
     * Returns one account-wide claim snapshot for efficient list rendering.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @return unmodifiable kit identifier to usage snapshot mapping
     * @throws NullPointerException     if {@code playerName} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Map<String, ClaimState> states(String playerName) {
        String account = normalize(playerName);
        List<Map.Entry<String, ClaimState>> rows = database.query(SELECT_ACCOUNT_CLAIMS,
                row -> Map.entry(row.getString("kit"), readState(row)), account);
        Map<String, ClaimState> snapshot = new HashMap<>(rows.size());
        for (Map.Entry<String, ClaimState> row : rows) {
            snapshot.put(row.getKey(), row.getValue());
        }
        return Map.copyOf(snapshot);
    }

    /**
     * Returns a read-only claim eligibility preview without reserving or writing state.
     *
     * @param kit        kit to inspect
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param now        point in time used for cooldown calculations
     * @return current availability; the use limit takes precedence over the cooldown
     * @throws NullPointerException     if {@code kit}, {@code playerName} or {@code now} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Availability availability(Kit kit, String playerName, Instant now) {
        Objects.requireNonNull(kit, "Kit cannot be null");
        Objects.requireNonNull(now, "Claim time cannot be null");
        String account = normalize(playerName);
        return availability(kit, stateFor(account, kit.id()), now);
    }

    /**
     * Computes availability from an already loaded claim snapshot without a database read.
     *
     * @param kit   kit to inspect
     * @param state recorded usage of the kit
     * @param now   point in time used for cooldown calculations
     * @return current availability; the use limit takes precedence over the cooldown
     * @throws NullPointerException if {@code kit}, {@code state} or {@code now} is {@code null}
     */
    Availability availability(Kit kit, ClaimState state, Instant now) {
        Objects.requireNonNull(kit, "Kit cannot be null");
        Objects.requireNonNull(state, "Claim state cannot be null");
        Objects.requireNonNull(now, "Claim time cannot be null");
        return eligibility(kit, state, now);
    }

    /**
     * Atomically reserves one claim when the cooldown and use limit allow it.
     *
     * @param kit        kit being claimed
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param now        claim time used for cooldown calculations
     * @return reservation outcome; only a {@link Status#CLAIMED} result may issue items
     * @throws NullPointerException     if {@code kit}, {@code playerName} or {@code now} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    Reservation reserve(Kit kit, String playerName, Instant now) {
        Objects.requireNonNull(kit, "Kit cannot be null");
        Objects.requireNonNull(now, "Claim time cannot be null");
        String account = normalize(playerName);
        Instant claimedAt = Instant.ofEpochMilli(now.toEpochMilli());
        return database.inTransaction(session -> {
            ClaimState existing = stateFor(account, kit.id());
            Availability availability = eligibility(kit, existing, now);
            if (availability.status() == AvailabilityStatus.LIMIT) {
                return denied(Status.LIMIT, existing);
            }
            if (availability.status() == AvailabilityStatus.COOLDOWN) {
                return denied(Status.COOLDOWN, existing, availability.retryAfterSeconds());
            }
            int uses = existing.uses() + 1;
            session.execute(UPSERT_CLAIM, account, kit.id(), uses, claimedAt.toEpochMilli());
            return new Reservation(Status.CLAIMED, uses, claimedAt, existing.uses(),
                    existing.lastClaim(), 0);
        });
    }

    /**
     * Restores the state that existed before a reservation when no item was delivered.
     * <p>
     * The rollback is skipped when another claim changed the same player and kit after
     * the reservation, so concurrent or later claims are never lost.
     *
     * @param kit         kit whose reservation is released
     * @param playerName  player username; normalized with {@link Accounts#key(String)}
     * @param reservation reservation returned by {@link #reserve(Kit, String, Instant)}
     * @throws NullPointerException     if {@code kit}, {@code playerName} or {@code reservation} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    void release(Kit kit, String playerName, Reservation reservation) {
        Objects.requireNonNull(kit, "Kit cannot be null");
        Objects.requireNonNull(reservation, "Reservation cannot be null");
        if (!reservation.granted()) {
            return;
        }
        String account = normalize(playerName);
        database.inTransaction(session -> {
            ClaimState existing = stateFor(account, kit.id());
            if (existing.uses() != reservation.uses()
                    || !Objects.equals(existing.lastClaim(), reservation.lastClaim())) {
                return null;
            }
            if (reservation.previousUses() <= 0) {
                session.execute(DELETE_CLAIM, account, kit.id());
            } else if (reservation.previousLastClaim() == null) {
                session.execute(UPDATE_CLAIM_WITHOUT_TIME, reservation.previousUses(), account, kit.id());
            } else {
                session.execute(UPDATE_CLAIM, reservation.previousUses(),
                        reservation.previousLastClaim().toEpochMilli(), account, kit.id());
            }
            return null;
        });
    }

    /**
     * Deletes the recorded usage of one kit for one player.
     * <p>
     * The row is removed completely, so the next claim starts without a cooldown or use count.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param kitId      kit identifier; normalized with {@link Kit#canonicalId(String)}
     * @return number of deleted rows, either {@code 0} or {@code 1}
     * @throws NullPointerException     if {@code playerName} or {@code kitId} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} or {@code kitId} is blank
     */
    int reset(String playerName, String kitId) {
        return database.execute(DELETE_CLAIM, normalize(playerName), canonicalKit(kitId));
    }

    /**
     * Clears only the active claim delays of the given kits for one player.
     * <p>
     * The account-wide claim snapshot is read once and filtered against the supplied effective
     * kits. A row is updated only when the kit is available and its last claim is still inside the
     * current cooldown. Uses are preserved, and the update is guarded by the exact last claim and
     * use count so a concurrent newer claim is never erased.
     *
     * @param playerName player username; normalized with {@link Accounts#key(String)}
     * @param kits       effective kit definitions to inspect, keyed by canonical kit identifier
     * @param now        point in time used to decide whether a cooldown is still active
     * @return number of claim delays that were cleared
     * @throws NullPointerException     if {@code playerName}, {@code kits} or {@code now} is {@code null}
     * @throws IllegalArgumentException if {@code playerName} is blank
     */
    int resetActiveDelays(String playerName, Map<String, Kit> kits, Instant now) {
        Objects.requireNonNull(kits, "Kits cannot be null");
        Objects.requireNonNull(now, "Reset time cannot be null");
        if (kits.isEmpty()) {
            return 0;
        }
        String account = normalize(playerName);
        List<ActiveDelay> active = new ArrayList<>();
        for (Map.Entry<String, ClaimState> entry : states(account).entrySet()) {
            Kit kit = kits.get(entry.getKey());
            ClaimState state = entry.getValue();
            if (kit == null || !kit.availableAt(now) || retryAfterSeconds(kit, state, now) <= 0) {
                continue;
            }
            active.add(new ActiveDelay(entry.getKey(), state.uses(), state.lastClaim().toEpochMilli()));
        }
        if (active.isEmpty()) {
            return 0;
        }
        return database.inTransaction(session -> {
            int cleared = 0;
            for (ActiveDelay delay : active) {
                cleared += session.execute(CLEAR_ACTIVE_DELAY, account, delay.kit(),
                        delay.lastClaim(), delay.uses());
            }
            return cleared;
        });
    }

    private ClaimState stateFor(String account, String kitId) {
        return database.queryOne(SELECT_CLAIM, KitClaims::readState, account, kitId)
                .orElse(new ClaimState(0, null));
    }

    private static ClaimState readState(ResultSet row) throws SQLException {
        int uses = row.getInt("uses");
        long lastClaim = row.getLong("last_claim");
        Instant last = row.wasNull() ? null : Instant.ofEpochMilli(lastClaim);
        return new ClaimState(uses, last);
    }

    private static Availability eligibility(Kit kit, ClaimState existing, Instant now) {
        if (kit.maxUses() > 0 && existing.uses() >= kit.maxUses()) {
            return new Availability(AvailabilityStatus.LIMIT, 0);
        }
        long retryAfter = retryAfterSeconds(kit, existing, now);
        if (retryAfter > 0) {
            return new Availability(AvailabilityStatus.COOLDOWN, retryAfter);
        }
        return new Availability(AvailabilityStatus.READY, 0);
    }

    private static long retryAfterSeconds(Kit kit, ClaimState existing, Instant now) {
        if (kit.cooldownSeconds() <= 0 || existing.lastClaim() == null) {
            return 0;
        }
        Instant readyAt = existing.lastClaim().plusSeconds(kit.cooldownSeconds());
        if (!now.isBefore(readyAt)) {
            return 0;
        }
        long millis = Duration.between(now, readyAt).toMillis();
        return millis < 1 ? 1 : (millis + 999) / 1000;
    }

    private static Reservation denied(Status status, ClaimState existing) {
        return denied(status, existing, 0);
    }

    private static Reservation denied(Status status, ClaimState existing, long retryAfterSeconds) {
        return new Reservation(status, existing.uses(), existing.lastClaim(), existing.uses(),
                existing.lastClaim(), retryAfterSeconds);
    }

    private static String normalize(String playerName) {
        Objects.requireNonNull(playerName, "Player name cannot be null");
        String normalized = Accounts.key(playerName);
        if (normalized == null) {
            throw new IllegalArgumentException("Player name cannot be blank");
        }
        return normalized;
    }

    private static String canonicalKit(String kitId) {
        String canonical = Kit.canonicalId(kitId);
        if (canonical.isEmpty()) {
            throw new IllegalArgumentException("Kit id cannot be blank");
        }
        return canonical;
    }

    /**
     * Result of an attempted atomic reservation.
     */
    enum Status {
        /** The claim was reserved and may be delivered. */
        CLAIMED,
        /** The player must wait before claiming the kit again. */
        COOLDOWN,
        /** The player has reached the configured use limit. */
        LIMIT
    }

    /**
     * Snapshot of a player's recorded usage of one kit.
     *
     * @param uses      number of reserved claims
     * @param lastClaim time of the last reserved claim, or {@code null} when no claim was recorded
     */
    record ClaimState(int uses, Instant lastClaim) {
    }

    /**
     * Active claim delay selected for an atomic update.
     *
     * @param kit       canonical kit identifier
     * @param uses      use count that guards against a newer claim
     * @param lastClaim last claim epoch millis that guards against a newer claim
     */
    private record ActiveDelay(String kit, int uses, long lastClaim) {
    }

    /**
     * Read-only claim eligibility preview.
     *
     * @param status            current availability status
     * @param retryAfterSeconds seconds until the next allowed claim when the status is
     *                          {@link AvailabilityStatus#COOLDOWN}, otherwise zero
     */
    record Availability(AvailabilityStatus status, long retryAfterSeconds) {
    }

    /**
     * Availability states used by {@link Availability}.
     */
    enum AvailabilityStatus {
        /** The kit can be claimed now. */
        READY,
        /** The player must wait before claiming the kit again. */
        COOLDOWN,
        /** The player has reached the configured use limit. */
        LIMIT
    }

    /**
     * Result of an atomic reservation.
     *
     * @param status            reservation outcome
     * @param uses              number of uses after the reservation
     * @param lastClaim         time recorded for the reservation, or {@code null} when denied
     * @param previousUses      number of uses before the reservation
     * @param previousLastClaim last claim time before the reservation, or {@code null}
     * @param retryAfterSeconds seconds the player must wait when the status is
     *                          {@link Status#COOLDOWN}
     */
    record Reservation(Status status, int uses, Instant lastClaim, int previousUses,
                       Instant previousLastClaim, long retryAfterSeconds) {

        /**
         * Checks whether the reservation allows item delivery.
         *
         * @return {@code true} when the claim was reserved successfully
         */
        boolean granted() {
            return status == Status.CLAIMED;
        }
    }
}
