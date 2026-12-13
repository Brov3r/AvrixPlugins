package com.avrix.api.scheduler;

import com.avrix.api.database.Databases;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PersistentBudgetTest {

    private static final int OWNER_COUNT = 6;
    private static final int TASKS_PER_OWNER = 40;
    private static final int TOTAL_TASKS = OWNER_COUNT * TASKS_PER_OWNER;
    private static final int PER_OWNER_BUDGET = 16;
    private static final int GLOBAL_BUDGET = 64;
    private static final int MAX_PASSES = 100;
    private static final long TIMEOUT_SECONDS = 20;
    private static final String HANDLER_ID = "budget-handler";
    private static final String SENTINEL_ID = "barrier-sentinel";

    @TempDir
    Path directory;

    @Test
    void capsEachOwnerAndTheGlobalNumberOfPersistentRunsPerTick() throws Exception {
        List<PluginData> plugins = new ArrayList<>();
        Map<String, AtomicInteger> ownerRuns = new LinkedHashMap<>();
        Map<String, AtomicInteger> taskRuns = new ConcurrentHashMap<>();
        Map<String, PersistentScheduler> schedulers = new LinkedHashMap<>();
        AtomicBoolean nestedTickAttempted = new AtomicBoolean();

        try {
            for (int index = 0; index < OWNER_COUNT; index++) {
                String ownerId = "budget-plugin-" + index;
                PluginData plugin = pluginData(ownerId, createDirectory("owner-" + index));
                plugins.add(plugin);
                AtomicInteger runs = new AtomicInteger();
                ownerRuns.put(ownerId, runs);
                PersistentScheduler scheduler = Scheduler.get().persistent(plugin);
                schedulers.put(ownerId, scheduler);
                scheduler.register(HANDLER_ID, task -> {
                    runs.incrementAndGet();
                    taskRuns.computeIfAbsent(ownerId + '/' + task.id(), key -> new AtomicInteger())
                            .incrementAndGet();
                    if (nestedTickAttempted.compareAndSet(false, true)) {
                        SchedulerRuntime.gameTick();
                    }
                });

                List<PersistentTask> tasks = new ArrayList<>();
                for (int task = 0; task < TASKS_PER_OWNER; task++) {
                    tasks.add(PersistentTask.once("task-" + task, HANDLER_ID, ownerId, Instant.EPOCH));
                }
                tasks.add(PersistentTask.once(SENTINEL_ID, HANDLER_ID, "sentinel",
                        Instant.parse("2999-01-01T00:00:00Z")));
                assertThat(await(scheduler.scheduleAllAsync(tasks))).isEqualTo(tasks.size());
            }

            for (int pass = 0; pass < MAX_PASSES; pass++) {
                Map<String, Integer> before = snapshot(ownerRuns);

                SchedulerRuntime.gameTick();
                for (PersistentScheduler scheduler : schedulers.values()) {
                    assertThat(await(scheduler.findAsync(SENTINEL_ID))).isPresent();
                }

                Map<String, Integer> after = snapshot(ownerRuns);
                int totalDelta = total(after) - total(before);
                assertThat(totalDelta)
                        .as("persistent runs in pass %d across all owners", pass)
                        .isBetween(0, GLOBAL_BUDGET);
                for (Map.Entry<String, Integer> entry : after.entrySet()) {
                    int delta = entry.getValue() - before.get(entry.getKey());
                    assertThat(delta)
                            .as("persistent runs in pass %d for %s", pass, entry.getKey())
                            .isBetween(0, PER_OWNER_BUDGET);
                }
                if (total(after) == TOTAL_TASKS) {
                    break;
                }
            }

            assertThat(total(snapshot(ownerRuns))).isEqualTo(TOTAL_TASKS);
            ownerRuns.forEach((ownerId, runs) -> assertThat(runs)
                    .as("runs for %s", ownerId)
                    .hasValue(TASKS_PER_OWNER));
            assertThat(taskRuns).hasSize(TOTAL_TASKS);
            taskRuns.forEach((key, runs) -> assertThat(runs)
                    .as("runs of %s", key)
                    .hasValue(1));
            assertThat(nestedTickAttempted).isTrue();
        } finally {
            for (PluginData plugin : plugins) {
                Databases.closeAll(plugin);
            }
        }
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(directory.resolve(name));
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create test data directory " + name, exception);
        }
    }

    private static PluginData pluginData(String id, Path dataDirectory) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(dataDirectory));
        return data;
    }

    private static Map<String, Integer> snapshot(Map<String, AtomicInteger> counters) {
        Map<String, Integer> snapshot = new LinkedHashMap<>();
        counters.forEach((key, counter) -> snapshot.put(key, counter.get()));
        return snapshot;
    }

    private static int total(Map<String, Integer> snapshot) {
        int total = 0;
        for (int value : snapshot.values()) {
            total += value;
        }
        return total;
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
