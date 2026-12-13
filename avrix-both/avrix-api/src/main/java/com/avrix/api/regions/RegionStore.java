package com.avrix.api.regions;

import com.avrix.api.database.Migration;
import com.avrix.api.database.SqliteDatabase;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Persists regions in the shared SQLite storage database.
 *
 * <p>The constructor applies migration version 3, which creates the {@code persistent_regions}
 * table keyed by world and region identifier. Saving is an upsert, removal is scoped to one world
 * and loading returns every region of a world ordered by identifier.</p>
 *
 * <p>Every operation is submitted to the database worker: SQL statements, payload encoding on save
 * and payload decoding on load all run there, so callers never block on storage. The database
 * handle is owned by the caller and is not closed by this store.</p>
 */
final class RegionStore {

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS persistent_regions ("
            + "world TEXT NOT NULL, id TEXT NOT NULL, payload BLOB NOT NULL, "
            + "PRIMARY KEY (world, id))";
    private static final String UPSERT_REGION = "INSERT INTO persistent_regions (world, id, payload) "
            + "VALUES (?, ?, ?) ON CONFLICT(world, id) DO UPDATE SET payload = excluded.payload";
    private static final String DELETE_REGION = "DELETE FROM persistent_regions WHERE world = ? AND id = ?";
    private static final String SELECT_REGIONS = "SELECT world, id, payload FROM persistent_regions "
            + "WHERE world = ? ORDER BY id";

    private final SqliteDatabase database;

    /**
     * Creates a store over an existing database handle and applies the region schema.
     *
     * @param database handle that owns the connection
     * @throws NullPointerException if {@code database} is null
     */
    RegionStore(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "database");
        // Versions 1 and 2 belong to persistent data and scheduler tasks in the same storage file.
        database.migrate(Migration.of(3, session -> session.execute(CREATE_TABLE)));
    }

    /**
     * Inserts a region or replaces the stored payload of the same world and identifier.
     *
     * @param region region to store
     * @return future completed when the transaction commits
     * @throws NullPointerException if {@code region} or one of its required components is null
     */
    CompletableFuture<Void> save(Region region) {
        Objects.requireNonNull(region, "region");
        String world = Objects.requireNonNull(region.world(), "region.world");
        String id = Objects.requireNonNull(region.id(), "region.id");
        Objects.requireNonNull(region.shape(), "region.shape");
        Objects.requireNonNull(region.data(), "region.data");
        return database.transactionAsync(session -> {
            byte[] payload = RegionCodec.encode(region);
            session.execute(UPSERT_REGION, world, id, payload);
            return null;
        });
    }

    /**
     * Removes one region of a world.
     *
     * @param world world that owns the region
     * @param id    identifier of the region to remove
     * @return future completed with {@code true} when a row was removed and {@code false} when the
     *         region does not exist
     * @throws NullPointerException if {@code world} or {@code id} is null
     */
    CompletableFuture<Boolean> remove(String world, String id) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(id, "id");
        return database.executeAsync(DELETE_REGION, world, id).thenApply(count -> count == 1);
    }

    /**
     * Loads every region of a world ordered by region identifier.
     *
     * <p>A decoded payload must carry the same world and identifier as its stored row. A payload
     * that identifies another region fails the returned future instead of leaking into this world.</p>
     *
     * @param world world whose regions are loaded
     * @return future completed with the decoded regions, or with an empty list when the world has no
     *         regions
     * @throws NullPointerException if {@code world} is null
     */
    CompletableFuture<List<Region>> load(String world) {
        Objects.requireNonNull(world, "world");
        return database.queryAsync(SELECT_REGIONS, RegionStore::mapRegion, world);
    }

    private static Region mapRegion(ResultSet row) throws SQLException {
        String world = row.getString("world");
        String id = row.getString("id");
        byte[] payload = row.getBytes("payload");
        if (payload == null) {
            throw new IllegalArgumentException("Region row has no payload");
        }
        Region region = RegionCodec.decode(payload);
        if (!region.world().equals(world) || !region.id().equals(id)) {
            throw new IllegalArgumentException("Region payload identity " + region.world() + "/" + region.id()
                    + " does not match stored row " + world + "/" + id);
        }
        return region;
    }
}
