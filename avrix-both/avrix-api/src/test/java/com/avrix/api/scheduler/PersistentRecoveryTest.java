package com.avrix.api.scheduler;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies recovery after a failed store open, fair paging of due work, SQLite-compatible identifier
 * ordering and reservation rotation across more handlers than one page.
 */
class PersistentRecoveryTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final Duration ONE_SECOND = Duration.ofSeconds(1);
    private static final Duration FIVE_SECONDS = Duration.ofSeconds(5);
    private static final long TIMEOUT_SECONDS = 20L;
    private static final int CLAIM_BUDGET = 16;
    private static final int PAGE_LIMIT = 64;
    private static final int MAX_TICKS = 20;
    private static final String RECOVERY_HANDLER = "recovery-handler";
    private static final String BUSY_HANDLER = "busy-handler";
    private static final String READY_HANDLER = "ready-handler";
    private static final String READY_ID = "b";

    @TempDir
    Path directory;

    private final List<PluginData> plugins = new ArrayList<>();
    private final List<PersistentScheduler> schedulers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (PersistentScheduler scheduler : schedulers) {
            scheduler.close();
        }
        for (PluginData plugin : plugins) {
            Databases.closeAll(plugin);
        }
    }

    @Test
    void failedOpenIsReplacedWhenTheDataDirectoryBecomesAvailable() throws Exception {
        PluginData plugin = mock(PluginData.class);
        when(plugin.id()).thenReturn("recovery-plugin");
        when(plugin.getDataDirectory()).thenReturn(Optional.empty());
        plugins.add(plugin);

        PersistentScheduler failed = Scheduler.get().persistent(plugin);
        schedulers.add(failed);
        CompletableFuture<Void> failedReady = failed.readyAsync();
        ExecutionException failure = assertThrows(ExecutionException.class, () -> await(failedReady));
        assertThat(failure.getCause()).isInstanceOf(DatabaseException.class);
        assertThat(((DatabaseException) failure.getCause()).error()).isEqualTo(DatabaseError.UNAVAILABLE);

        Path available = createDirectory("recovered");
        when(plugin.getDataDirectory()).thenReturn(Optional.of(available));

        PersistentScheduler recovered = Scheduler.get().persistent(plugin);
        schedulers.add(recovered);
        assertThat(recovered).isNotSameAs(failed);
        await(recovered.readyAsync());
        assertThat(Scheduler.get().persistent(plugin)).isSameAs(recovered);

        AtomicInteger runs = new AtomicInteger();
        recovered.register(RECOVERY_HANDLER, task -> runs.incrementAndGet());
        assertThat(await(recovered.scheduleAsync(
                PersistentTask.once("recovered-job", RECOVERY_HANDLER, "", Instant.EPOCH)))).isTrue();
        assertThat(runUntil(recovered, CLAIM_BUDGET, runs, 1, "recovered-job")).isEqualTo(1);
        assertThat(runs).hasValue(1);
        assertThat(await(recovered.findAsync("recovered-job"))).isEmpty();

        assertThat(failedReady.isCompletedExceptionally()).isTrue();
        ExecutionException stillFailed = assertThrows(ExecutionException.class, () -> await(failedReady));
        assertThat(stillFailed.getCause()).isInstanceOf(DatabaseException.class);
        assertThat(((DatabaseException) stillFailed.getCause()).error()).isEqualTo(DatabaseError.UNAVAILABLE);
    }

    @Test
    void aDueTaskIsClaimedInTheFirstPageBehindAFullBacklog() throws Exception {
        PluginData plugin = pluginData("reservation-plugin", createDirectory("reservation"));
        AtomicLong clock = new AtomicLong(START.plusSeconds(10).toEpochMilli());
        PersistentScheduler scheduler = newScheduler(plugin, clock);

        List<PersistentTask> tasks = new ArrayList<>();
        for (int index = 0; index < PAGE_LIMIT; index++) {
            tasks.add(PersistentTask.repeating(String.format("a-%02d", index), BUSY_HANDLER, "",
                    START, ONE_SECOND, MissedRunPolicy.CATCH_UP));
        }
        tasks.add(PersistentTask.repeating(READY_ID, READY_HANDLER, "", START, FIVE_SECONDS,
                MissedRunPolicy.CATCH_UP));
        assertThat(await(scheduler.scheduleAllAsync(tasks))).isEqualTo(tasks.size());

        AtomicInteger busyRuns = new AtomicInteger();
        List<Instant> readyRuns = new ArrayList<>();
        scheduler.register(BUSY_HANDLER, task -> busyRuns.incrementAndGet());
        scheduler.register(READY_HANDLER, task -> readyRuns.add(task.scheduledAt()));

        int processed = scheduler.tick(CLAIM_BUDGET);
        await(scheduler.findAsync(READY_ID));
        int claimedAtFirstReady = -1;
        int attempts = 0;
        while (readyRuns.isEmpty() && attempts < MAX_TICKS) {
            processed += scheduler.tick(CLAIM_BUDGET);
            if (!readyRuns.isEmpty()) {
                claimedAtFirstReady = processed;
            }
            await(scheduler.findAsync(READY_ID));
            attempts++;
        }
        assertThat(readyRuns).isNotEmpty();
        assertThat(claimedAtFirstReady).isBetween(1, PAGE_LIMIT);

        while (readyRuns.size() < 2 && attempts < MAX_TICKS) {
            processed += scheduler.tick(CLAIM_BUDGET);
            await(scheduler.findAsync(READY_ID));
            attempts++;
        }

        assertThat(readyRuns).containsExactly(START, START.plus(FIVE_SECONDS));
        assertThat(await(scheduler.findAsync(READY_ID))).hasValueSatisfying(task ->
                assertThat(task.scheduledAt()).isEqualTo(START.plus(FIVE_SECONDS).plus(FIVE_SECONDS)));
        assertThat(busyRuns.get()).isGreaterThan(0);
    }

    @Test
    void crossHandlerNearestOrdersUnicodeIdsLikeSqlite() throws Exception {
        String privateUse = "\uE000";
        String supplementary = "\uD800\uDC00";

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("unicode-order.db"))) {
            PersistentTaskStore store = new PersistentTaskStore(database);
            assertThat(await(store.scheduleAll(List.of(
                    PersistentTask.once(supplementary, "alpha", "", START),
                    PersistentTask.once(privateUse, "beta", "", START))))).isEqualTo(2);

            List<String> sqliteOrder = database.query(
                    "SELECT id FROM persistent_tasks ORDER BY available_at, id", row -> row.getString("id"));
            List<String> nearestOrder = await(store.nearest(List.of("alpha", "beta"), 10)).stream()
                    .map(stored -> stored.task().id())
                    .toList();

            assertThat(sqliteOrder).containsExactly(privateUse, supplementary);
            assertThat(nearestOrder).containsExactlyElementsOf(sqliteOrder);
        }
    }

    @Test
    void nearestPageRotatesReservationsAcrossMoreHandlersThanThePageLimit() throws Exception {
        int handlerCount = PAGE_LIMIT + 1;

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("rotation.db"))) {
            PersistentTaskStore store = new PersistentTaskStore(database);
            List<String> handlers = new ArrayList<>();
            List<PersistentTask> tasks = new ArrayList<>();
            for (int index = 0; index < handlerCount; index++) {
                String handler = String.format("handler-%02d", index);
                handlers.add(handler);
                for (int task = 0; task < 2; task++) {
                    tasks.add(PersistentTask.once(String.format("task-%02d-%d", index, task), handler,
                            "", START));
                }
            }
            assertThat(await(store.scheduleAll(tasks))).isEqualTo(tasks.size());

            List<String> firstPage = await(store.nearest(handlers, PAGE_LIMIT, START.toEpochMilli(), 0))
                    .stream()
                    .map(stored -> stored.task().handlerId())
                    .distinct()
                    .toList();
            // More handlers than one page advance the cursor by the page size, so the next page
            // starts with the handler that the first page could not reserve.
            List<String> secondPage = await(store.nearest(handlers, PAGE_LIMIT, START.toEpochMilli(),
                    PAGE_LIMIT)).stream()
                    .map(stored -> stored.task().handlerId())
                    .distinct()
                    .toList();
            List<String> rotated = new ArrayList<>(handlers.subList(PAGE_LIMIT, handlerCount));
            rotated.addAll(handlers.subList(0, PAGE_LIMIT - 1));

            assertThat(firstPage).containsExactlyInAnyOrderElementsOf(handlers.subList(0, PAGE_LIMIT));
            assertThat(secondPage).containsExactlyInAnyOrderElementsOf(rotated);
        }
    }

    private PersistentScheduler newScheduler(PluginData plugin, AtomicLong clock) throws Exception {
        PersistentScheduler scheduler = new PersistentScheduler(plugin, clock::get);
        schedulers.add(scheduler);
        await(scheduler.readyAsync());
        return scheduler;
    }

    private static int runUntil(PersistentScheduler scheduler, int budget, AtomicInteger runs, int expected,
                                String... ids) throws Exception {
        int processed = 0;
        for (int attempt = 0; attempt < MAX_TICKS && runs.get() < expected; attempt++) {
            processed += scheduler.tick(budget);
            for (String id : ids) {
                await(scheduler.findAsync(id));
            }
        }
        return processed;
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(directory.resolve(name));
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create test data directory " + name, exception);
        }
    }

    private PluginData pluginData(String id, Path dataDirectory) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(dataDirectory));
        plugins.add(data);
        return data;
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
