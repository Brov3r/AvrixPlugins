package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SqliteQueueTest {
    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT)";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void enqueuesSecondWriteWhileFirstTransactionIsHeld() throws Exception {
        Path file = directory.resolve("queue.db");
        ExecutorService submitter = Executors.newSingleThreadExecutor();
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_NOTES);

            CompletableFuture<Integer> worker = database.submit(connection -> {
                database.execute("INSERT INTO notes (label) VALUES (?)", "first");
                int visibleRows = countNotes(database);
                workerStarted.countDown();
                try {
                    if (!releaseWorker.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("worker transaction was never released");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("worker transaction was interrupted", exception);
                }
                return visibleRows;
            });

            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<CompletableFuture<Integer>> submission = CompletableFuture.supplyAsync(
                    () -> database.submit(connection -> {
                        database.execute("INSERT INTO notes (label) VALUES (?)", "second");
                        return countNotes(database);
                    }), submitter);
            try {
                assertThat(submission.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNotDone();
            } finally {
                releaseWorker.countDown();
            }

            assertThat(submission.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .isEqualTo(2);
            assertThat(worker.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(labels(database)).containsExactly("first", "second");
        } finally {
            releaseWorker.countDown();
            submitter.shutdownNow();
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            assertThat(labels(reopened)).containsExactly("first", "second");
        }
    }

    private static List<String> labels(SqliteDatabase database) {
        return database.query("SELECT label FROM notes ORDER BY id", resultSet -> resultSet.getString(1));
    }

    private static int countNotes(SqliteDatabase database) {
        return database.query("SELECT COUNT(*) FROM notes", resultSet -> resultSet.getInt(1)).getFirst();
    }
}
