package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqliteBatchTest {
    private static final String CREATE_ITEMS =
            "CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT UNIQUE)";
    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT)";
    private static final String CREATE_BLOBS =
            "CREATE TABLE blobs (id INTEGER PRIMARY KEY, label TEXT, body BLOB)";
    private static final String CREATE_PAIRS =
            "CREATE TABLE pairs (id INTEGER PRIMARY KEY, left_value TEXT, right_value TEXT)";
    private static final long TIMEOUT_SECONDS = 10;
    private static final int ROW_LIMIT = 4096;

    @TempDir
    Path directory;

    @Test
    void batchesRowsAcrossChunksInOrder() {
        List<Integer> rows = IntStream.range(0, 600).boxed().toList();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("chunks.db"))) {
            database.execute(CREATE_ITEMS);

            int[] counts = database.batch("INSERT OR IGNORE INTO items (id, label) VALUES (?, ?)", rows,
                    index -> new Object[]{index + 1, label(index)});

            assertThat(counts).hasSize(rows.size());
            assertThat(counts[0]).isEqualTo(1);
            assertThat(counts[100]).isZero();
            assertThat(counts[200]).isZero();
            assertThat(counts[255]).isEqualTo(1);
            assertThat(counts[256]).isEqualTo(1);
            assertThat(counts[511]).isEqualTo(1);
            assertThat(counts[512]).isEqualTo(1);
            assertThat(counts[599]).isEqualTo(1);
            assertThat(database.queryValue("SELECT COUNT(*) FROM items", Integer.class))
                    .contains(rows.size() - 5);
        }
    }

    @Test
    void bindsMappedRowsAndNullParameters() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("nulls.db"))) {
            database.execute(CREATE_NOTES);

            int[] counts = database.batch("INSERT INTO notes (id, label) VALUES (?, ?)",
                    List.of(new Object[]{1, "alpha"}, new Object[]{2, null}));

            assertThat(counts).containsExactly(1, 1);
            assertThat(database.exists("SELECT 1 FROM notes WHERE label IS NULL")).isTrue();
            assertThat(database.queryOne("SELECT label FROM notes WHERE id = ?",
                    row -> row.getString(1), 1)).contains("alpha");
        }
    }

    @Test
    void rejectsBindingsThatDoNotMatchThePlaceholders() {
        String sql = "INSERT INTO pairs (id, left_value, right_value) VALUES (?, ?, ?)";

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("bindings.db"))) {
            database.execute(CREATE_PAIRS);

            DatabaseException shortRow = assertThrows(DatabaseException.class,
                    () -> database.batch(sql, List.of(
                            new Object[]{1, "first", "inherited"},
                            new Object[]{2, "second"})));
            DatabaseException longRow = assertThrows(DatabaseException.class,
                    () -> database.batch(sql, List.<Object[]>of(new Object[]{3, "third", "value", "extra"})));

            assertThat(shortRow.error()).isEqualTo(DatabaseError.SQL_ERROR);
            assertThat(longRow.error()).isEqualTo(DatabaseError.SQL_ERROR);
            assertThat(database.exists("SELECT 1 FROM pairs")).isFalse();
        }
    }

    @Test
    void rollsBackWholeBatchOnLateUniqueViolationAndKeepsWorking() throws Exception {
        List<Integer> rows = IntStream.range(0, 600).boxed().toList();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("late-unique.db"))) {
            database.execute(CREATE_ITEMS);

            CompletableFuture<int[]> failing = database.batchAsync(
                    "INSERT INTO items (id, label) VALUES (?, ?)", rows,
                    index -> new Object[]{index + 1, index == 599 ? "item-0" : "item-" + index});

            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> failing.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertThat(failure.getCause()).isInstanceOf(DatabaseException.class);
            assertThat(database.exists("SELECT 1 FROM items")).isFalse();

            CompletableFuture<int[]> following = database.batchAsync(
                    "INSERT INTO items (id, label) VALUES (?, ?)",
                    List.<Object[]>of(new Object[]{1, "item-0"}));
            assertThat(following.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).containsExactly(1);
            assertThat(database.queryValue("SELECT COUNT(*) FROM items", Integer.class)).contains(1);
        }
    }

    @Test
    void snapshotsQueuedBatchRowsAndBlobValues() throws Exception {
        byte[] payload = {1, 2, 3};
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("snapshot.db"))) {
            database.execute(CREATE_BLOBS);
            List<Object[]> rows = new ArrayList<>(List.<Object[]>of(new Object[]{"stable", payload}));

            CompletableFuture<int[]> batch;
            try {
                database.submit(connection -> {
                    workerStarted.countDown();
                    awaitLatch(releaseWorker);
                    return null;
                });
                assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

                batch = database.batchAsync("INSERT INTO blobs (label, body) VALUES (?, ?)", rows);
                rows.clear();
                payload[0] = 99;
                assertThat(batch).isNotDone();
            } finally {
                releaseWorker.countDown();
            }

            assertThat(batch.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).containsExactly(1);
            assertThat(database.queryValue("SELECT label FROM blobs", String.class)).contains("stable");
            assertThat(database.queryValue("SELECT body FROM blobs", byte[].class).orElseThrow())
                    .isEqualTo(new byte[]{1, 2, 3});
        }
    }

    @Test
    void sessionBatchesJoinTheOuterTransaction() {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("session-batch.db"))) {
            database.execute(CREATE_NOTES);

            assertThrows(IllegalStateException.class, () -> database.inTransaction(session -> {
                session.batch("INSERT INTO notes (label) VALUES (?)", List.of(
                        new Object[]{"first"}, new Object[]{"second"}));
                assertThat(session.exists("SELECT 1 FROM notes")).isTrue();
                throw new IllegalStateException("simulated rollback");
            }));

            assertThat(database.exists("SELECT 1 FROM notes")).isFalse();

            database.inTransaction(session -> {
                session.batch("INSERT INTO notes (label) VALUES (?)", List.of("committed"),
                        label -> new Object[]{label});
                session.batch("INSERT INTO notes (label) VALUES (?)",
                        List.<Object[]>of(new Object[]{"object-row"}));
                return 0;
            });

            assertThat(database.query("SELECT label FROM notes ORDER BY id", row -> row.getString(1)))
                    .containsExactly("committed", "object-row");
        }
    }

    @Test
    void rejectsBatchesAboveTheRowLimit() {
        List<Object[]> rows = IntStream.rangeClosed(0, ROW_LIMIT)
                .mapToObj(index -> new Object[]{"row-" + index}).toList();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("limit.db"))) {
            database.execute(CREATE_NOTES);
            assertThat(rows).hasSize(ROW_LIMIT + 1);

            assertThrows(IllegalArgumentException.class,
                    () -> database.batch("INSERT INTO notes (label) VALUES (?)", rows));

            assertThat(database.exists("SELECT 1 FROM notes")).isFalse();
        }
    }

    private static String label(int index) {
        return index % 100 == 0 ? "shared" : "item-" + index;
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
