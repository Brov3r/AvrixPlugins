package io.github.brov3r.survivex.moderation;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.player.Accounts;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Persistent SQLite store for moderation warnings, freeze/jail restrictions and jail return points.
 * <p>
 * Warnings are queried on demand, while active freeze and jail restrictions are cached in memory so the
 * enforcement pass never reads the database. The cached earliest deadline keeps normal expiration checks
 * in constant time. All writes are executed before the in-memory state is updated, so a failed database
 * operation leaves the previous state intact for a retry.
 * <p>
 * The store also keeps a small index of temporary bans issued through the Avrix temporary moderation
 * utility, which cannot enumerate its own bans. The index is used only by the ban list command.
 */
final class ModerationStore {

    private static final String FREEZE_KIND = "freeze";
    private static final String JAIL_KIND = "jail";

    private static final String CREATE_WARNINGS = "CREATE TABLE IF NOT EXISTS moderation_warnings ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
            + "account TEXT NOT NULL, "
            + "reason TEXT NOT NULL, "
            + "issued_by TEXT NOT NULL, "
            + "issued_at INTEGER NOT NULL)";
    private static final String CREATE_WARNINGS_INDEX =
            "CREATE INDEX IF NOT EXISTS moderation_warnings_account ON moderation_warnings (account, id)";
    private static final String CREATE_RESTRICTIONS = "CREATE TABLE IF NOT EXISTS moderation_restrictions ("
            + "kind TEXT NOT NULL, "
            + "account TEXT NOT NULL, "
            + "expires_at INTEGER NOT NULL, "
            + "anchor_x REAL NOT NULL, "
            + "anchor_y REAL NOT NULL, "
            + "anchor_z REAL NOT NULL, "
            + "release_x REAL, "
            + "release_y REAL, "
            + "release_z REAL, "
            + "PRIMARY KEY (kind, account))";
    private static final String CREATE_RESTRICTIONS_EXPIRY_INDEX = "CREATE INDEX IF NOT EXISTS "
            + "moderation_restrictions_expiry ON moderation_restrictions (kind, expires_at)";
    private static final String CREATE_RETURNS = "CREATE TABLE IF NOT EXISTS moderation_returns ("
            + "account TEXT PRIMARY KEY, "
            + "x REAL NOT NULL, "
            + "y REAL NOT NULL, "
            + "z REAL NOT NULL)";
    private static final String CREATE_JAIL = "CREATE TABLE IF NOT EXISTS moderation_jail ("
            + "id INTEGER PRIMARY KEY CHECK (id = 1), "
            + "x REAL NOT NULL, "
            + "y REAL NOT NULL, "
            + "z REAL NOT NULL, "
            + "radius REAL NOT NULL)";

