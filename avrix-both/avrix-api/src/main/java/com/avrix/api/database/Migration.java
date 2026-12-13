package com.avrix.api.database;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Immutable schema migration identified by a positive version.
 *
 * <p>Migrations are applied in ascending version order and every version runs at most once: the
 * version is recorded in the {@code avrix_schema_migrations} ledger inside the same transaction as
 * the migration body. Versions must be unique but do not have to be contiguous, so a later release
 * may add version 4 after versions 1 and 3 are already recorded.</p>
 */
public final class Migration {

    private static final String LEDGER_TABLE = "avrix_schema_migrations";
    private static final String CREATE_LEDGER = "CREATE TABLE IF NOT EXISTS " + LEDGER_TABLE
            + " (version INTEGER PRIMARY KEY)";
    private static final String RECORD_VERSION = "INSERT INTO " + LEDGER_TABLE
            + " (version) VALUES (?) ON CONFLICT(version) DO NOTHING";

    private final int version;
    private final Consumer<SqlSession> action;

    private Migration(int version, Consumer<SqlSession> action) {
        this.version = version;
        this.action = action;
    }

    /**
     * Creates a migration with a positive version and a body.
     *
     * @param version positive version that orders the migration and identifies it in the ledger
     * @param action  body that applies the schema change through the session
     * @return a new immutable migration
     * @throws IllegalArgumentException if {@code version} is not positive
     * @throws NullPointerException     if {@code action} is null
     */
    public static Migration of(int version, Consumer<SqlSession> action) {
        if (version <= 0) {
            throw new IllegalArgumentException("Migration version must be positive but was " + version);
        }
        return new Migration(version, Objects.requireNonNull(action, "action"));
    }

    /**
     * Applies every given migration once in ascending version order.
     * All arguments are validated before the database is touched. The ledger table is created in
     * the first transaction, and each version marker is inserted in the transaction that runs its
     * body, so a failed body rolls back both the schema change and the marker. Versions that are
     * already recorded are skipped instead of being applied again.
     *
     * @param database   handle that owns the connection
     * @param migrations migrations to apply, in any order
     * @throws NullPointerException     if {@code database}, the array or any element is null
     * @throws IllegalArgumentException if two migrations share a version
     * @throws DatabaseException        if creating the ledger or applying a migration fails
     */
    static void apply(SqliteDatabase database, Migration[] migrations) {
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(migrations, "migrations");
        List<Migration> ordered = new ArrayList<>(migrations.length);
        Set<Integer> versions = new HashSet<>();
        for (Migration migration : migrations) {
            Objects.requireNonNull(migration, "migration");
            if (!versions.add(migration.version)) {
                throw new IllegalArgumentException("Duplicate migration version " + migration.version);
            }
            ordered.add(migration);
        }
        if (ordered.isEmpty()) {
            return;
        }
        ordered.sort(Comparator.comparingInt(migration -> migration.version));
        database.inTransaction(session -> {
            session.execute(CREATE_LEDGER);
            return null;
        });
        for (Migration migration : ordered) {
            database.inTransaction(session -> {
                int inserted = session.execute(RECORD_VERSION, migration.version);
                if (inserted == 1) {
                    migration.action.accept(session);
                }
                return null;
            });
        }
    }
}
