package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqlSession;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.movement.Gait;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Persists citizens in SQLite, isolated by world name and reset identifier.
 *
 * <p>The store borrows the supplied {@link SqliteDatabase} and never closes it; the owning plugin
 * remains responsible for the connection lifecycle. All operations are queued on the database
 * worker in submission order and report failures through their returned futures.</p>
 */
public final class CitizenStore {

    private static final String CREATE_SCHEMA = "CREATE TABLE IF NOT EXISTS citizens_v1 ("
            + "world TEXT NOT NULL, "
            + "reset_id INTEGER NOT NULL, "
            + "id TEXT NOT NULL, "
            + "name TEXT NOT NULL, "
            + "female INTEGER NOT NULL, "
            + "clothing TEXT NOT NULL, "
            + "hand TEXT NOT NULL, "
            + "x REAL NOT NULL, "
            + "y REAL NOT NULL, "
            + "z INTEGER NOT NULL, "
            + "angle REAL NOT NULL, "
            + "gait TEXT NOT NULL DEFAULT 'WALK', "
            + "zombie_visible INTEGER NOT NULL DEFAULT 0, "
            + "mortal INTEGER NOT NULL DEFAULT 0, "
            + "health INTEGER NOT NULL DEFAULT 100, "
            + "loot TEXT NOT NULL DEFAULT '', "
            + "PRIMARY KEY (world, reset_id, id))";

    private static final String TABLE_INFO = "PRAGMA table_info(citizens_v1)";

    private static final String UPSERT_CITIZEN = "INSERT INTO citizens_v1 "
            + "(world, reset_id, id, name, female, clothing, hand, x, y, z, angle, gait, "
            + "zombie_visible, mortal, health, loot) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (world, reset_id, id) DO UPDATE SET "
            + "name = excluded.name, female = excluded.female, clothing = excluded.clothing, "
            + "hand = excluded.hand, x = excluded.x, y = excluded.y, z = excluded.z, "
            + "angle = excluded.angle, gait = excluded.gait, zombie_visible = excluded.zombie_visible, "
            + "mortal = excluded.mortal, health = excluded.health, loot = excluded.loot";

    private static final String SELECT_CITIZENS = "SELECT id, name, female, clothing, hand, x, y, z, angle, "
            + "gait, zombie_visible, mortal, health, loot "
            + "FROM citizens_v1 WHERE world = ? AND reset_id = ? ORDER BY rowid";

    private static final String DELETE_CITIZEN = "DELETE FROM citizens_v1 "
            + "WHERE world = ? AND reset_id = ? AND id = ?";

    private static final int MAX_BATCH_ROWS = 4096;

    private final SqliteDatabase database;
    private final String world;
    private final int resetId;
    private final CompletableFuture<Void> schema;

    /**
     * Creates a store scoped to one world name and reset identifier.
     * Schema creation and non-destructive column migration are queued once as a single
     * transaction during construction, before any later store operation.
     *
     * @param database database handle owned by the caller and not closed by this store
     * @param world    world name that isolates stored citizens
     * @param resetId  reset identifier that isolates stored citizens within the world
     * @throws NullPointerException if {@code database} or {@code world} is null
     */
    public CitizenStore(SqliteDatabase database, String world, int resetId) {
        this.database = Objects.requireNonNull(database, "database");
        this.world = Objects.requireNonNull(world, "world");
        this.resetId = resetId;
        this.schema = database.transactionAsync(session -> {
            initializeSchema(session);
            return null;
        });
    }