    private static final String INSERT_WARNING = "INSERT INTO moderation_warnings "
            + "(account, reason, issued_by, issued_at) VALUES (?, ?, ?, ?)";
    private static final String SELECT_LAST_WARNING_ID = "SELECT last_insert_rowid()";
    private static final String SELECT_WARNING = "SELECT id, account, reason, issued_by, issued_at "
            + "FROM moderation_warnings WHERE id = ?";
    private static final String DELETE_WARNING = "DELETE FROM moderation_warnings WHERE id = ?";
    private static final String COUNT_WARNINGS = "SELECT COUNT(*) FROM moderation_warnings WHERE account = ?";
    private static final String SELECT_WARNINGS = "SELECT id, account, reason, issued_by, issued_at "
            + "FROM moderation_warnings WHERE account = ? ORDER BY id DESC LIMIT ? OFFSET ?";
    private static final String SELECT_RESTRICTIONS = "SELECT kind, account, expires_at, anchor_x, anchor_y, "
            + "anchor_z, release_x, release_y, release_z FROM moderation_restrictions";
    private static final String UPSERT_RESTRICTION = "INSERT OR REPLACE INTO moderation_restrictions "
            + "(kind, account, expires_at, anchor_x, anchor_y, anchor_z, release_x, release_y, release_z) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String DELETE_RESTRICTION =
            "DELETE FROM moderation_restrictions WHERE kind = ? AND account = ?";
    private static final String DELETE_EXPIRED =
            "DELETE FROM moderation_restrictions WHERE kind = ? AND expires_at <= ?";
    private static final String SELECT_RETURNS = "SELECT account, x, y, z FROM moderation_returns";
    private static final String UPSERT_RETURN =
            "INSERT OR REPLACE INTO moderation_returns (account, x, y, z) VALUES (?, ?, ?, ?)";
    private static final String DELETE_RETURN = "DELETE FROM moderation_returns WHERE account = ?";
    private static final String SELECT_JAIL = "SELECT x, y, z, radius FROM moderation_jail WHERE id = 1";
    private static final String UPSERT_JAIL =
            "INSERT OR REPLACE INTO moderation_jail (id, x, y, z, radius) VALUES (1, ?, ?, ?, ?)";
    private static final String CREATE_TEMP_BANS = "CREATE TABLE IF NOT EXISTS moderation_temp_bans ("
            + "account TEXT PRIMARY KEY, "
            + "expires_at INTEGER NOT NULL)";
    private static final String UPSERT_TEMP_BAN =
            "INSERT OR REPLACE INTO moderation_temp_bans (account, expires_at) VALUES (?, ?)";
    private static final String DELETE_TEMP_BAN = "DELETE FROM moderation_temp_bans WHERE account = ?";
    private static final String DELETE_EXPIRED_TEMP_BANS =
            "DELETE FROM moderation_temp_bans WHERE expires_at <= ?";
    private static final String SELECT_TEMP_BANS = "SELECT account, expires_at FROM moderation_temp_bans "
            + "WHERE expires_at > ? ORDER BY account LIMIT ? OFFSET ?";

    private static final long MISSING = Long.MIN_VALUE;

    private final SqliteDatabase database;
    private final Map<String, Sanction> freezes = new HashMap<>();
    private final Map<String, Sanction> jails = new HashMap<>();
    private final Map<String, Location> returns = new HashMap<>();
    private long nextFreezeExpiry = Long.MAX_VALUE;
    private long nextJailExpiry = Long.MAX_VALUE;
    private Location jailAnchor;
    private double jailRadius;

    /**
     * Creates the store, ensures the schema exists and loads the cached state.
     *
     * @param database open database handle used by the moderation feature
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if schema initialization or loading stored state fails
     */
    ModerationStore(final SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Moderation database cannot be null");
        createSchema();
        load();
        long now = System.currentTimeMillis();
        purgeExpired(Kind.FREEZE, now);
        purgeExpired(Kind.JAIL, now);
        // Expired index rows are useless, so a restart drops them instead of growing the index forever.
        database.execute(DELETE_EXPIRED_TEMP_BANS, now);
    }

    /**
     * Adds one warning and returns the identifier generated by SQLite.
     *
     * @param username username of the warned account
     * @param reason   reason shown to moderators
     * @param issuedBy name of the moderator or console that issued the warning
     * @param issuedAt issue time in epoch milliseconds
     * @return generated warning identifier
     */
    synchronized long addWarning(final String username, final String reason, final String issuedBy,
                                 final long issuedAt) {
        String account = key(username);
        String text = Objects.requireNonNull(reason, "Reason cannot be null");
        String issuer = Objects.requireNonNull(issuedBy, "Issuer cannot be null");
        return database.inTransaction(session -> {
            session.execute(INSERT_WARNING, account, text, issuer, issuedAt);
            return session.queryValue(SELECT_LAST_WARNING_ID, Long.class)
                    .orElseThrow(() -> new IllegalStateException("SQLite did not report the warning id"));
        });
    }

