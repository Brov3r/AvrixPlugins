package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqliteLifecycleTest {
    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT)";
    private static final String CREATE_UNIQUE_NOTES =
            "CREATE TABLE unique_notes (id INTEGER PRIMARY KEY, label TEXT UNIQUE)";
    private static final long TIMEOUT_SECONDS = 10;
    private static final int BUSY_TIMEOUT_MILLIS = 317;

    @TempDir
    Path directory;

    @Test
    void rejectsOverflowAndDrainsAcceptedWorkWhenAsyncCloseIsCancelled() throws Exception {
        Path file = directory.resolve("async-close.db");
        DatabaseOptions options = DatabaseOptions.builder()
                .queueCapacity(1)
                .busyTimeout(Duration.ofMillis(BUSY_TIMEOUT_MILLIS))
                .build();
        CountDownLatch runningStarted = new CountDownLatch(1);
        CountDownLatch releaseRunning = new CountDownLatch(1);

        try (SqliteDatabase database = SqliteDatabase.open(file, options)) {
            assertThat(database.isOpen()).isTrue();
            database.execute(CREATE_NOTES);

            CompletableFuture<Integer> running = database.submit(connection -> {
                runningStarted.countDown();
                awaitLatch(releaseRunning);
                return 1;
            });
            assertThat(runningStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Integer> pending = database.submit(connection -> {
                database.execute("INSERT INTO notes (label) VALUES (?)", "pending");
                return 2;
            });
            assertThat(pending).isNotDone();

            CompletableFuture<Integer> overflow = database.submit(connection -> 3);
            assertThat(overflow).isCompletedExceptionally();
            assertThat(errorOf(overflow)).isEqualTo(DatabaseError.QUEUE_FULL);

            try {
                CompletableFuture<Void> shutdown = database.closeAsync();
                assertThat(shutdown).isNotDone();
                assertThat(database.isOpen()).isFalse();

                CompletableFuture<Integer> late = database.submit(connection -> 4);
                assertThat(late).isCompletedExceptionally();
                assertThat(errorOf(late)).isEqualTo(DatabaseError.CLOSED);

                assertThat(shutdown.cancel(true)).isTrue();
            } finally {
                releaseRunning.countDown();
            }

            assertThat(running.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(pending.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(2);
            assertThat(database.closeAsync().get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNull();
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            assertThat(labels(reopened)).containsExactly("pending");
        }
    }

    @Test
    void closeInsideTransactionKeepsOwnerWorkingAndDrainsAcceptedWork() throws Exception {
        Path file = directory.resolve("reentrant-close.db");

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_NOTES);

            CompletableFuture<Integer> accepted = database.inTransaction(session -> {
                CompletableFuture<Integer> queued = database.executeAsync(
                        "INSERT INTO notes (label) VALUES (?)", "queued");
                database.close();
                session.execute("INSERT INTO notes (label) VALUES (?)", "owner");

                CompletableFuture<Integer> late = database.executeAsync(
                        "INSERT INTO notes (label) VALUES (?)", "late");
                assertThat(late).isCompletedExceptionally();
                assertThat(errorOf(late)).isEqualTo(DatabaseError.CLOSED);
                return queued;
            });

            assertThat(accepted.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(database.closeAsync().get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNull();
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            assertThat(labels(reopened)).containsExactly("owner", "queued");
        }
    }

    @Test
    void appliesConfiguredBusyTimeoutForeignKeysAndWal() {
        DatabaseOptions options = DatabaseOptions.builder()
                .busyTimeout(Duration.ofMillis(BUSY_TIMEOUT_MILLIS))
                .build();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("pragmas.db"), options)) {
            assertThat(database.query("PRAGMA busy_timeout", resultSet -> resultSet.getInt(1)))
                    .containsExactly(BUSY_TIMEOUT_MILLIS);
            assertThat(database.query("PRAGMA foreign_keys", resultSet -> resultSet.getInt(1)))
                    .containsExactly(1);
            assertThat(database.query("PRAGMA journal_mode", resultSet -> resultSet.getString(1)).getFirst())
                    .isEqualToIgnoringCase("wal");
        }
    }

    @Test
    void mapsUniqueViolationToConstraintError() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("constraint.db"))) {
            database.execute(CREATE_UNIQUE_NOTES);
            database.execute("INSERT INTO unique_notes (label) VALUES (?)", "taken");

            DatabaseException failure = assertThrows(DatabaseException.class,
                    () -> database.execute("INSERT INTO unique_notes (label) VALUES (?)", "taken"));

            assertThat(failure.error()).isEqualTo(DatabaseError.CONSTRAINT);
            assertThat(failure).hasCauseInstanceOf(SQLException.class);
            assertThat(database.query("SELECT COUNT(*) FROM unique_notes", resultSet -> resultSet.getInt(1)))
                    .containsExactly(1);
        }
    }

    @Test
    void rejectsInvalidOptionBoundaries() {
        assertAll(
                () -> assertThatThrownBy(() -> DatabaseOptions.builder().queueCapacity(0).build())
                        .isInstanceOf(IllegalArgumentException.class),
                () -> assertThatThrownBy(() -> DatabaseOptions.builder().queueCapacity(-1).build())
                        .isInstanceOf(IllegalArgumentException.class),
                () -> assertThatThrownBy(() -> DatabaseOptions.builder().queueCapacity(1_000_001).build())
                        .isInstanceOf(IllegalArgumentException.class),
                () -> assertThatThrownBy(() -> DatabaseOptions.builder()
                        .busyTimeout(Duration.ofMillis(-1)).build())
                        .isInstanceOf(IllegalArgumentException.class),
                () -> assertThatThrownBy(() -> DatabaseOptions.builder()
                        .busyTimeout(Duration.ofMillis(Integer.MAX_VALUE).plusMillis(1)).build())
                        .isInstanceOf(IllegalArgumentException.class),
                () -> assertThatThrownBy(() -> DatabaseOptions.builder()
                        .busyTimeout(Duration.ofNanos(1_500_000)).build())
                        .isInstanceOf(IllegalArgumentException.class)
        );
    }

    @Test
    void acceptsInclusiveOptionBoundaries() {
        assertAll(
                () -> assertThat(DatabaseOptions.builder().queueCapacity(1).build().queueCapacity())
                        .isEqualTo(1),
                () -> assertThat(DatabaseOptions.builder().queueCapacity(1_000_000).build().queueCapacity())
                        .isEqualTo(1_000_000),
                () -> assertThat(DatabaseOptions.builder().busyTimeout(Duration.ZERO).build().busyTimeout())
                        .isEqualTo(Duration.ZERO),
                () -> assertThat(DatabaseOptions.builder()
                        .busyTimeout(Duration.ofMillis(Integer.MAX_VALUE)).build().busyTimeout())
                        .isEqualTo(Duration.ofMillis(Integer.MAX_VALUE))
        );
    }

    private static DatabaseError errorOf(CompletableFuture<?> future) {
        try {
            future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            assertThat(exception.getCause()).isInstanceOf(DatabaseException.class);
            return ((DatabaseException) exception.getCause()).error();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while awaiting a rejected submission", exception);
        } catch (TimeoutException exception) {
            throw new IllegalStateException("Rejected submission never completed", exception);
        }
        throw new IllegalStateException("Expected the submission to be rejected but it completed normally");
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Running task was never released");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the running task to be released",
                    exception);
        }
    }

    private static List<String> labels(SqliteDatabase database) {
        return database.query("SELECT label FROM notes ORDER BY id", resultSet -> resultSet.getString(1));
    }
}
