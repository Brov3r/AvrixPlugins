package com.avrix.api.scheduler;

import com.avrix.api.data.Data;
import com.avrix.api.data.PersistentData;
import com.avrix.api.database.Databases;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration coverage for the durable scheduler backed by the plugin's shared storage file.
 */
class PersistentSchedulerTest {

    private static final long TIMEOUT_SECONDS = 20L;
    private static final int MAX_ATTEMPTS = 30;
    private static final int RUN_BUDGET = 64;
    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final Duration TEN_SECONDS = Duration.ofSeconds(10);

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
    void persistentIsReusedPerPluginAndDetachesOnCloseAll() throws Exception {
        PluginData plugin = pluginData("reuse-plugin", "reuse");
        PersistentScheduler first = Scheduler.get().persistent(plugin);
        schedulers.add(first);

        assertThat(Scheduler.get().persistent(plugin)).isSameAs(first);
        await(first.readyAsync());
        assertThat(await(first.scheduleAsync(PersistentTask.once("job", "handler", "", START)))).isTrue();

        Databases.closeAll(plugin);

        assertThat(first.tick(10)).isZero();
        PersistentScheduler reopened = Scheduler.get().persistent(plugin);
        schedulers.add(reopened);
        assertThat(reopened).isNotSameAs(first);
        await(reopened.readyAsync());
        assertThat(await(reopened.findAsync("job"))).isPresent();
    }