    /**
     * Removes one warning by identifier.
     *
     * @param id warning identifier
     * @return removed warning, or empty when the identifier is unknown
     */
    synchronized Optional<Warning> removeWarning(final long id) {
        if (id <= 0L) {
            return Optional.empty();
        }
        return database.inTransaction(session -> {
            Optional<Warning> warning = session.queryOne(SELECT_WARNING, ModerationStore::readWarning, id);
            warning.ifPresent(found -> session.execute(DELETE_WARNING, found.id()));
            return warning;
        });
    }

    /**
     * Returns one page of warnings for an account, newest first.
     *
     * @param username username of the account
     * @param page     one-based page number
     * @param pageSize maximum number of warnings per page
     * @return page snapshot; the warning list is empty when the requested page does not exist
     */
    synchronized WarningPage warnings(final String username, final int page, final int pageSize) {
        String account = key(username);
        int size = Math.max(1, pageSize);
        int requested = Math.max(1, page);
        return database.inTransaction(session -> {
            int total = session.queryValue(COUNT_WARNINGS, Integer.class, account).orElse(0);
            int pageCount = total == 0 ? 0 : (total + size - 1) / size;
            if (pageCount == 0 || requested > pageCount) {
                return new WarningPage(requested, pageCount, total, List.of());
            }
            List<Warning> rows = session.query(SELECT_WARNINGS, ModerationStore::readWarning,
                    account, size, (requested - 1) * size);
            return new WarningPage(requested, pageCount, total, rows);
        });
    }

    /**
     * Records or refreshes the indexed expiration of a temporary ban issued by SurviveX.
     * <p>
     * The Avrix temporary moderation utility keeps its bans outside the world whitelist and cannot
     * enumerate them, so this index makes the ban list query local to the SurviveX database. The index
     * is advisory: the ban itself is applied by the utility, and a failed index write must not report
     * the sanction as failed.
     *
     * @param username  banned account name
     * @param expiresAt expiration time in epoch milliseconds
     */
    synchronized void saveTemporaryBan(final String username, final long expiresAt) {
        database.execute(UPSERT_TEMP_BAN, key(username), expiresAt);
    }

    /**
     * Removes an indexed temporary ban after the ban was lifted.
     *
     * @param username account name whose temporary ban was lifted
     */
    synchronized void removeTemporaryBan(final String username) {
        String account = Accounts.key(username);
        if (account != null) {
            database.execute(DELETE_TEMP_BAN, account);
        }
    }

    /**
     * Returns one page of unexpired indexed temporary bans, ordered by account key.
     * <p>
     * One extra row is selected to report whether a further page exists, so the page never reads the
     * whole index. Rows whose expiration is already reached are excluded by the query.
     *
     * @param page     one-based page number
     * @param pageSize maximum number of bans per page
     * @param now      current time in epoch milliseconds
     * @return page snapshot; the ban list is empty when the requested page does not exist
     */
    synchronized TemporaryBanPage temporaryBans(final int page, final int pageSize, final long now) {
        int size = Math.max(1, pageSize);
        int requested = Math.max(1, page);
        long offset = (long) (requested - 1) * size;
        List<TemporaryBan> rows = database.query(SELECT_TEMP_BANS, ModerationStore::readTemporaryBan,
                now, size + 1, offset);
        boolean more = rows.size() > size;
        return new TemporaryBanPage(requested, more, more ? List.copyOf(rows.subList(0, size)) : rows);
    }

    /**
     * Stores a freeze or jail restriction for an account.
     *
     * @param kind      restriction kind
     * @param username  username of the restricted account
     * @param expiresAt expiration time in epoch milliseconds, or {@link Long#MAX_VALUE} for permanent
     * @param anchor    anchor position enforced by the runtime
     * @param release   position restored when a jail ends, or {@code null} for a freeze
     * @throws NullPointerException if a required argument is {@code null}
     */
    synchronized void saveRestriction(final Kind kind, final String username, final long expiresAt,
                                       final Location anchor, final Location release) {
        Objects.requireNonNull(kind, "Restriction kind cannot be null");
        Objects.requireNonNull(anchor, "Restriction anchor cannot be null");
        String account = key(username);
        database.execute(UPSERT_RESTRICTION, kind.value(), account, expiresAt,
                anchor.x(), anchor.y(), anchor.z(),
                release == null ? null : release.x(),
                release == null ? null : release.y(),
                release == null ? null : release.z());
        sanctions(kind).put(account, new Sanction(account, expiresAt, anchor, release));
        trackExpiry(kind, expiresAt);
    }

