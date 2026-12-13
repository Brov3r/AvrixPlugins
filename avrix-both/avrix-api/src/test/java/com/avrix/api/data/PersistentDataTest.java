package com.avrix.api.data;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.DatabaseOptions;
import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PersistentDataTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PersistentDataTest.class);
    private static final long TIMEOUT_SECONDS = 20;
    private static final long INCREMENT_TIMEOUT_SECONDS = 120;
    private static final int INCREMENT_THREADS = 32;
    private static final int INCREMENTS_PER_THREAD = 31_250;

    @TempDir
    Path directory;

    private SqliteDatabase database;

    @AfterEach
    void closeDatabase() {
        if (database != null) {
            database.close();
            database = null;
        }
    }

    @Test
    void isolatesScopesAndIds() throws Exception {
        DataStore store = openStore();

        PersistentData alphaOne = load(store, "alpha", "one");
        PersistentData betaOne = load(store, "beta", "one");
        PersistentData alphaTwo = load(store, "alpha", "two");
        alphaOne.set("value", 1);
        betaOne.set("value", 2);
        alphaTwo.set("value", 3);

        assertThat(alphaOne.getInt("value", -1)).isEqualTo(1);
        assertThat(betaOne.getInt("value", -1)).isEqualTo(2);
        assertThat(alphaTwo.getInt("value", -1)).isEqualTo(3);
        assertThat(store.cached("alpha", "one")).isSameAs(alphaOne);
        assertThat(store.cached("beta", "one")).isSameAs(betaOne);
        assertThat(store.cached("alpha", "two")).isSameAs(alphaTwo);
    }

    @Test
    void roundTripsTypedValuesAndFallsBackForMissingKeys() throws Exception {
        DataStore store = openStore();
        DataKey<Long> kills = DataKey.of("kills", Long.class);
        DataKey<Boolean> verified = DataKey.of("verified", Boolean.class);
        DataKey<Long> absent = DataKey.of("absent", Long.class);

        PersistentData handle = load(store, "stats", "player-one");
        handle.set("name", "Brov3r");
        handle.set("level", 12);
        handle.set(kills, 42L);
        handle.set(verified, true);

        assertThat(handle.getString("name", "")).isEqualTo("Brov3r");
        assertThat(handle.getInt("level", -1)).isEqualTo(12);
        assertThat(handle.get(kills, 0L)).isEqualTo(42L);
        assertThat(handle.get(verified, false)).isTrue();
        assertThat(handle.getString("missing", "fallback")).isEqualTo("fallback");
        assertThat(handle.getInt("missing", -5)).isEqualTo(-5);
        assertThat(handle.getLong("missing", -9L)).isEqualTo(-9L);
        assertThat(handle.get(absent, -7L)).isEqualTo(-7L);

        await(handle.flushAsync());
        PersistentData reloaded = load(reopenStore(), "stats", "player-one");

        assertThat(reloaded.getString("name", "")).isEqualTo("Brov3r");
        assertThat(reloaded.getInt("level", -1)).isEqualTo(12);
        assertThat(reloaded.get(kills, 0L)).isEqualTo(42L);
        assertThat(reloaded.get(verified, false)).isTrue();
        assertThat(reloaded.get(absent, -7L)).isEqualTo(-7L);
    }

    @Test
    void removesKeysAndClearsOnlyItsOwnScopeAndId() throws Exception {
        DataStore store = openStore();
        PersistentData target = load(store, "scope", "x");
        PersistentData sibling = load(store, "scope", "y");
        PersistentData otherScope = load(store, "other", "x");

        target.set("a", 1);
        target.set("b", 2);
        target.set("c", 3);
        sibling.set("a", 9);
        otherScope.set("a", 8);
        await(target.flushAsync());

        target.remove("a");

        assertThat(target.has("a")).isFalse();
        assertThat(target.keys()).containsExactlyInAnyOrder("b", "c");

        target.clear();

        assertThat(target.keys()).isEmpty();
        assertThat(target.has("b")).isFalse();
        assertThat(target.getInt("b", -1)).isEqualTo(-1);
        assertThat(sibling.getInt("a", -1)).isEqualTo(9);
        assertThat(otherScope.getInt("a", -1)).isEqualTo(8);

        await(target.flushAsync());
        DataStore reopened = reopenStore();

        assertThat(load(reopened, "scope", "x").keys()).isEmpty();
        assertThat(load(reopened, "scope", "y").getInt("a", -1)).isEqualTo(9);
        assertThat(load(reopened, "other", "x").getInt("a", -1)).isEqualTo(8);
    }

    @Test
    void incrementsAndDecrementsCountersDurably() throws Exception {
        DataStore store = openStore();
        PersistentData handle = load(store, "counters", "player-one");

        assertThat(handle.increment("points", 5L)).isEqualTo(5L);
        assertThat(handle.increment("points", 3L)).isEqualTo(8L);
        assertThat(handle.decrement("points", 2L)).isEqualTo(6L);
        assertThat(handle.decrement("negative", 4L)).isEqualTo(-4L);
        assertThat(handle.getLong("absent", -1L)).isEqualTo(-1L);

        await(handle.setAsync("label", "saved"));
        await(handle.incrementAsync("async", 4L));

        assertThat(handle.getString("label", "")).isEqualTo("saved");
        assertThat(handle.getLong("async", -1L)).isEqualTo(4L);

        await(handle.flushAsync());
        PersistentData reloaded = load(reopenStore(), "counters", "player-one");

        assertThat(reloaded.getLong("points", -1L)).isEqualTo(6L);
        assertThat(reloaded.getLong("negative", -1L)).isEqualTo(-4L);
        assertThat(reloaded.getString("label", "")).isEqualTo("saved");
        assertThat(reloaded.getLong("async", -1L)).isEqualTo(4L);
    }

    @Test
    void closeAsyncMakesEveryPendingChangeDurable() throws Exception {
        DataStore store = openStore();
        PersistentData handle = load(store, "close", "durable");

        handle.set("name", "durable");
        handle.set("level", 31);
        handle.increment("total", 4L);

        await(store.closeAsync());
        PersistentData reloaded = load(reopenStore(), "close", "durable");

        assertThat(reloaded.getString("name", "")).isEqualTo("durable");
        assertThat(reloaded.getInt("level", -1)).isEqualTo(31);
        assertThat(reloaded.getLong("total", -1L)).isEqualTo(4L);
    }

    @Test
    void sharesOneHandleForSimultaneousLoads() throws Exception {
        DataStore store = openStore();
        ExecutorService threads = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<CompletableFuture<PersistentData>> loads = IntStream.range(0, 16)
                    .mapToObj(index -> CompletableFuture.supplyAsync(() -> {
                        awaitLatch(start);
                        try {
                            return load(store, "shared", "id");
                        } catch (Exception exception) {
                            throw new CompletionException(exception);
                        }
                    }, threads))
                    .toList();
            start.countDown();

            PersistentData first = await(loads.getFirst());
            for (CompletableFuture<PersistentData> load : loads) {
                assertThat(await(load)).isSameAs(first);
            }
            assertThat(store.cached("shared", "id")).isSameAs(first);
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void persistsOneMillionConcurrentIncrements() throws Exception {
        DataStore store = openStore();
        PersistentData handle = load(store, "load", "counter");
        ExecutorService threads = Executors.newFixedThreadPool(INCREMENT_THREADS);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<CompletableFuture<Void>> workers = IntStream.range(0, INCREMENT_THREADS)
                    .mapToObj(index -> CompletableFuture.runAsync(() -> {
                        awaitLatch(start);
                        for (int count = 0; count < INCREMENTS_PER_THREAD; count++) {
                            handle.increment("total", 1L);
                        }
                    }, threads))
                    .toList();

            long startedNanos = System.nanoTime();
            start.countDown();

            CompletableFuture<?>[] pending = workers.toArray(CompletableFuture<?>[]::new);
            CompletableFuture.allOf(pending).get(INCREMENT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(handle.getLong("total", -1L)).isEqualTo(1_000_000L);
            await(handle.flushAsync());

            long elapsedMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startedNanos);
            LOGGER.info("DATA_LOAD increments=1000000 threads=32 elapsedMicros={}", elapsedMicros);
        } finally {
            threads.shutdownNow();
        }

        PersistentData reloaded = load(reopenStore(), "load", "counter");

        assertThat(reloaded.getLong("total", -1L)).isEqualTo(1_000_000L);
    }

    @Test
    void keepsChangesMadeWhileAFlushIsInFlight() throws Exception {
        DataStore store = openStore();
        PersistentData handle = load(store, "flush", "flight");
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        try {
            handle.set("state", "before");
            database.submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Void> inFlight = handle.flushAsync();
            handle.set("state", "after");
            releaseWorker.countDown();

            await(inFlight);
            await(handle.flushAsync());
        } finally {
            releaseWorker.countDown();
        }

        PersistentData reloaded = load(reopenStore(), "flush", "flight");

        assertThat(reloaded.getString("state", "")).isEqualTo("after");
    }

    @Test
    void retriesARejectedFlushWithoutLosingChanges() throws Exception {
        database = SqliteDatabase.open(directory.resolve("bounded.db"),
                DatabaseOptions.builder().queueCapacity(1).build());
        DataStore store = new DataStore(database);
        PersistentData handle = load(store, "flush", "rejected");
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        CountDownLatch pendingRan = new CountDownLatch(1);

        try {
            handle.set("value", 41);
            handle.set("retained", 57);
            database.submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            database.submit(connection -> {
                pendingRan.countDown();
                return null;
            });

            CompletableFuture<Void> rejected = handle.flushAsync();
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> await(rejected));

            Throwable cause = failure.getCause();
            while (cause instanceof CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            assertThat(cause).isInstanceOf(DatabaseException.class);
            assertThat(((DatabaseException) cause).error()).isEqualTo(DatabaseError.QUEUE_FULL);

            handle.set("value", 43);
        } finally {
            releaseWorker.countDown();
        }

        awaitLatch(pendingRan);
        await(handle.flushAsync());
        PersistentData reloaded = load(reopenStore("bounded.db"), "flush", "rejected");

        assertThat(reloaded.getInt("value", -1)).isEqualTo(43);
        assertThat(reloaded.getInt("retained", -1)).isEqualTo(57);
    }

    private DataStore openStore() {
        return openStore("data.db");
    }

    private DataStore openStore(String fileName) {
        database = SqliteDatabase.open(directory.resolve(fileName));
        return new DataStore(database);
    }

    private DataStore reopenStore() {
        return reopenStore("data.db");
    }

    private DataStore reopenStore(String fileName) {
        closeDatabase();
        return openStore(fileName);
    }

    private static PersistentData load(DataStore store, String scope, String id) throws Exception {
        return await(store.load(scope, id));
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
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
