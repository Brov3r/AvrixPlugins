package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqliteContentionTest {

    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT)";
    private static final String INSERT_NOTE = "INSERT INTO notes (label) VALUES (?)";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void reportsBusyForConflictingAsyncWriteAndAcceptsWorkAfterRelease() throws Exception {
        Path file = directory.resolve("busy.db");
        DatabaseOptions options = DatabaseOptions.builder().busyTimeout(Duration.ZERO).build();

        try (SqliteDatabase database = SqliteDatabase.open(file, options)) {
            database.execute(CREATE_NOTES);

            try (Connection external = DatabaseRuntime.openExisting(file, 0)) {
                external.setAutoCommit(false);
                try (PreparedStatement stat = external.prepareStatement(INSERT_NOTE)) {
                    stat.setString(1, "external");
                    assertThat(stat.executeUpdate()).isEqualTo(1);
                }

                CompletableFuture<Integer> conflicting = database.executeAsync(INSERT_NOTE, "rejected");
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> conflicting.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));

                assertThat(failure.getCause()).isInstanceOf(DatabaseException.class);
                DatabaseException busy = (DatabaseException) failure.getCause();
                assertThat(busy.error()).isEqualTo(DatabaseError.BUSY);
                assertThat(busy.getCause()).isInstanceOf(SQLException.class);

                external.rollback();
            }

            assertThat(database.executeAsync(INSERT_NOTE, "accepted")
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(database.query("SELECT label FROM notes", row -> row.getString(1)))
                    .containsExactly("accepted");
        }
    }

    @Test
    void rollsBackQueuedBatchWhenDeferredForeignKeyFailsAtCommit() throws Exception {
        Path file = directory.resolve("deferred.db");
        String insertChild = "INSERT INTO children (id, parent_id) VALUES (?, ?)";

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute("CREATE TABLE parents (id INTEGER PRIMARY KEY)");
            database.execute("CREATE TABLE children (id INTEGER PRIMARY KEY, parent_id INTEGER,"
                    + " FOREIGN KEY (parent_id) REFERENCES parents (id) DEFERRABLE INITIALLY DEFERRED)");
            database.execute("INSERT INTO parents (id) VALUES (1)");

            CompletableFuture<int[]> failing = database.batchAsync(insertChild,
                    List.of(new Object[]{1, 1}, new Object[]{2, 99}));
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> failing.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));

            assertThat(failure.getCause()).isInstanceOf(DatabaseException.class);
            assertThat(((DatabaseException) failure.getCause()).error()).isEqualTo(DatabaseError.CONSTRAINT);
            assertThat(database.exists("SELECT 1 FROM children")).isFalse();

            CompletableFuture<int[]> valid = database.batchAsync(insertChild,
                    List.of(new Object[]{1, 1}, new Object[]{2, 1}));
            assertThat(valid.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).containsExactly(1, 1);
            assertThat(database.queryValue("SELECT COUNT(*) FROM children", Integer.class)).contains(2);
        }
    }
}
