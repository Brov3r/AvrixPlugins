package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MigrationTest {

    @TempDir
    Path directory;

    @Test
    void appliesMigrationsInAscendingVersionOrder() {
        List<Integer> applied = new ArrayList<>();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("order.db"))) {
            database.migrate(
                    Migration.of(2, session -> {
                        applied.add(2);
                        session.execute("CREATE TABLE second (id INTEGER PRIMARY KEY)");
                    }),
                    Migration.of(1, session -> {
                        applied.add(1);
                        session.execute("CREATE TABLE first (id INTEGER PRIMARY KEY)");
                    }));

            assertThat(applied).containsExactly(1, 2);
            assertThat(tableExists(database, "first")).isTrue();
            assertThat(tableExists(database, "second")).isTrue();
        }
    }

    @Test
    void rejectsDuplicateVersionsBeforeApplyingAnyMigration() {
        List<Integer> applied = new ArrayList<>();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("duplicate.db"))) {
            assertThrows(IllegalArgumentException.class, () -> database.migrate(
                    Migration.of(1, session -> {
                        applied.add(1);
                        session.execute("CREATE TABLE first (id INTEGER PRIMARY KEY)");
                    }),
                    Migration.of(1, session -> applied.add(1))));

            assertThat(applied).isEmpty();
            assertThat(tableExists(database, "first")).isFalse();
        }
    }

    @Test
    void skipsAppliedMigrationsAfterReopen() {
        Path file = directory.resolve("repeat.db");
        Migration first = Migration.of(1,
                session -> session.execute("CREATE TABLE first (id INTEGER PRIMARY KEY)"));
        Migration second = Migration.of(2,
                session -> session.execute("INSERT INTO first (id) VALUES (?)", 1));

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.migrate(first, second);
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            reopened.migrate(first, second);

            assertThat(reopened.queryValue("SELECT COUNT(*) FROM first", Integer.class)).contains(1);
        }
    }

    @Test
    void rollsBackFailedMigrationAndRetriesWithoutReapplyingEarlierOnes() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("rollback.db"))) {
            Migration base = Migration.of(1,
                    session -> session.execute("CREATE TABLE base (id INTEGER PRIMARY KEY)"));
            Migration failing = Migration.of(2, session -> {
                session.execute("CREATE TABLE extra (id INTEGER PRIMARY KEY)");
                session.execute("INSERT INTO base (id) VALUES (?)", 1);
                throw new IllegalStateException("simulated migration failure");
            });

            assertThrows(IllegalStateException.class, () -> database.migrate(base, failing));

            assertThat(tableExists(database, "extra")).isFalse();
            assertThat(database.queryValue("SELECT COUNT(*) FROM base", Integer.class)).contains(0);

            Migration fixed = Migration.of(2, session -> {
                session.execute("CREATE TABLE extra (id INTEGER PRIMARY KEY)");
                session.execute("INSERT INTO base (id) VALUES (?)", 1);
            });
            database.migrate(base, fixed);

            assertThat(tableExists(database, "extra")).isTrue();
            assertThat(database.queryValue("SELECT COUNT(*) FROM base", Integer.class)).contains(1);
        }
    }

    @Test
    void reportsConstraintViolationInsteadOfSilentlySkippingMarker() {
        List<Integer> applied = new ArrayList<>();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("ledger-check.db"))) {
            database.execute("CREATE TABLE avrix_schema_migrations "
                    + "(version INTEGER PRIMARY KEY CHECK (version < 2))");

            DatabaseException failure = assertThrows(DatabaseException.class, () -> database.migrate(
                    Migration.of(2, session -> {
                        applied.add(2);
                        session.execute("CREATE TABLE guarded (id INTEGER PRIMARY KEY)");
                    })));

            assertThat(failure.error()).isEqualTo(DatabaseError.CONSTRAINT);
            assertThat(applied).isEmpty();
            assertThat(database.queryValue("SELECT COUNT(*) FROM avrix_schema_migrations", Integer.class))
                    .contains(0);
            assertThat(tableExists(database, "guarded")).isFalse();
        }
    }

    private static boolean tableExists(SqliteDatabase database, String name) {
        String sql = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?";
        return database.queryValue(sql, Integer.class, name).orElse(0) > 0;
    }
}
