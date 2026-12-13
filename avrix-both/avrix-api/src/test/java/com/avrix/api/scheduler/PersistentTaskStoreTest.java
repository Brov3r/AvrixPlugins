package com.avrix.api.scheduler;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class PersistentTaskStoreTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PersistentTaskStoreTest.class);
    private static final Instant BASE = Instant.parse("2030-01-01T00:00:00Z");
    private static final long TIMEOUT_SECONDS = 30;
    private static final long LOAD_TIMEOUT_SECONDS = 300;
    private static final int TASKS = 100_000;
    private static final int BATCH_SIZE = 4_000;
    private static final int NEAREST_LIMIT = 64;
    private static final int HIDDEN_TASKS = 2_000;
    private static final String HIDDEN_HANDLER = "hidden";

    @TempDir
    Path directory;

    @Test
    void loadsHundredThousandBatchedTasksAndServesBoundedNearestAfterReopen() throws Exception {
        Path file = directory.resolve("scheduler-load.db");
        long insertMillis;

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            PersistentTaskStore store = new PersistentTaskStore(database);
            long insertStartedNanos = System.nanoTime();
            int inserted = 0;
            for (int start = 0; start < TASKS; start += BATCH_SIZE) {
                List<PersistentTask> batch = new ArrayList<>(BATCH_SIZE);
                for (int offset = 0; offset < BATCH_SIZE; offset++) {
                    int index = start + offset;
                    batch.add(PersistentTask.once(taskId(index), handler(index), "payload-" + index,
                            BASE.plusSeconds(index)));
                }
                int accepted = awaitLong(store.scheduleAll(batch));
                assertThat(accepted).isEqualTo(BATCH_SIZE);
                inserted += accepted;
            }
            insertMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - insertStartedNanos);
            assertThat(inserted).isEqualTo(TASKS);

            // The hidden backlog is due earlier than every registered task, so a query that limits
            // before filtering by handler would leak unregistered rows or return too few rows.
            List<PersistentTask> hidden = new ArrayList<>(HIDDEN_TASKS);
            for (int index = 0; index < HIDDEN_TASKS; index++) {
                hidden.add(PersistentTask.once("hidden-" + index, HIDDEN_HANDLER, "hidden",
                        BASE.minusSeconds(3_600).plusMillis(index)));
            }
            assertThat(awaitLong(store.scheduleAll(hidden))).isEqualTo(HIDDEN_TASKS);
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            PersistentTaskStore store = new PersistentTaskStore(reopened);
            List<String> handlers = List.of("alpha", "beta");

            long nearestStartedNanos = System.nanoTime();
            List<PersistentTaskStore.Stored> nearest = awaitLong(store.nearest(handlers, NEAREST_LIMIT));
            long nearest64Micros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - nearestStartedNanos);

            List<String> expectedIds = new ArrayList<>(NEAREST_LIMIT);
            List<Instant> expectedTimes = new ArrayList<>(NEAREST_LIMIT);
            List<Long> expectedMillis = new ArrayList<>(NEAREST_LIMIT);
            for (int index = 0; index < NEAREST_LIMIT; index++) {
                expectedIds.add(taskId(index));
                expectedTimes.add(BASE.plusSeconds(index));
                expectedMillis.add(BASE.toEpochMilli() + index * 1_000L);
            }

            assertThat(nearest).hasSize(NEAREST_LIMIT);
            assertThat(nearest.stream().map(stored -> stored.task().id()).toList())
                    .containsExactlyElementsOf(expectedIds);
            assertThat(nearest).extracting(PersistentTaskStore.Stored::availableMillis)
                    .containsExactlyElementsOf(expectedMillis);
            assertThat(nearest).extracting(stored -> stored.task().scheduledAt())
                    .containsExactlyElementsOf(expectedTimes);
            assertThat(nearest.stream().map(stored -> stored.task().handlerId()).distinct().toList())
                    .containsExactlyInAnyOrder("alpha", "beta");

            Optional<PersistentTask> last = await(store.find(taskId(TASKS - 1)));
            assertThat(last).isPresent();
            assertThat(last.orElseThrow().payload()).isEqualTo("payload-" + (TASKS - 1));

            List<PersistentTaskStore.Stored> hiddenNearest = await(store.nearest(List.of(HIDDEN_HANDLER), 5));
            assertThat(hiddenNearest.stream().map(stored -> stored.task().id()).toList())
                    .containsExactly("hidden-0", "hidden-1", "hidden-2", "hidden-3", "hidden-4");
            assertThat(hiddenNearest.getFirst().availableMillis())
                    .isLessThan(nearest.getFirst().availableMillis());

            LOGGER.info("TASK_LOAD tasks={} insertMs={} nearest64Us={}", TASKS, insertMillis, nearest64Micros);
        }
    }

    @Test
    void ignoresOldAcknowledgementAfterReschedule() throws Exception {
        long rescheduled = BASE.plusSeconds(3_600).toEpochMilli();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("reschedule.db"))) {
            PersistentTaskStore store = new PersistentTaskStore(database);
            assertThat(await(store.schedule(PersistentTask.once("quest", "alpha", "v1", BASE)))).isTrue();

            PersistentTaskStore.Stored stale = await(store.nearest(List.of("alpha"), 10)).getFirst();
            assertThat(stale.token()).isNotBlank();
            assertThat(stale.availableMillis()).isEqualTo(BASE.toEpochMilli());

            // The queued reschedule is applied before the next lookup on the same store queue.
            store.reschedule("quest", rescheduled);
            PersistentTask moved = await(store.find("quest")).orElseThrow();
            assertThat(moved.scheduledAt()).isEqualTo(Instant.ofEpochMilli(rescheduled));

            complete(store, new PersistentTaskStore.Completion(stale, null, false));

            assertThat(await(store.find("quest"))).isPresent();
            PersistentTaskStore.Stored current = await(store.nearest(List.of("alpha"), 10)).getFirst();
            assertThat(current.task().payload()).isEqualTo("v1");
            assertThat(current.availableMillis()).isEqualTo(rescheduled);
        }
    }

    @Test
    void ignoresOldAcknowledgementAfterCancelAndRecreate() throws Exception {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("recreate.db"))) {
            PersistentTaskStore store = new PersistentTaskStore(database);
            assertThat(await(store.schedule(PersistentTask.once("quest", "alpha", "v1", BASE)))).isTrue();
            PersistentTaskStore.Stored stale = await(store.nearest(List.of("alpha"), 10)).getFirst();

            // The queued cancel is applied before the following lookup that waits for it.
            store.cancel("quest");
            assertThat(await(store.find("quest"))).isEmpty();

            assertThat(await(store.schedule(PersistentTask.once("quest", "alpha", "v2", BASE)))).isTrue();
            PersistentTaskStore.Stored recreated = await(store.nearest(List.of("alpha"), 10)).getFirst();
            assertThat(recreated.task().payload()).isEqualTo("v2");
            assertThat(recreated.availableMillis()).isEqualTo(BASE.toEpochMilli());

            complete(store, new PersistentTaskStore.Completion(stale, null, false));

            PersistentTask survivor = await(store.find("quest")).orElseThrow();
            assertThat(survivor.payload()).isEqualTo("v2");
            assertThat(await(store.nearest(List.of("alpha"), 10)).getFirst().task().payload())
                    .isEqualTo("v2");
        }
    }

    @Test
    void retryPushesAvailabilityWithoutChangingIntendedDue() throws Exception {
        long retryAt = BASE.plusSeconds(60).toEpochMilli();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("retry.db"))) {
            PersistentTaskStore store = new PersistentTaskStore(database);
            assertThat(await(store.schedule(PersistentTask.once("retry", "beta", "first", BASE)))).isTrue();
            assertThat(await(store.schedule(
                    PersistentTask.once("later", "beta", "second", BASE.plusSeconds(1))))).isTrue();

            PersistentTaskStore.Stored stored = await(store.nearest(List.of("beta"), 10)).getFirst();
            assertThat(stored.task().id()).isEqualTo("retry");

            complete(store, new PersistentTaskStore.Completion(stored, retryAt, true));

            PersistentTask retried = await(store.find("retry")).orElseThrow();
            assertThat(retried.scheduledAt()).isEqualTo(BASE);

            List<PersistentTaskStore.Stored> nearest = await(store.nearest(List.of("beta"), 10));
            assertThat(nearest.stream().map(entry -> entry.task().id()).toList())
                    .containsExactly("later", "retry");
            assertThat(nearest.getLast().availableMillis()).isEqualTo(retryAt);
            assertThat(nearest.getLast().task().scheduledAt()).isEqualTo(BASE);
        }
    }

    private static String taskId(int index) {
        return "task-" + index;
    }

    private static String handler(int index) {
        return index % 2 == 0 ? "alpha" : "beta";
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static <T> T awaitLong(CompletableFuture<T> future) throws Exception {
        return future.get(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static void complete(PersistentTaskStore store, PersistentTaskStore.Completion completion)
            throws Exception {
        await(store.complete(List.of(completion)));
    }
}
