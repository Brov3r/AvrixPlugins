package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class SqliteWriteLoadTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(SqliteWriteLoadTest.class);
    private static final String UPSERT = "INSERT INTO %s (player_id, hits) VALUES (?, 1) "
            + "ON CONFLICT(player_id) DO UPDATE SET hits = hits + 1";
    private static final long TIMEOUT_SECONDS = 30;
    private static final long WRITE_TIMEOUT_SECONDS = 300;
    private static final int PLAYERS = 1000;
    private static final int PRODUCERS = 32;
    private static final int ROUNDS = 10;
    private static final int BATCHES_PER_ROUND = 4;
    private static final int BATCH_SIZE = 250;

    @TempDir
    Path directory;

    @Test
    void sustainsHighVolumeConcurrentBatchesWithoutLosses() throws Exception {
        Path file = directory.resolve("write-load.db");
        CyclicBarrier barrier = new CyclicBarrier(PRODUCERS);
        ConcurrentLinkedQueue<Long> latencies = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(PRODUCERS);
        long startedAt = System.nanoTime();

        try {
            try (SqliteDatabase database = SqliteDatabase.open(file)) {
                database.execute("CREATE TABLE player_updates (player_id INTEGER PRIMARY KEY, "
                        + "hits INTEGER NOT NULL)");
                String sql = UPSERT.formatted("player_updates");
                List<Future<?>> producers = new ArrayList<>();

                for (int producer = 0; producer < PRODUCERS; producer++) {
                    int probeId = producer + 1;
                    producers.add(pool.submit(() -> {
                        barrier.await(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                        int previousHits = Integer.MIN_VALUE;
                        for (int round = 0; round < ROUNDS; round++) {
                            for (int batch = 0; batch < BATCHES_PER_ROUND; batch++) {
                                int batchIndex = round * BATCHES_PER_ROUND + batch;
                                List<Integer> ids = new ArrayList<>(BATCH_SIZE);
                                for (int offset = 0; offset < BATCH_SIZE; offset++) {
                                    ids.add((batchIndex * BATCH_SIZE + offset) % PLAYERS + 1);
                                }
                                long submittedAt = System.nanoTime();
                                database.batchAsync(sql, ids, id -> new Object[]{id})
                                        .get(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                                latencies.add(System.nanoTime() - submittedAt);
                            }
                            int hits = database.queryValueAsync(
                                            "SELECT hits FROM player_updates WHERE player_id = ?",
                                            Integer.class, probeId)
                                    .get(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                                    .orElse(0);
                            assertThat(hits).isGreaterThanOrEqualTo(previousHits);
                            previousHits = hits;
                        }
                        return null;
                    }));
                }

                for (Future<?> producer : producers) {
                    producer.get(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                }
            }

            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
            List<Long> sorted = new ArrayList<>(latencies);
            sorted.sort(Long::compareTo);
            long p95Micros = percentileMicros(sorted, 95);
            long p99Micros = percentileMicros(sorted, 99);

            try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
                long actualRows = reopened.queryValue("SELECT SUM(hits) FROM player_updates", Long.class)
                        .orElse(0L);
                assertThat(actualRows).isEqualTo((long) PRODUCERS * ROUNDS * BATCHES_PER_ROUND * BATCH_SIZE);
                assertThat(reopened.queryValue("SELECT COUNT(*) FROM player_updates", Integer.class))
                        .contains(PLAYERS);
                assertThat(reopened.queryValue("SELECT MIN(hits) FROM player_updates", Integer.class))
                        .contains(320);
                assertThat(reopened.queryValue("SELECT MAX(hits) FROM player_updates", Integer.class))
                        .contains(320);

                LOGGER.info("DB_LOAD concurrent rows={} batches={} elapsedMs={} p95Micros={} p99Micros={} "
                                + "completions={}", actualRows, sorted.size(), elapsedMillis, p95Micros,
                        p99Micros, sorted.size());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void comparesIndividualSubmitsWithBatches() throws Exception {
        Path file = directory.resolve("compare.db");
        String individualSql = UPSERT.formatted("individual_writes");
        String batchSql = UPSERT.formatted("batch_writes");
        List<Integer> ids = IntStream.rangeClosed(1, PLAYERS).boxed().toList();

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute("CREATE TABLE individual_writes (player_id INTEGER PRIMARY KEY, "
                    + "hits INTEGER NOT NULL)");
            database.execute("CREATE TABLE batch_writes (player_id INTEGER PRIMARY KEY, "
                    + "hits INTEGER NOT NULL)");

            long individualStart = System.nanoTime();
            for (int id : ids) {
                database.submit(connection -> {
                    database.execute(individualSql, id);
                    return null;
                }).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
            long individualMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - individualStart);

            long batchStart = System.nanoTime();
            for (int start = 0; start < ids.size(); start += BATCH_SIZE) {
                List<Integer> chunk = ids.subList(start, start + BATCH_SIZE);
                database.batchAsync(batchSql, chunk, id -> new Object[]{id})
                        .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
            long batchMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - batchStart);

            List<String> expected = IntStream.rangeClosed(1, PLAYERS)
                    .mapToObj(id -> id + ":1")
                    .toList();
            assertThat(rows(database, "individual_writes")).isEqualTo(expected);
            assertThat(rows(database, "batch_writes")).isEqualTo(expected);

            LOGGER.info("DB_LOAD rows={} individualMicros={} batchMicros={}", expected.size(),
                    individualMicros, batchMicros);
        }
    }

    @Test
    void rejectsExactOverflowWhenTheQueueIsFull() throws Exception {
        Path file = directory.resolve("overflow.db");
        DatabaseOptions options = DatabaseOptions.builder().queueCapacity(8).build();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        ExecutorService offers = Executors.newFixedThreadPool(32);
        List<Integer> acceptedIds = new ArrayList<>();

        try {
            try (SqliteDatabase database = SqliteDatabase.open(file, options)) {
                database.execute("CREATE TABLE offers (id INTEGER PRIMARY KEY)");
                CompletableFuture<Void> blocker = database.submit(connection -> {
                    workerStarted.countDown();
                    awaitLatch(releaseWorker);
                    return null;
                });
                assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

                List<Future<Offer>> submissions = new ArrayList<>();
                for (int id = 1; id <= 32; id++) {
                    int offerId = id;
                    submissions.add(offers.submit(() -> {
                        awaitLatch(start);
                        return new Offer(offerId,
                                database.executeAsync("INSERT INTO offers (id) VALUES (?)", offerId));
                    }));
                }
                start.countDown();

                List<Offer> attempted = new ArrayList<>();
                for (Future<Offer> submission : submissions) {
                    attempted.add(submission.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                }

                List<Integer> rejectedIds = new ArrayList<>();
                CompletableFuture<Void> shutdown;
                try {
                    for (Offer offer : attempted) {
                        if (offer.future().isCompletedExceptionally()) {
                            assertThat(errorOf(offer.future())).isEqualTo(DatabaseError.QUEUE_FULL);
                            rejectedIds.add(offer.id());
                        } else {
                            acceptedIds.add(offer.id());
                        }
                    }
                    assertThat(acceptedIds).hasSize(8);
                    assertThat(rejectedIds).hasSize(24);

                    shutdown = database.closeAsync();
                    assertThat(shutdown).isNotDone();
                } finally {
                    releaseWorker.countDown();
                }

                assertThat(blocker.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNull();
                for (Offer offer : attempted) {
                    if (acceptedIds.contains(offer.id())) {
                        assertThat(offer.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
                    }
                }
                assertThat(shutdown.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNull();
            }

            List<Integer> sortedAccepted = new ArrayList<>(acceptedIds);
            sortedAccepted.sort(Integer::compareTo);
            try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
                assertThat(reopened.query("SELECT id FROM offers ORDER BY id", row -> row.getInt(1)))
                        .containsExactlyElementsOf(sortedAccepted);
                assertThat(reopened.queryValue("SELECT COUNT(*) FROM offers", Integer.class))
                        .contains(acceptedIds.size());
            }
        } finally {
            releaseWorker.countDown();
            offers.shutdownNow();
        }
    }

    private static long percentileMicros(List<Long> sortedNanos, double percentile) {
        int rank = (int) Math.ceil(percentile / 100.0 * sortedNanos.size());
        int index = Math.max(0, Math.min(sortedNanos.size() - 1, rank - 1));
        return TimeUnit.NANOSECONDS.toMicros(sortedNanos.get(index));
    }

    private static List<String> rows(SqliteDatabase database, String table) {
        return database.query("SELECT player_id, hits FROM " + table + " ORDER BY player_id",
                row -> row.getInt(1) + ":" + row.getInt(2));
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
                throw new IllegalStateException("Latch was never released");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a latch", exception);
        }
    }

    private record Offer(int id, CompletableFuture<Integer> future) {
    }
}