    private static void initializeSchema(SqlSession session) {
        session.execute(CREATE_SCHEMA);
        List<String> columns = session.query(TABLE_INFO, row -> row.getString("name"));
        addColumnIfMissing(session, columns, "gait", "TEXT NOT NULL DEFAULT 'WALK'");
        addColumnIfMissing(session, columns, "zombie_visible", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(session, columns, "mortal", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(session, columns, "health", "INTEGER NOT NULL DEFAULT 100");
        addColumnIfMissing(session, columns, "loot", "TEXT NOT NULL DEFAULT ''");
    }

    private static void addColumnIfMissing(SqlSession session, List<String> columns,
            String column, String definition) {
        if (!columns.contains(column)) {
            session.execute("ALTER TABLE citizens_v1 ADD COLUMN " + column + " " + definition);
        }
    }

    /**
     * Ensures the citizens table exists and loads every citizen of this store's scope.
     * Citizens are returned in the order they were first inserted into the scope.
     *
     * @return future completed with the citizens of this world and reset identifier
     */
    public CompletableFuture<List<Citizen>> load() {
        CompletableFuture<List<Citizen>> rows = database.queryAsync(
                SELECT_CITIZENS, CitizenStore::mapCitizen, world, resetId);
        return schema.thenCombine(rows, (ignored, citizens) -> citizens);
    }

    /**
     * Inserts or updates the given citizens inside this store's scope as one queued batch.
     * Caller values are snapshotted before submission, so later mutations of the input collection
     * do not affect the queued work. Clothing items must not contain line breaks.
     *
     * @param citizens citizens to insert or update
     * @return future completed when every citizen has been written, or completed exceptionally with
     *         the validation or database failure
     * @throws NullPointerException if {@code citizens} is null
     */
    public CompletableFuture<Void> save(Collection<Citizen> citizens) {
        return apply(citizens, List.of());
    }

    /**
     * Deletes one citizen from this store's scope.
     * Citizens with the same identifier in other worlds or reset scopes are not affected.
     *
     * @param id identifier of the citizen to delete
     * @return future completed when the delete has run, or completed exceptionally with the
     *         database failure
     * @throws NullPointerException if {@code id} is null
     */
    public CompletableFuture<Void> delete(UUID id) {
        Objects.requireNonNull(id, "id");
        return apply(List.of(), List.of(id));
    }

    /**
     * Applies deletions and upserts atomically in one queued transaction of this store's scope.
     * Deleted identifiers are removed before any upsert, and each batch statement is split into
     * chunks of at most 4096 rows. Caller values are snapshotted before submission.
     *
     * @param citizens citizens to insert or update after the deletions
     * @param deleted  identifiers to delete from this store's scope
     * @return future completed when the transaction has committed, or completed exceptionally with
     *         the validation or database failure
     * @throws NullPointerException if {@code citizens} or {@code deleted} is null
     */
    CompletableFuture<Void> apply(Collection<Citizen> citizens, Collection<UUID> deleted) {
        Objects.requireNonNull(citizens, "citizens");
        Objects.requireNonNull(deleted, "deleted");
        List<Object[]> upsertRows;
        List<Object[]> deleteRows;
        try {
            upsertRows = snapshot(citizens);
            deleteRows = snapshotDeletes(deleted);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        CompletableFuture<Void> changes = database.transactionAsync(session -> {
            for (int start = 0; start < deleteRows.size(); start += MAX_BATCH_ROWS) {
                int end = Math.min(start + MAX_BATCH_ROWS, deleteRows.size());
                session.batch(DELETE_CITIZEN, deleteRows.subList(start, end));
            }
            for (int start = 0; start < upsertRows.size(); start += MAX_BATCH_ROWS) {
                int end = Math.min(start + MAX_BATCH_ROWS, upsertRows.size());
                session.batch(UPSERT_CITIZEN, upsertRows.subList(start, end));
            }
            return null;
        });
        return schema.thenCombine(changes, (ignoredSchema, ignoredChanges) -> null);
    }

    private List<Object[]> snapshotDeletes(Collection<UUID> deleted) {
        List<Object[]> rows = new ArrayList<>(deleted.size());
        for (UUID id : deleted) {
            Objects.requireNonNull(id, "deleted id");
            rows.add(new Object[]{world, resetId, id.toString()});
        }
        return rows;
    }

    private List<Object[]> snapshot(Collection<Citizen> citizens) {
        List<Object[]> rows = new ArrayList<>(citizens.size());
        for (Citizen citizen : citizens) {
            Objects.requireNonNull(citizen, "citizen");
            UUID id = Objects.requireNonNull(citizen.id(), "citizen id");
            String name = Objects.requireNonNull(citizen.name(), "citizen name");
            String hand = Objects.requireNonNull(citizen.hand(), "citizen hand");
            rows.add(new Object[]{
                    world,
                    resetId,
                    id.toString(),
                    name,
                    citizen.female() ? 1 : 0,
                    encodeItems(citizen.clothing(), "Clothing item"),
                    hand,
                    (double) citizen.x(),
                    (double) citizen.y(),
                    citizen.z(),
                    (double) citizen.angle(),
                    citizen.gait().name(),
                    citizen.zombieVisible() ? 1 : 0,
                    citizen.mortal() ? 1 : 0,
                    citizen.health(),
                    encodeItems(citizen.loot(), "Loot item")
            });
        }
        return rows;
    }

    private static String encodeItems(List<String> items, String itemLabel) {
        Objects.requireNonNull(items, "items");
        for (String item : items) {
            Objects.requireNonNull(item, itemLabel);
            if (item.indexOf('\n') >= 0 || item.indexOf('\r') >= 0) {
                throw new IllegalArgumentException(
                        itemLabel + " must not contain a line break: " + item);
            }
        }
        return String.join("\n", items);
    }

    private static List<String> decodeItems(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return List.of();
        }
        return List.of(encoded.split("\n", -1));
    }

    private static Citizen mapCitizen(ResultSet row) throws SQLException {
        UUID id = UUID.fromString(row.getString("id"));
        String name = row.getString("name");
        boolean female = row.getInt("female") != 0;
        List<String> clothing = decodeItems(row.getString("clothing"));
        String hand = row.getString("hand");
        return new Citizen(
                id,
                name,
                female,
                clothing,
                hand,
                row.getFloat("x"),
                row.getFloat("y"),
                row.getInt("z"),
                row.getFloat("angle"),
                Gait.valueOf(row.getString("gait")),
                row.getInt("zombie_visible") != 0,
                row.getInt("mortal") != 0,
                row.getInt("health"),
                decodeItems(row.getString("loot")));
    }
}