    /**
     * Returns a cached restriction for an account.
     *
     * @param kind     restriction kind
     * @param username username of the account
     * @return cached restriction, or empty when no restriction is active
     */
    synchronized Optional<Sanction> restriction(final Kind kind, final String username) {
        String account = Accounts.key(username);
        return account == null ? Optional.empty() : Optional.ofNullable(sanctions(kind).get(account));
    }

    /**
     * Returns a snapshot of all cached restrictions of one kind.
     *
     * @param kind restriction kind
     * @return restrictions currently cached in memory
     */
    synchronized List<Sanction> restrictions(final Kind kind) {
        return List.copyOf(sanctions(kind).values());
    }

    /**
     * Removes a restriction from the database and the cache.
     *
     * @param kind     restriction kind
     * @param username username of the account
     * @return removed restriction, or empty when no restriction was stored
     */
    synchronized Optional<Sanction> removeRestriction(final Kind kind, final String username) {
        String account = Accounts.key(username);
        if (account == null) {
            return Optional.empty();
        }
        Sanction existing = sanctions(kind).get(account);
        if (existing == null) {
            return Optional.empty();
        }
        database.execute(DELETE_RESTRICTION, kind.value(), account);
        sanctions(kind).remove(account);
        refreshNextExpiry(kind);
        return Optional.of(existing);
    }

    /**
     * Removes every restriction of one kind whose deadline is reached.
     * <p>
     * A jail release point is stored for every expired jail in the same transaction, so a player who is
     * offline when the sentence ends is moved out on the next connection. The cache is updated only after
     * the transaction commits.
     *
     * @param kind restriction kind
     * @param now  current time in epoch milliseconds
     * @return restrictions removed by this call
     */
    synchronized List<Sanction> purgeExpired(final Kind kind, final long now) {
        if (now < nextExpiry(kind)) {
            return List.of();
        }
        List<Sanction> expired = expired(kind, now);
        if (expired.isEmpty()) {
            refreshNextExpiry(kind);
            return List.of();
        }
        database.inTransaction(session -> {
            session.execute(DELETE_EXPIRED, kind.value(), now);
            if (kind == Kind.JAIL) {
                for (Sanction sanction : expired) {
                    Location release = sanction.release();
                    if (release != null) {
                        session.execute(UPSERT_RETURN, sanction.account(),
                                release.x(), release.y(), release.z());
                    }
                }
            }
            return null;
        });
        for (Sanction sanction : expired) {
            sanctions(kind).remove(sanction.account());
            if (kind == Kind.JAIL && sanction.release() != null) {
                returns.put(sanction.account(), sanction.release());
            }
        }
        refreshNextExpiry(kind);
        return expired;
    }

    /**
     * Stores a pending jail release point for an account.
     *
     * @param username username of the account
     * @param location position to restore after the release
     */
    synchronized void saveReturn(final String username, final Location location) {
        Objects.requireNonNull(location, "Return location cannot be null");
        String account = key(username);
        database.execute(UPSERT_RETURN, account, location.x(), location.y(), location.z());
        returns.put(account, location);
    }

    /**
     * Returns a snapshot of the cached pending return points.
     *
     * @return account to return location mapping
     */
    synchronized Map<String, Location> pendingReturns() {
        return Map.copyOf(returns);
    }

