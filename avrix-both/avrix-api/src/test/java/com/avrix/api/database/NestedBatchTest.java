package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NestedBatchTest {
    private static final String CREATE_ITEMS =
            "CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT UNIQUE)";
    private static final String INSERT_ITEM = "INSERT INTO items (id, label) VALUES (?, ?)";

    @TempDir
    Path directory;

    @Test
    void rollsBackCaughtBatchFailureWithoutDiscardingOuterTransaction() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("nested-batch.db"))) {
            database.execute(CREATE_ITEMS);

            database.inTransaction(session -> {
                session.execute(INSERT_ITEM, 1, "before");
                DatabaseException failure = assertThrows(DatabaseException.class, () -> session.batch(
                        INSERT_ITEM, List.of(
                                new Object[]{2, "batch-a"},
                                new Object[]{3, "before"},
                                new Object[]{4, "batch-b"})));
                assertThat(failure.error()).isEqualTo(DatabaseError.CONSTRAINT);
                session.execute(INSERT_ITEM, 5, "after");
                return null;
            });

            assertThat(database.query("SELECT id FROM items ORDER BY id", row -> row.getInt(1)))
                    .containsExactly(1, 5);
        }
    }
}
