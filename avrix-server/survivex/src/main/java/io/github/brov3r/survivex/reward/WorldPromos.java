package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Persists promotional codes generated for the world in SQLite.
 * <p>
 * The store owns {@code world_promos}, one row per canonical code identifier. A row keeps the
 * configured spelling together with the reward parameters, so codes survive a restart without
 * being written back to the configuration. {@code insert} never overwrites an existing row and
 * never touches the {@code promo_codes} counters; an identifier that was already redeemed through
 * the configured codes or disabled by staff is rejected. {@code load} is meant to run once on
 * startup and returns every stored code, including expired and disabled ones, so a historical
 * identifier can never be handed out again.
 */
final class WorldPromos {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldPromos.class);

    private static final String CREATE_PROMOS = "CREATE TABLE IF NOT EXISTS world_promos("
            + "key TEXT PRIMARY KEY NOT NULL,"
            + "code TEXT NOT NULL,"
            + "type TEXT NOT NULL,"
            + "value TEXT NOT NULL,"
            + "max_uses INTEGER NOT NULL,"
            + "per_account INTEGER NOT NULL,"
            + "expires TEXT,"
            + "grant_seconds INTEGER NOT NULL)";
    private static final String INSERT_PROMO =
            "INSERT INTO world_promos(key, code, type, value, max_uses, per_account, expires, grant_seconds)"
                    + " SELECT ?, ?, ?, ?, ?, ?, ?, ?"
                    + " WHERE NOT EXISTS (SELECT 1 FROM promo_codes WHERE code = ?)"
                    + " AND NOT EXISTS (SELECT 1 FROM promo_disabled WHERE code = ?)"
                    + " ON CONFLICT(key) DO NOTHING";
    private static final String SELECT_PROMOS =
            "SELECT key, code, type, value, max_uses, per_account, expires, grant_seconds"
                    + " FROM world_promos";

    private final SqliteDatabase database;

    /**
     * Creates the store and ensures the world promo table exists.
     * <p>
     * {@link PromoRedemptions} must be constructed first on the same database, because an insert
     * checks the {@code promo_codes} and {@code promo_disabled} tables it creates.
     *
     * @param database open database that owns the promotional code tables
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if the schema cannot be created
     */
    WorldPromos(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        database.execute(CREATE_PROMOS);
    }

    /**
     * Stores one world promotional code unless its identifier is already taken or disabled.
     * <p>
     * The canonical identifier is checked against the configured code counters, the disabled
     * markers and the existing world rows in the same statement, so a concurrent insert, a
     * previously redeemed configuration code or a disabled code cannot be reused. Existing
     * counters are never modified.
     *
     * @param definition definition to store
     * @return {@code true} when the row was inserted, {@code false} when the identifier was
     *         already used by a world or configured code or was disabled
     * @throws NullPointerException  if {@code definition} is {@code null}
     * @throws IllegalStateException if the database is closed or the row cannot be stored
     */
    boolean insert(PromoDefinition definition) {
        Objects.requireNonNull(definition, "Promo definition cannot be null");
        String key = PromoCode.canonicalId(definition.code());
        Instant expires = definition.expires();
        String expiration = expires == null ? null : expires.toString();
        return database.execute(INSERT_PROMO,
                key, definition.code(), definition.type(), definition.value(),
                definition.maxUses(), definition.perAccount(), expiration, definition.grantSeconds(),
                key, key) > 0;
    }

    /**
     * Loads every stored world promotional code, indexed by canonical identifier.
     * <p>
     * Expired rows are kept in the result so their identifiers stay reserved. A row that cannot be
     * converted is logged and skipped without discarding the remaining rows. Callers cache the
     * result, so redemptions never query this table again.
     *
     * @return unmodifiable canonical identifier to code mapping in database order
     * @throws IllegalStateException if the database is closed or the query fails
     */
    Map<String, PromoCode> load() {
        List<RawPromo> stored = database.query(SELECT_PROMOS, WorldPromos::read);
        Map<String, PromoCode> codes = new LinkedHashMap<>();
        for (RawPromo row : stored) {
            try {
                Instant expires = row.expiration() == null ? null : Instant.parse(row.expiration());
                PromoDefinition definition = new PromoDefinition(row.code(), row.type(), row.value(),
                        row.maxUses(), row.perAccount(), expires, row.grantSeconds());
                PromoCode code = definition.toPromoCode();
                codes.putIfAbsent(code.id(), code);
            } catch (RuntimeException ex) {
                LOGGER.warn("Ignoring invalid world promo '{}'", row.key(), ex);
            }
        }
        return Collections.unmodifiableMap(codes);
    }

    private static RawPromo read(ResultSet row) throws SQLException {
        return new RawPromo(row.getString(1), row.getString(2), row.getString(3), row.getString(4),
                row.getInt(5), row.getInt(6), row.getString(7), row.getInt(8));
    }

    /**
     * Raw row read from {@code world_promos} before conversion to a {@link PromoCode}.
     *
     * @param key          canonical identifier stored as the primary key
     * @param code         configured code spelling
     * @param type         reward type
     * @param value        kit identifier, permission node or event name
     * @param maxUses      maximum redemptions across all accounts
     * @param perAccount   maximum redemptions per account
     * @param expiration   ISO-8601 expiration text, or {@code null}
     * @param grantSeconds permission grant duration in seconds
     */
    private record RawPromo(String key, String code, String type, String value, int maxUses,
                            int perAccount, String expiration, int grantSeconds) {
    }
}
