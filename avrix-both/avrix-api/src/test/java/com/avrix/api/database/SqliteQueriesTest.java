package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqliteQueriesTest {
    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT)";
    private static final String CREATE_BLOBS =
            "CREATE TABLE blobs (id INTEGER PRIMARY KEY, label TEXT, body BLOB)";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void runsAsyncOperationsInSubmissionOrder() throws Exception {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("async.db"))) {
            database.execute(CREATE_NOTES);

            CompletableFuture<Integer> first = database.executeAsync(
                    "INSERT INTO notes (label) VALUES (?)", "first");
            CompletableFuture<Integer> second = database.executeAsync(
                    "INSERT INTO notes (label) VALUES (?)", "second");
            CompletableFuture<Optional<Integer>> count =
                    database.queryValueAsync("SELECT COUNT(*) FROM notes", Integer.class);
            CompletableFuture<List<String>> labels = database.queryAsync(
                    "SELECT label FROM notes ORDER BY id", row -> row.getString(1));
            CompletableFuture<Boolean> hasRows = database.existsAsync("SELECT 1 FROM notes");
            CompletableFuture<Optional<String>> newest = database.queryOneAsync(
                    "SELECT label FROM notes ORDER BY id DESC LIMIT 1", row -> row.getString(1));

            assertThat(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(count.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).contains(2);
            assertThat(labels.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).containsExactly("first", "second");
            assertThat(hasRows.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(newest.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).contains("second");
        }
    }

    @Test
    void convertsFirstColumnToRequestedScalarTypes() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("scalars.db"))) {
            assertAll(
                    () -> assertThat(database.queryValue("SELECT 7", Integer.class)).contains(7),
                    () -> assertThat(database.queryValue("SELECT 7", int.class)).contains(7),
                    () -> assertThat(database.queryValue("SELECT 7", Long.class)).contains(7L),
                    () -> assertThat(database.queryValue("SELECT 9000000000", Long.class))
                            .contains(9_000_000_000L),
                    () -> assertThat(database.queryValue("SELECT 2.5", Double.class)).contains(2.5),
                    () -> assertThat(database.queryValue("SELECT 1", Boolean.class)).contains(true),
                    () -> assertThat(database.queryValue("SELECT 1", boolean.class)).contains(true),
                    () -> assertThat(database.queryValue("SELECT 'text'", String.class)).contains("text"),
                    () -> assertThat(database.queryValue("SELECT ?", byte[].class, new byte[]{1, 2, 3})
                            .orElseThrow()).isEqualTo(new byte[]{1, 2, 3}),
                    () -> assertThat(database.queryValue("SELECT NULL", Integer.class)).isEmpty()
            );
        }
    }

    @Test
    void queryOneReturnsEmptyForNoRowOrNullAndRejectsAdditionalRows() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("one.db"))) {
            database.execute(CREATE_NOTES);
            database.execute("INSERT INTO notes (label) VALUES (?)", "first");
            database.execute("INSERT INTO notes (label) VALUES (?)", "second");

            assertThat(database.queryOne("SELECT label FROM notes WHERE id = ?",
                    row -> row.getString(1), 404)).isEmpty();
            assertThat(database.queryOne("SELECT NULL", row -> row.getString(1))).isEmpty();

            DatabaseException failure = assertThrows(DatabaseException.class,
                    () -> database.queryOne("SELECT label FROM notes ORDER BY id", row -> row.getString(1)));

            assertThat(failure.error()).isEqualTo(DatabaseError.SQL_ERROR);
            assertThat(database.queryOne("SELECT label FROM notes ORDER BY id LIMIT 1",
                    row -> row.getString(1))).contains("first");
        }
    }

    @Test
    void existsAcceptsRowsWithNullValuesAndRejectsEmptyResults() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("exists.db"))) {
            assertThat(database.exists("SELECT NULL")).isTrue();
            assertThat(database.exists("SELECT 1 WHERE 0")).isFalse();
        }
    }

    @Test
    void capturesAsyncParametersWhenTheWorkIsQueued() throws Exception {
        byte[] payload = {1, 2, 3};
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("parameters.db"))) {
            database.execute(CREATE_BLOBS);

            CompletableFuture<Integer> insert;
            try {
                database.submit(connection -> {
                    workerStarted.countDown();
                    awaitLatch(releaseWorker);
                    return null;
                });
                assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

                insert = database.executeAsync(
                        "INSERT INTO blobs (label, body) VALUES (?, ?)", "stable", payload);
                payload[0] = 99;
                assertThat(insert).isNotDone();
            } finally {
                releaseWorker.countDown();
            }

            assertThat(insert.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(database.queryValue("SELECT label FROM blobs", String.class)).contains("stable");
            assertThat(database.queryValue("SELECT body FROM blobs", byte[].class).orElseThrow())
                    .isEqualTo(new byte[]{1, 2, 3});
        }
    }

    @Test
    void transactionSessionSeesOwnWritesAndRollsBackOnFailure() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("transaction.db"))) {
            database.execute(CREATE_NOTES);

            int visible = database.inTransaction(session -> {
                session.execute("INSERT INTO notes (label) VALUES (?)", "kept");
                List<String> labels = session.query("SELECT label FROM notes", row -> row.getString(1));
                Optional<String> single = session.queryOne("SELECT label FROM notes", row -> row.getString(1));
                Optional<Integer> count = session.queryValue("SELECT COUNT(*) FROM notes", Integer.class);
                assertAll(
                        () -> assertThat(session.exists("SELECT 1 FROM notes WHERE label = ?", "kept")).isTrue(),
                        () -> assertThat(labels).containsExactly("kept"),
                        () -> assertThat(single).contains("kept"),
                        () -> assertThat(count).contains(1)
                );
                return count.orElseThrow();
            });

            assertThat(visible).isEqualTo(1);
            assertThat(database.exists("SELECT 1 FROM notes WHERE label = ?", "kept")).isTrue();

            assertThrows(IllegalStateException.class, () -> database.inTransaction(session -> {
                session.execute("INSERT INTO notes (label) VALUES (?)", "dropped");
                assertThat(session.exists("SELECT 1 FROM notes WHERE label = ?", "dropped")).isTrue();
                throw new IllegalStateException("simulated failure");
            }));

            assertThat(database.exists("SELECT 1 FROM notes WHERE label = ?", "dropped")).isFalse();
            assertThat(database.exists("SELECT 1 FROM notes WHERE label = ?", "kept")).isTrue();
        }
    }

    @Test
    void transactionAsyncConfinesSessionToItsThreadAndRejectsStaleUse() throws Exception {
        CountDownLatch sessionStarted = new CountDownLatch(1);
        CountDownLatch releaseSession = new CountDownLatch(1);
        AtomicReference<SqlSession> captured = new AtomicReference<>();
        ExecutorService foreignThread = Executors.newSingleThreadExecutor();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("session.db"))) {
            database.execute(CREATE_NOTES);

            CompletableFuture<Integer> transaction = database.transactionAsync(session -> {
                captured.set(session);
                session.execute("INSERT INTO notes (label) VALUES (?)", "inside");
                sessionStarted.countDown();
                awaitLatch(releaseSession);
                return session.queryValue("SELECT COUNT(*) FROM notes", Integer.class).orElse(-1);
            });

            try {
                assertThat(sessionStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

                CompletableFuture<String> foreignAccess = CompletableFuture.supplyAsync(() -> {
                    try {
                        captured.get().exists("SELECT 1 FROM notes");
                        return "accepted";
                    } catch (IllegalStateException rejected) {
                        return "rejected";
                    }
                }, foreignThread);

                assertThat(foreignAccess.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo("rejected");
            } finally {
                releaseSession.countDown();
            }

            assertThat(transaction.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(database.exists("SELECT 1 FROM notes WHERE label = ?", "inside")).isTrue();

            SqlSession stale = captured.get();
            assertThatThrownBy(() -> stale.query("SELECT label FROM notes", row -> row.getString(1)))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            foreignThread.shutdownNow();
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Latch was never released");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a latch", exception);
        }
    }
}