    /**
     * Removes and returns one pending return point.
     *
     * @param username username of the account
     * @return removed return point, or empty when none was pending
     */
    synchronized Optional<Location> takeReturn(final String username) {
        String account = Accounts.key(username);
        if (account == null) {
            return Optional.empty();
        }
        Location location = returns.get(account);
        if (location == null) {
            return Optional.empty();
        }
        database.execute(DELETE_RETURN, account);
        returns.remove(account);
        return Optional.of(location);
    }

    /**
     * Returns the configured jail anchor.
     *
     * @return jail anchor, or empty when the jail command was never used
     */
    synchronized Optional<Location> jailLocation() {
        return Optional.ofNullable(jailAnchor);
    }

    /**
     * Returns the configured jail radius.
     *
     * @return configured radius, or empty when the jail command was never used
     */
    synchronized OptionalDouble jailRadius() {
        return jailAnchor == null ? OptionalDouble.empty() : OptionalDouble.of(jailRadius);
    }

    /**
     * Stores the jail anchor and radius.
     *
     * @param anchor jail center
     * @param radius allowed horizontal distance from the center
     * @throws NullPointerException if {@code anchor} is {@code null}
     */
    synchronized void saveJail(final Location anchor, final double radius) {
        Objects.requireNonNull(anchor, "Jail anchor cannot be null");
        database.execute(UPSERT_JAIL, anchor.x(), anchor.y(), anchor.z(), radius);
        jailAnchor = anchor;
        jailRadius = radius;
    }

    private void createSchema() {
        database.execute(CREATE_WARNINGS);
        database.execute(CREATE_WARNINGS_INDEX);
        database.execute(CREATE_RESTRICTIONS);
        database.execute(CREATE_RESTRICTIONS_EXPIRY_INDEX);
        database.execute(CREATE_RETURNS);
        database.execute(CREATE_JAIL);
        database.execute(CREATE_TEMP_BANS);
    }

    private void load() {
        database.query(SELECT_RESTRICTIONS, row -> {
            Sanction sanction = readSanction(row);
            String kind = row.getString("kind");
            if (FREEZE_KIND.equals(kind)) {
                freezes.put(sanction.account(), sanction);
                trackExpiry(Kind.FREEZE, sanction.expiresAt());
            } else if (JAIL_KIND.equals(kind)) {
                jails.put(sanction.account(), sanction);
                trackExpiry(Kind.JAIL, sanction.expiresAt());
            }
            return null;
        });
        database.query(SELECT_RETURNS, row -> {
            returns.put(row.getString("account"), new Location(
                    row.getDouble("x"), row.getDouble("y"), row.getDouble("z")));
            return null;
        });
        database.queryOne(SELECT_JAIL, row -> {
            double radius = row.getDouble("radius");
            return new JailSetting(new Location(row.getDouble("x"), row.getDouble("y"), row.getDouble("z")),
                    radius);
        }).ifPresent(setting -> {
            jailAnchor = setting.anchor();
            jailRadius = setting.radius();
        });
    }

    private Map<String, Sanction> sanctions(final Kind kind) {
        return kind == Kind.FREEZE ? freezes : jails;
    }

    private List<Sanction> expired(final Kind kind, final long now) {
        List<Sanction> expired = new ArrayList<>();
        for (Sanction sanction : sanctions(kind).values()) {
            if (sanction.expiresAt() != MISSING && sanction.expiresAt() <= now) {
                expired.add(sanction);
            }
        }
        return expired;
    }

    private long nextExpiry(final Kind kind) {
        return kind == Kind.FREEZE ? nextFreezeExpiry : nextJailExpiry;
    }

    private void refreshNextExpiry(final Kind kind) {
        long earliest = Long.MAX_VALUE;
        for (Sanction sanction : sanctions(kind).values()) {
            if (sanction.expiresAt() != MISSING && sanction.expiresAt() < earliest) {
                earliest = sanction.expiresAt();
            }
        }
        if (kind == Kind.FREEZE) {
            nextFreezeExpiry = earliest;
        } else {
            nextJailExpiry = earliest;
        }
    }