    @Test
    void scheduleKeepsTheFirstTaskForAnIdAndBatchCountsOnlyNewRows() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("idempotent-plugin", "idempotent"), clock);

        assertThat(await(scheduler.scheduleAsync(PersistentTask.once("job", "handler", "first", START)))).isTrue();
        assertThat(await(scheduler.scheduleAsync(PersistentTask.once("job", "handler", "second", START)))).isFalse();
        assertThat(await(scheduler.scheduleAllAsync(List.of(
                PersistentTask.once("job", "handler", "third", START),
                PersistentTask.once("second", "handler", "payload", START))))).isEqualTo(1);

        assertThat(await(scheduler.findAsync("job"))).hasValueSatisfying(
                task -> assertThat(task.payload()).isEqualTo("first"));
        assertThat(await(scheduler.findAsync("second"))).isPresent();
    }

    @Test
    void reopenedTaskWaitsForItsHandlerAndRunsOnceOnTheCallingThread() throws Exception {
        PluginData plugin = pluginData("reopen-plugin", "reopen");
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler first = newScheduler(plugin, clock);
        assertThat(await(first.scheduleAsync(PersistentTask.once("job", "handler", "payload", START)))).isTrue();
        first.close();

        PersistentScheduler reopened = newScheduler(plugin, clock);
        assertThat(await(reopened.findAsync("job"))).isPresent();
        assertThat(reopened.tick(10)).isZero();
        assertThat(await(reopened.findAsync("job"))).isPresent();

        AtomicInteger runs = new AtomicInteger();
        AtomicReference<String> payload = new AtomicReference<>();
        AtomicReference<Thread> callbackThread = new AtomicReference<>();
        reopened.register("handler", task -> {
            runs.incrementAndGet();
            payload.set(task.payload());
            callbackThread.set(Thread.currentThread());
        });

        assertThat(runUntil(reopened, 10, runs, 1, "job")).isEqualTo(1);
        assertThat(runs).hasValue(1);
        assertThat(payload).hasValue("payload");
        assertThat(callbackThread.get()).isSameAs(Thread.currentThread());
        assertThat(await(reopened.findAsync("job"))).isEmpty();
    }

    @Test
    void persistentTasksAndDataCoexistInTheSharedStorageFile() throws Exception {
        PluginData plugin = pluginData("coexist-plugin", "coexist");
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(plugin, clock);

        PersistentData server = await(Data.loadServerAsync(plugin));
        server.set("marker", 7);
        assertThat(await(scheduler.scheduleAsync(PersistentTask.once("job", "handler", "", START)))).isTrue();
        await(scheduler.findAsync("job"));
        scheduler.close();
        Databases.closeAll(plugin);

        PersistentScheduler reopened = newScheduler(plugin, clock);
        assertThat(await(Data.loadServerAsync(plugin)).getInt("marker", 0)).isEqualTo(7);
        assertThat(await(reopened.findAsync("job"))).isPresent();
    }

    @Test
    void tasksAreVisibleOnlyToTheirOwningPlugin() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler alpha = newScheduler(pluginData("isolation-alpha", "alpha"), clock);
        PersistentScheduler beta = newScheduler(pluginData("isolation-beta", "beta"), clock);

        assertThat(await(alpha.scheduleAsync(PersistentTask.once("alpha-job", "handler", "", START)))).isTrue();
        await(alpha.findAsync("alpha-job"));
        assertThat(await(beta.findAsync("alpha-job"))).isEmpty();

        AtomicInteger alphaRuns = new AtomicInteger();
        AtomicInteger betaRuns = new AtomicInteger();
        alpha.register("handler", task -> alphaRuns.incrementAndGet());
        beta.register("handler", task -> betaRuns.incrementAndGet());

        assertThat(beta.tick(10)).isZero();
        assertThat(betaRuns).hasValue(0);
        assertThat(runUntil(alpha, 10, alphaRuns, 1, "alpha-job")).isEqualTo(1);
        assertThat(alphaRuns).hasValue(1);
    }

    @Test
    void aTaskWithoutItsHandlerDoesNotStarveRegisteredTasks() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("late-handler-plugin", "late-handler"), clock);
        assertThat(await(scheduler.scheduleAllAsync(List.of(
                PersistentTask.once("late", "late-handler", "", START),
                PersistentTask.once("ready", "ready-handler", "", START))))).isEqualTo(2);

        AtomicInteger readyRuns = new AtomicInteger();
        AtomicInteger lateRuns = new AtomicInteger();
        scheduler.register("ready-handler", task -> readyRuns.incrementAndGet());

        assertThat(runUntil(scheduler, 10, readyRuns, 1, "late", "ready")).isEqualTo(1);
        assertThat(readyRuns).hasValue(1);
        assertThat(await(scheduler.findAsync("late"))).isPresent();

        scheduler.register("late-handler", task -> lateRuns.incrementAndGet());
        assertThat(runUntil(scheduler, 10, lateRuns, 1, "late")).isEqualTo(1);
        assertThat(lateRuns).hasValue(1);
    }

    @Test
    void rescheduleAndCancelControlTheNextInvocation() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("move-plugin", "move"), clock);
        assertThat(await(scheduler.scheduleAsync(
                PersistentTask.once("moved", "handler", "", START.plusMillis(1))))).isTrue();
        assertThat(await(scheduler.scheduleAsync(
                PersistentTask.once("cancelled", "handler", "", START.plusMillis(1))))).isTrue();

        AtomicInteger runs = new AtomicInteger();
        scheduler.register("handler", task -> runs.incrementAndGet());
        prefetch(scheduler, "moved", "cancelled");

        assertThat(await(scheduler.rescheduleAsync("moved", START.plusMillis(1_000)))).isTrue();
        assertThat(await(scheduler.cancelAsync("cancelled"))).isTrue();
        assertThat(await(scheduler.findAsync("cancelled"))).isEmpty();
        assertThat(await(scheduler.findAsync("moved"))).hasValueSatisfying(
                task -> assertThat(task.scheduledAt()).isEqualTo(START.plusMillis(1_000)));

        clock.set(START.plusMillis(1).toEpochMilli());
        assertThat(scheduler.tick(10)).isZero();
        drain(scheduler, "moved", "cancelled");
        assertThat(runs).hasValue(0);

        clock.set(START.plusMillis(1_000).toEpochMilli());
        assertThat(runUntil(scheduler, 10, runs, 1, "moved")).isEqualTo(1);
        await(scheduler.findAsync("moved"));
        assertThat(runs).hasValue(1);
    }

    @Test
    void aTickNeverRunsMoreTasksThanItsBudget() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("budget-plugin", "budget"), clock);
        assertThat(await(scheduler.scheduleAllAsync(List.of(
                PersistentTask.once("a", "handler", "", START),
                PersistentTask.once("b", "handler", "", START),
                PersistentTask.once("c", "handler", "", START))))).isEqualTo(3);

        AtomicInteger runs = new AtomicInteger();
        scheduler.register("handler", task -> runs.incrementAndGet());

        int reached = 0;
        for (int attempt = 0; attempt < MAX_ATTEMPTS && runs.get() < 3; attempt++) {
            int before = runs.get();
            int processed = scheduler.tick(1);
            int delta = runs.get() - before;
            assertThat(processed).isBetween(0, 1);
            assertThat(delta).isBetween(0, 1);
            drain(scheduler, "a", "b", "c");
            reached = runs.get();
        }

        assertThat(reached).isEqualTo(3);
        assertThat(runs).hasValue(3);
        assertThat(scheduler.tick(1)).isZero();
        assertThat(runs).hasValue(3);
        for (String id : List.of("a", "b", "c")) {
            assertThat(await(scheduler.findAsync(id))).isEmpty();
        }
    }

    @Test
    void aFailingHandlerDoesNotStopOtherTasks() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("failure-plugin", "failure"), clock);
        assertThat(await(scheduler.scheduleAllAsync(List.of(
                PersistentTask.once("a", "handler", "", START),
                PersistentTask.once("b", "handler", "", START))))).isEqualTo(2);

        AtomicInteger runs = new AtomicInteger();
        scheduler.register("handler", task -> {
            if (task.id().equals("a")) {
                throw new IllegalStateException("expected test failure");
            }
            runs.incrementAndGet();
        });
        assertThat(runUntil(scheduler, 10, runs, 1, "a", "b")).isEqualTo(2);
        assertThat(runs).hasValue(1);
        assertThat(await(scheduler.findAsync("b"))).isEmpty();
        assertThat(await(scheduler.findAsync("a"))).isPresent();
    }

    @Test
    void skipDropsRunsThatBecameDueBeforeStartup() throws Exception {
        AtomicLong clock = new AtomicLong(START.plusSeconds(25).toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("skip-start-plugin", "skip-start"), clock);
        assertThat(await(scheduler.scheduleAsync(PersistentTask.repeating(
                "repeat", "handler", "", START, TEN_SECONDS, MissedRunPolicy.SKIP)))).isTrue();

        AtomicInteger runs = new AtomicInteger();
        scheduler.register("handler", task -> runs.incrementAndGet());
        assertThat(runUntilProcessed(scheduler, 1, "repeat")).isEqualTo(1);

        assertThat(runs).hasValue(0);
        assertThat(await(scheduler.findAsync("repeat"))).hasValueSatisfying(
                task -> assertThat(task.scheduledAt()).isEqualTo(START.plusSeconds(30)));
    }

    @Test
    void skipRunsLateRepeatsAndKeepsTheFixedSchedule() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("skip-late-plugin", "skip-late"), clock);
        assertThat(await(scheduler.scheduleAsync(PersistentTask.repeating(
                "repeat", "handler", "", START, TEN_SECONDS, MissedRunPolicy.SKIP)))).isTrue();

        AtomicInteger runs = new AtomicInteger();
        scheduler.register("handler", task -> runs.incrementAndGet());
        clock.set(START.plusSeconds(25).toEpochMilli());
        assertThat(runUntilProcessed(scheduler, 1, "repeat")).isEqualTo(1);

        assertThat(runs).hasValue(1);
        assertThat(await(scheduler.findAsync("repeat"))).hasValueSatisfying(
                task -> assertThat(task.scheduledAt()).isEqualTo(START.plusSeconds(30)));

        clock.set(START.plusSeconds(30).toEpochMilli());
        assertThat(runUntil(scheduler, 1, runs, 2, "repeat")).isEqualTo(1);
        assertThat(runs).hasValue(2);
        assertThat(await(scheduler.findAsync("repeat"))).hasValueSatisfying(
                task -> assertThat(task.scheduledAt()).isEqualTo(START.plusSeconds(40)));
    }

    @Test
    void catchUpRunsEveryMissedOccurrenceAcrossBoundedTicks() throws Exception {
        AtomicLong clock = new AtomicLong(START.toEpochMilli());
        PersistentScheduler scheduler = newScheduler(pluginData("catch-up-plugin", "catch-up"), clock);
        assertThat(await(scheduler.scheduleAsync(PersistentTask.repeating(
                "repeat", "handler", "", START, TEN_SECONDS, MissedRunPolicy.CATCH_UP)))).isTrue();

        AtomicInteger runs = new AtomicInteger();
        scheduler.register("handler", task -> runs.incrementAndGet());
        clock.set(START.plusSeconds(25).toEpochMilli());

        assertThat(runUntil(scheduler, 1, runs, 3, "repeat")).isEqualTo(3);
        assertThat(runs).hasValue(3);
        assertThat(await(scheduler.findAsync("repeat"))).hasValueSatisfying(
                task -> assertThat(task.scheduledAt()).isEqualTo(START.plusSeconds(30)));
    }

    private PersistentScheduler newScheduler(PluginData plugin, AtomicLong clock) throws Exception {
        PersistentScheduler scheduler = new PersistentScheduler(plugin, clock::get);
        schedulers.add(scheduler);
        await(scheduler.readyAsync());
        return scheduler;
    }

    private static void prefetch(PersistentScheduler scheduler, String... ids) throws Exception {
        scheduler.tick(RUN_BUDGET);
        drain(scheduler, ids);
    }

    private static int runUntil(PersistentScheduler scheduler, int budget, AtomicInteger runs, int expected,
                                String... ids) throws Exception {
        int processed = 0;
        for (int attempt = 0; attempt < MAX_ATTEMPTS && runs.get() < expected; attempt++) {
            processed += scheduler.tick(budget);
            drain(scheduler, ids);
        }
        return processed;
    }

    private static int runUntilProcessed(PersistentScheduler scheduler, int budget, String... ids) throws Exception {
        int processed = 0;
        for (int attempt = 0; attempt < MAX_ATTEMPTS && processed == 0; attempt++) {
            processed = scheduler.tick(budget);
            drain(scheduler, ids);
        }
        return processed;
    }

    private static void drain(PersistentScheduler scheduler, String... ids) throws Exception {
        for (String id : ids) {
            await(scheduler.findAsync(id));
        }
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(directory.resolve(name));
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create test data directory " + name, exception);
        }
    }

    private PluginData pluginData(String id, String folder) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(createDirectory(folder)));
        plugins.add(data);
        return data;
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
