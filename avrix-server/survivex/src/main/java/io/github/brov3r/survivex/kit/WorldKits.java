package io.github.brov3r.survivex.kit;

import com.avrix.api.database.SqliteDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Persists kits created at runtime in the world SQLite database.
 * <p>
 * The store owns {@code world_kits} and {@code world_kit_items}. An enabled row defines a world kit
 * that is merged into the effective catalog, while a disabled row is a tombstone that hides a kit
 * with the same identifier from the YAML configuration. A kit and its items are always written or
 * removed in one transaction.
 */
final class WorldKits {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldKits.class);

    private static final String CREATE_KITS = "CREATE TABLE IF NOT EXISTS world_kits("
            + "kit TEXT PRIMARY KEY NOT NULL,"
            + "disabled INTEGER NOT NULL,"
            + "permission TEXT NOT NULL,"
            + "cooldown_seconds INTEGER NOT NULL,"
            + "max_uses INTEGER NOT NULL)";
    private static final String CREATE_ITEMS = "CREATE TABLE IF NOT EXISTS world_kit_items("
            + "kit TEXT NOT NULL,"
            + "item_type TEXT NOT NULL,"
            + "amount INTEGER NOT NULL,"
            + "PRIMARY KEY(kit,item_type),"
            + "FOREIGN KEY(kit) REFERENCES world_kits(kit) ON DELETE CASCADE)";
    private static final String SELECT_KITS = "SELECT kit, disabled, permission, cooldown_seconds, max_uses"
            + " FROM world_kits ORDER BY kit";
    private static final String SELECT_ITEMS = "SELECT kit, item_type, amount"
            + " FROM world_kit_items ORDER BY kit, item_type";
    private static final String UPSERT_KIT =
            "INSERT OR REPLACE INTO world_kits(kit, disabled, permission, cooldown_seconds, max_uses)"
                    + " VALUES(?, ?, ?, ?, ?)";
    private static final String INSERT_ITEM =
            "INSERT INTO world_kit_items(kit, item_type, amount) VALUES(?, ?, ?)";
    private static final String DELETE_ITEMS = "DELETE FROM world_kit_items WHERE kit = ?";
    private static final String DELETE_KIT = "DELETE FROM world_kits WHERE kit = ?";

    private final SqliteDatabase database;

    /**
     * Creates the store and ensures the world kit tables exist.
     *
     * @param database open database that owns the world kit tables
     * @throws NullPointerException  if {@code database} is {@code null}
     * @throws IllegalStateException if the schema cannot be created
     */
    WorldKits(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "Database cannot be null");
        database.execute(CREATE_KITS);
        database.execute(CREATE_ITEMS);
    }

    /**
     * Writes one world kit and replaces any existing row with the same identifier.
     * <p>
     * The old item rows are removed before the new definition is stored, so a replaced kit never
     * keeps stale item types. The complete replacement runs in one transaction.
     *
     * @param kit kit definition to store
     * @throws NullPointerException  if {@code kit} is {@code null}
     * @throws IllegalStateException if the database is closed or the transaction fails
     */
    void save(Kit kit) {
        Objects.requireNonNull(kit, "Kit cannot be null");
        database.inTransaction(session -> {
            session.execute(DELETE_ITEMS, kit.id());
            session.execute(UPSERT_KIT, kit.id(), 0, kit.permission(), kit.cooldownSeconds(),
                    kit.maxUses());
            for (Map.Entry<String, Integer> entry : kit.items().entrySet()) {
                session.execute(INSERT_ITEM, kit.id(), entry.getKey(), entry.getValue());
            }
            return null;
        });
    }

    /**
     * Stores a tombstone that hides a configured kit with the same identifier.
     * <p>
     * An existing world kit is converted into a disabled row and its item rows are removed in the
     * same transaction.
     *
     * @param kitId identifier of the kit to hide; normalized with {@link Kit#canonicalId(String)}
     * @throws NullPointerException     if {@code kitId} is {@code null}
     * @throws IllegalArgumentException if {@code kitId} is blank
     * @throws IllegalStateException    if the database is closed or the transaction fails
     */
    void disable(String kitId) {
        String id = canonicalId(kitId);
        database.inTransaction(session -> {
            session.execute(DELETE_ITEMS, id);
            session.execute(UPSERT_KIT, id, 1, "", 0, 0);
            return null;
        });
    }

    /**
     * Removes a world kit and its item rows.
     *
     * @param kitId identifier of the kit to remove; normalized with {@link Kit#canonicalId(String)}
     * @throws NullPointerException     if {@code kitId} is {@code null}
     * @throws IllegalArgumentException if {@code kitId} is blank
     * @throws IllegalStateException    if the database is closed or the transaction fails
     */
    void delete(String kitId) {
        String id = canonicalId(kitId);
        database.inTransaction(session -> {
            session.execute(DELETE_ITEMS, id);
            session.execute(DELETE_KIT, id);
            return null;
        });
    }

    /**
     * Loads every stored world kit row.
     * <p>
     * Disabled rows are returned as identifiers only. An enabled row that fails validation is logged
     * and treated as disabled, so corrupt data cannot silently fall back to a YAML kit with the same
     * identifier. Item rows of unknown kits are ignored.
     *
     * @return immutable enabled definitions and disabled identifiers
     * @throws IllegalStateException if the database is closed or a query fails
     */
    Snapshot load() {
        Map<String, Map<String, Integer>> items = readItems();
        Map<String, Kit> enabled = new TreeMap<>();
        Set<String> disabled = new TreeSet<>();
        for (StoredKit row : database.query(SELECT_KITS, WorldKits::readKit)) {
            String id = Kit.canonicalId(row.kit());
            if (id.isEmpty()) {
                LOGGER.warn("Ignoring a world kit with a blank identifier");
                continue;
            }
            if (row.disabled()) {
                disabled.add(id);
                continue;
            }
            try {
                Kit kit = Kit.create(id, row.permission(), row.cooldownSeconds(), row.maxUses(),
                        items.getOrDefault(id, Map.of()));
                if (enabled.putIfAbsent(kit.id(), kit) != null) {
                    LOGGER.warn("World kit '{}' duplicates canonical id '{}'; keeping the first entry",
                            row.kit(), kit.id());
                }
            } catch (RuntimeException ex) {
                LOGGER.warn("Ignoring invalid world kit '{}': {}", row.kit(), ex.getMessage());
                disabled.add(id);
            }
        }
        return new Snapshot(enabled, disabled);
    }

    private Map<String, Map<String, Integer>> readItems() {
        Map<String, Map<String, Integer>> items = new TreeMap<>();
        for (StoredItem row : database.query(SELECT_ITEMS, WorldKits::readItem)) {
            String id = Kit.canonicalId(row.kit());
            if (id.isEmpty()) {
                continue;
            }
            items.computeIfAbsent(id, key -> new LinkedHashMap<>())
                    .put(row.itemType(), row.amount());
        }
        return items;
    }

    private static StoredKit readKit(ResultSet row) throws SQLException {
        return new StoredKit(row.getString("kit"), row.getInt("disabled") != 0,
                row.getString("permission"), row.getInt("cooldown_seconds"),
                row.getInt("max_uses"));
    }

    private static StoredItem readItem(ResultSet row) throws SQLException {
        return new StoredItem(row.getString("kit"), row.getString("item_type"),
                row.getInt("amount"));
    }

    private static String canonicalId(String kitId) {
        String id = Kit.canonicalId(kitId);
        if (id.isEmpty()) {
            throw new IllegalArgumentException("Kit id cannot be blank");
        }
        return id;
    }

    /**
     * Immutable catalog contribution of the world kit tables.
     *
     * @param enabled  canonical identifier to enabled definition mapping
     * @param disabled canonical identifiers of deleted or invalid world kits
     */
    record Snapshot(Map<String, Kit> enabled, Set<String> disabled) {

        /**
         * Creates an immutable snapshot with deterministic ordering.
         *
         * @param enabled  canonical identifier to enabled definition mapping
         * @param disabled canonical identifiers of disabled kits
         * @throws NullPointerException if {@code enabled} or {@code disabled} is {@code null}
         */
        Snapshot {
            Objects.requireNonNull(enabled, "Enabled world kits cannot be null");
            Objects.requireNonNull(disabled, "Disabled world kits cannot be null");
            enabled = Collections.unmodifiableMap(new TreeMap<>(enabled));
            disabled = Collections.unmodifiableSet(new TreeSet<>(disabled));
        }
    }

    /**
     * Raw enabled or disabled row read from {@code world_kits}.
     *
     * @param kit             stored canonical identifier
     * @param disabled        whether the row is a tombstone
     * @param permission      permission node of an enabled kit
     * @param cooldownSeconds cooldown in seconds of an enabled kit
     * @param maxUses         maximum uses of an enabled kit
     */
    private record StoredKit(String kit, boolean disabled, String permission, int cooldownSeconds,
                             int maxUses) {
    }

    /**
     * Raw item row read from {@code world_kit_items}.
     *
     * @param kit      stored canonical kit identifier
     * @param itemType full item type
     * @param amount   item count
     */
    private record StoredItem(String kit, String itemType, int amount) {
    }
}