    private void trackExpiry(final Kind kind, final long expiresAt) {
        if (expiresAt == MISSING) {
            return;
        }
        if (kind == Kind.FREEZE && expiresAt < nextFreezeExpiry) {
            nextFreezeExpiry = expiresAt;
        } else if (kind == Kind.JAIL && expiresAt < nextJailExpiry) {
            nextJailExpiry = expiresAt;
        }
    }

    private static Warning readWarning(final ResultSet row) throws SQLException {
        return new Warning(row.getLong("id"), row.getString("account"), row.getString("reason"),
                row.getString("issued_by"), row.getLong("issued_at"));
    }

    private static Sanction readSanction(final ResultSet row) throws SQLException {
        Location anchor = new Location(row.getDouble("anchor_x"), row.getDouble("anchor_y"),
                row.getDouble("anchor_z"));
        double releaseX = row.getDouble("release_x");
        Location release = row.wasNull() ? null : new Location(releaseX, row.getDouble("release_y"),
                row.getDouble("release_z"));
        return new Sanction(row.getString("account"), row.getLong("expires_at"), anchor, release);
    }

    private static TemporaryBan readTemporaryBan(final ResultSet row) throws SQLException {
        return new TemporaryBan(row.getString("account"), row.getLong("expires_at"));
    }

    private static String key(final String username) {
        String account = Accounts.key(username);
        if (account == null) {
            throw new IllegalArgumentException("Username cannot be blank");
        }
        return account;
    }

    /**
     * Kind of a persisted moderation restriction.
     */
    enum Kind {
        /**
         * Prevents a player from moving away from the freeze anchor.
         */
        FREEZE(FREEZE_KIND),
        /**
         * Keeps a player inside the jail radius and returns them to the release point afterwards.
         */
        JAIL(JAIL_KIND);

        private final String value;

        Kind(final String value) {
            this.value = value;
        }

        private String value() {
            return value;
        }
    }

    /**
     * Position used as an anchor or a release point.
     *
     * @param x tile X coordinate
     * @param y tile Y coordinate
     * @param z floor level
     */
    record Location(double x, double y, double z) {

        Location {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("Location coordinates must be finite");
            }
        }
    }

    /**
     * Stored moderation warning.
     *
     * @param id       warning identifier
     * @param account  normalized account key
     * @param reason   reason recorded by the issuer
     * @param issuedBy name of the issuer
     * @param issuedAt issue time in epoch milliseconds
     */
    record Warning(long id, String account, String reason, String issuedBy, long issuedAt) {
    }

    /**
     * One page of warnings for an account.
     *
     * @param page     requested one-based page number
     * @param pageCount total number of available pages
     * @param total    total number of warnings for the account
     * @param warnings warnings on the requested page, newest first
     */
    record WarningPage(int page, int pageCount, int total, List<Warning> warnings) {
    }

    /**
     * Indexed temporary ban issued through the Avrix temporary moderation utility.
     *
     * @param account   normalized account key
     * @param expiresAt expiration time in epoch milliseconds
     */
    record TemporaryBan(String account, long expiresAt) {
    }

    /**
     * One page of indexed temporary bans.
     *
     * @param page requested one-based page number
     * @param more {@code true} when a following page contains further bans
     * @param bans bans on the requested page, ordered by account key
     */
    record TemporaryBanPage(int page, boolean more, List<TemporaryBan> bans) {
    }

    /**
     * Cached freeze or jail restriction.
     *
     * @param account   normalized account key
     * @param expiresAt expiration time in epoch milliseconds, or {@link Long#MAX_VALUE} for permanent
     * @param anchor    anchor enforced by the runtime
     * @param release   position restored after a jail, or {@code null} for a freeze
     */
    record Sanction(String account, long expiresAt, Location anchor, Location release) {
    }

    /**
     * Stored jail anchor and radius.
     *
     * @param anchor jail center
     * @param radius allowed horizontal distance from the center
     */
    private record JailSetting(Location anchor, double radius) {
    }
}
