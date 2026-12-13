package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqliteDatabaseTest {
    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT, body TEXT)";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void bindsParametersLiterallyIncludingQuotesAndNulls() {
        String quotedLabel = "O'Brien said \"hello\"; DROP TABLE notes; --";

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("bindings.db"))) {
            database.execute(CREATE_NOTES);
            assertThat(database.execute("INSERT INTO notes (id, label, body) VALUES (?, ?, ?)", 1, quotedLabel, null))
                    .isEqualTo(1);
            assertThat(database.execute("INSERT INTO notes (id, label, body) VALUES (?, ?, ?)", 2, "plain", "text"))
                    .isEqualTo(1);

            assertThat(database.query(
                    "SELECT label FROM notes WHERE body IS NULL AND label = ?",
                    resultSet -> resultSet.getString(1), quotedLabel))
                    .containsExactly(quotedLabel);

            assertThat(database.query(
                    "SELECT label FROM notes WHERE label = ?",
                    resultSet -> resultSet.getString(1), "plain"))
                    .containsExactly("plain");
        }
    }

    @Test
    void retainsRowsAfterReopen() {
        Path file = directory.resolve("persistence.db");

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_NOTES);
            database.execute("INSERT INTO notes (label) VALUES (?)", "Alpha");
            database.execute("INSERT INTO notes (label) VALUES (?)", "Beta");
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            assertThat(labels(reopened)).containsExactly("Alpha", "Beta");
        }
    }

    @Test
    void rollsBackFailedTransactionAndAcceptsLaterWork() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("sql-rollback.db"))) {
            database.execute(CREATE_NOTES);

            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> database.transaction(connection -> {
                        insert(connection, "rolled-back");
                        throw new SQLException("simulated failure");
                    }));

            assertThat(failure).hasCauseInstanceOf(SQLException.class);
            assertThat(countNotes(database)).isZero();

            int result = database.transaction(connection -> {
                insert(connection, "from-connection");
                database.execute("INSERT INTO notes (label) VALUES (?)", "from-handle");
                return database.query("SELECT COUNT(*) FROM notes", resultSet -> resultSet.getInt(1)).getFirst();
            });

            assertThat(result).isEqualTo(2);
            assertThat(labels(database)).containsExactly("from-connection", "from-handle");
        }
    }

    @Test
    void rollsBackWhenTransactionWorkFailsWithRuntimeException() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("runtime-rollback.db"))) {
            database.execute(CREATE_NOTES);

            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> database.transaction(connection -> {
                        insert(connection, "discarded");
                        throw new IllegalArgumentException("simulated failure");
                    }));

            assertThat(failure).hasMessage("simulated failure");
            assertThat(countNotes(database)).isZero();
        }
    }

    @Test
    void processesSubmittedTransactionsInSubmissionOrder() throws Exception {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("ordering.db"))) {
            database.execute(CREATE_NOTES);
            List<CompletableFuture<Void>> futures = new ArrayList<>();

            for (int index = 0; index < 25; index++) {
                String label = "item-" + index;
                futures.add(database.submit(connection -> {
                    insert(connection, label);
                    return null;
                }));
            }

            for (CompletableFuture<Void> future : futures) {
                future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }

            assertThat(labels(database)).containsExactlyElementsOf(
                    IntStream.range(0, 25).mapToObj(index -> "item-" + index).toList());
        }
    }

    @Test
    void keepsProcessingAfterSubmittedWorkFails() throws Exception {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("async-recovery.db"))) {
            database.execute(CREATE_NOTES);

            CompletableFuture<Object> failing = database.submit(connection -> {
                throw new SQLException("simulated failure");
            });
            CompletableFuture<Integer> following = database.submit(connection -> {
                insert(connection, "after-failure");
                return 7;
            });

            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> failing.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertThat(failure.getCause())
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(SQLException.class);

            assertThat(following.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(7);
            assertThat(labels(database)).containsExactly("after-failure");
        }
    }

    @Test
    void closeDrainsAcceptedWork() throws Exception {
        Path file = directory.resolve("draining.db");
        SqliteDatabase database = SqliteDatabase.open(file);
        database.execute(CREATE_NOTES);

        List<CompletableFuture<Integer>> futures = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            int value = index;
            futures.add(database.submit(connection -> {
                insert(connection, "work-" + value);
                return value;
            }));
        }

        database.close();

        for (int index = 0; index < futures.size(); index++) {
            assertThat(futures.get(index).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(index);
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            assertThat(countNotes(reopened)).isEqualTo(20);
        }
    }

    @Test
    void rejectsWorkAfterClose() {
        SqliteDatabase database = SqliteDatabase.open(directory.resolve("closed.db"));
        database.execute(CREATE_NOTES);
        database.close();
        database.close();

        assertAll(
                () -> assertThatThrownBy(() -> database.execute("INSERT INTO notes (label) VALUES ('late')"))
                        .isInstanceOf(IllegalStateException.class),
                () -> assertThatThrownBy(() -> database.query("SELECT label FROM notes",
                        resultSet -> resultSet.getString(1)))
                        .isInstanceOf(IllegalStateException.class),
                () -> assertThatThrownBy(() -> database.transaction(connection -> null))
                        .isInstanceOf(IllegalStateException.class),
                () -> {
                    CompletableFuture<Object> rejected = database.submit(connection -> null);
                    assertThat(rejected).isCompletedExceptionally();
                }
        );
    }

    @Test
    void keepsSeparateFilesIsolated() {
        try (SqliteDatabase left = SqliteDatabase.open(directory.resolve("left.db"));
             SqliteDatabase right = SqliteDatabase.open(directory.resolve("right.db"))) {
            left.execute(CREATE_NOTES);
            right.execute(CREATE_NOTES);
            left.execute("INSERT INTO notes (label) VALUES (?)", "left-only");
            right.execute("INSERT INTO notes (label) VALUES (?)", "right-only");

            assertThat(labels(left)).containsExactly("left-only");
            assertThat(labels(right)).containsExactly("right-only");
        }
    }

    private static void insert(Connection connection, String label) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO notes (label) VALUES (?)")) {
            statement.setString(1, label);
            statement.executeUpdate();
        }
    }

    private static List<String> labels(SqliteDatabase database) {
        return database.query("SELECT label FROM notes ORDER BY id", resultSet -> resultSet.getString(1));
    }

    private static int countNotes(SqliteDatabase database) {
        return database.query("SELECT COUNT(*) FROM notes", resultSet -> resultSet.getInt(1)).getFirst();
    }
}
