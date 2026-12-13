package com.avrix.api.scheduler;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for the pure timing rules of {@link PersistentTask} and {@link TaskTiming}.
 */
@DisplayName("Persistent task timing")
class TaskTimingTest {

    private static final Instant DUE = Instant.ofEpochMilli(1_000);
    private static final Duration STEP = Duration.ofMillis(100);

    @Test
    @DisplayName("Should build a one-shot task with a zero interval and no next occurrence")
    void buildsOneShotTaskWithoutNextOccurrence() {
        PersistentTask task = PersistentTask.once("backup", "backup-handler", "{\"full\":true}", DUE);

        assertThat(task.id()).isEqualTo("backup");
        assertThat(task.handlerId()).isEqualTo("backup-handler");
        assertThat(task.payload()).isEqualTo("{\"full\":true}");
        assertThat(task.scheduledAt()).isEqualTo(DUE);
        assertThat(task.interval()).isZero();
        assertThat(TaskTiming.next(task, 0)).isNull();
        assertThat(TaskTiming.next(task, Long.MAX_VALUE)).isNull();
    }

    @Test
    @DisplayName("Should reject blank identifiers and null arguments")
    void rejectsBlankIdentifiersAndNullArguments() {
        assertThatThrownBy(() -> PersistentTask.once(" ", "handler", "payload", DUE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersistentTask.once("id", "\t", "payload", DUE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersistentTask.once(null, "handler", "payload", DUE))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PersistentTask.once("id", null, "payload", DUE))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PersistentTask.once("id", "handler", null, DUE))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PersistentTask.once("id", "handler", "payload", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", DUE, null,
                MissedRunPolicy.SKIP))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", DUE, STEP, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Should truncate scheduled times to whole milliseconds for both factories")
    void truncatesScheduledTimesToWholeMilliseconds() {
        Instant justOver = DUE.plusNanos(999_999);
        Instant overOneMillisecond = DUE.plusNanos(1_500_000);
        Instant justUnder = DUE.minusNanos(1);

        assertThat(PersistentTask.once("id", "handler", "payload", justOver).scheduledAt()).isEqualTo(DUE);
        assertThat(PersistentTask.once("id", "handler", "payload", overOneMillisecond).scheduledAt())
                .isEqualTo(DUE.plusMillis(1));
        assertThat(PersistentTask.once("id", "handler", "payload", justUnder).scheduledAt())
                .isEqualTo(DUE.minusMillis(1));

        assertThat(PersistentTask.repeating("id", "handler", "payload", justOver, STEP, MissedRunPolicy.SKIP)
                .scheduledAt()).isEqualTo(DUE);
        assertThat(PersistentTask.repeating("id", "handler", "payload", overOneMillisecond, STEP,
                MissedRunPolicy.SKIP).scheduledAt()).isEqualTo(DUE.plusMillis(1));
        assertThat(PersistentTask.repeating("id", "handler", "payload", justUnder, STEP, MissedRunPolicy.SKIP)
                .scheduledAt()).isEqualTo(DUE.minusMillis(1));
    }

    @Test
    @DisplayName("Should reject the out-of-range maximum instant")
    void rejectsOutOfRangeMaximumInstant() {
        assertThatThrownBy(() -> PersistentTask.once("id", "handler", "payload", Instant.MAX))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", Instant.MAX, STEP,
                MissedRunPolicy.SKIP))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should accept only positive whole-millisecond repeating intervals")
    void acceptsOnlyPositiveWholeMillisecondIntervals() {
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", DUE, Duration.ZERO,
                MissedRunPolicy.RUN_ONCE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", DUE, Duration.ofMillis(-100),
                MissedRunPolicy.RUN_ONCE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", DUE, Duration.ofNanos(1),
                MissedRunPolicy.RUN_ONCE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersistentTask.repeating("id", "handler", "payload", DUE,
                Duration.ofNanos(1_500_000), MissedRunPolicy.RUN_ONCE))
                .isInstanceOf(IllegalArgumentException.class);

        PersistentTask task = PersistentTask.repeating("id", "handler", "payload", DUE, Duration.ofSeconds(1),
                MissedRunPolicy.RUN_ONCE);
        assertThat(task.interval()).isEqualTo(Duration.ofSeconds(1));
        assertThat(task.policy()).isEqualTo(MissedRunPolicy.RUN_ONCE);
    }

    @Test
    @DisplayName("Should advance catch-up tasks by exactly one interval")
    void advancesCatchUpTaskByOneInterval() {
        PersistentTask task = repeating(MissedRunPolicy.CATCH_UP);

        assertThat(TaskTiming.next(task, DUE.toEpochMilli())).isEqualTo(1_100L);
        assertThat(TaskTiming.next(task, 1_000_000)).isEqualTo(1_100L);
    }

    @Test
    @DisplayName("Should align skip and run-once tasks strictly after the later of now and due")
    void alignsSkipAndRunOnceTasksStrictlyAfterNow() {
        PersistentTask skip = repeating(MissedRunPolicy.SKIP);
        PersistentTask runOnce = repeating(MissedRunPolicy.RUN_ONCE);

        assertThat(TaskTiming.next(skip, 5_000)).isEqualTo(5_100L);
        assertThat(TaskTiming.next(skip, 5_050)).isEqualTo(5_100L);
        assertThat(TaskTiming.next(skip, 5_101)).isEqualTo(5_200L);
        assertThat(TaskTiming.next(runOnce, 5_000)).isEqualTo(5_100L);
        assertThat(TaskTiming.next(runOnce, 5_050)).isEqualTo(5_100L);
    }

    @Test
    @DisplayName("Should keep the original alignment without drifting between calls")
    void keepsAlignmentWithoutDrifting() {
        PersistentTask task = PersistentTask.repeating("id", "handler", "payload", DUE,
                Duration.ofMillis(300), MissedRunPolicy.SKIP);

        assertThat(TaskTiming.next(task, 2_000)).isEqualTo(2_200L);
        assertThat(TaskTiming.next(task, 2_200)).isEqualTo(2_500L);
        assertThat(TaskTiming.next(task, 2_450)).isEqualTo(2_500L);
    }

    @Test
    @DisplayName("Should keep alignment across negative timestamps and long downtime")
    void keepsAlignmentForNegativeTimestampsAndLongDowntime() {
        PersistentTask negative = PersistentTask.repeating("id", "handler", "payload",
                Instant.ofEpochMilli(-1_000), STEP, MissedRunPolicy.SKIP);
        assertThat(TaskTiming.next(negative, -950)).isEqualTo(-900L);
        assertThat(TaskTiming.next(negative, -1_000)).isEqualTo(-900L);

        PersistentTask downtime = PersistentTask.repeating("id", "handler", "payload",
                Instant.ofEpochMilli(-1_000), STEP, MissedRunPolicy.SKIP);
        assertThat(TaskTiming.next(downtime, 1_000_000_000_000L)).isEqualTo(1_000_000_000_100L);
    }

    @Test
    @DisplayName("Should align from the minimum epoch without overflowing during subtraction")
    void alignsFromMinimumEpochWithoutOverflow() {
        PersistentTask task = PersistentTask.repeating("id", "handler", "payload",
                Instant.ofEpochMilli(Long.MIN_VALUE), Duration.ofMillis(10), MissedRunPolicy.RUN_ONCE);

        assertThat(TaskTiming.next(task, 0)).isEqualTo(2L);
    }

    @Test
    @DisplayName("Should return null when the next occurrence overflows")
    void returnsNullWhenNextOccurrenceOverflows() {
        PersistentTask catchUp = repeatingNearMaximum(MissedRunPolicy.CATCH_UP);
        PersistentTask skip = repeatingNearMaximum(MissedRunPolicy.SKIP);
        PersistentTask runOnce = repeatingNearMaximum(MissedRunPolicy.RUN_ONCE);

        assertThat(TaskTiming.next(catchUp, Long.MAX_VALUE)).isNull();
        assertThat(TaskTiming.next(skip, Long.MAX_VALUE)).isNull();
        assertThat(TaskTiming.next(runOnce, Long.MAX_VALUE)).isNull();

        PersistentTask withinRange = PersistentTask.repeating("id", "handler", "payload",
                Instant.ofEpochMilli(Long.MAX_VALUE - 150), STEP, MissedRunPolicy.CATCH_UP);
        assertThat(TaskTiming.next(withinRange, Long.MAX_VALUE)).isEqualTo(Long.MAX_VALUE - 50);
    }

    @Test
    @DisplayName("Should skip only SKIP tasks due strictly before startup")
    void skipsOnlyOverdueSkipTasksBeforeStartup() {
        PersistentTask skip = repeating(MissedRunPolicy.SKIP);

        assertThat(TaskTiming.skip(skip, 1_001)).isTrue();
        assertThat(TaskTiming.skip(skip, 1_000)).isFalse();
        assertThat(TaskTiming.skip(skip, 999)).isFalse();
        assertThat(TaskTiming.skip(repeating(MissedRunPolicy.CATCH_UP), 2_000)).isFalse();
        assertThat(TaskTiming.skip(repeating(MissedRunPolicy.RUN_ONCE), 2_000)).isFalse();
    }

    private static PersistentTask repeating(MissedRunPolicy policy) {
        return PersistentTask.repeating("id", "handler", "payload", DUE, STEP, policy);
    }

    private static PersistentTask repeatingNearMaximum(MissedRunPolicy policy) {
        return PersistentTask.repeating("id", "handler", "payload",
                Instant.ofEpochMilli(Long.MAX_VALUE - 50), STEP, policy);
    }
}
