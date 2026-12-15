package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.api.CitizenActivity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for completion callback tracking in {@link ActivityTimeline}.
 */
class ActivityCompletionTest {
    /**
     * Verifies that expiration exposes only the completion callback belonging to each expired activity.
     */
    @Test
    void expirationCarriesOnlyMatchingCompletion() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        AtomicInteger firstRuns = new AtomicInteger();
        AtomicInteger thirdRuns = new AtomicInteger();
        Runnable firstCompleted = firstRuns::incrementAndGet;
        Runnable thirdCompleted = thirdRuns::incrementAndGet;
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(first, CitizenActivity.WAVE, 500L, 1_000L, firstCompleted));
        assertTrue(timeline.play(second, CitizenActivity.NOD, 500L, 1_000L));
        assertTrue(timeline.play(third, CitizenActivity.CLAP, 500L, 1_000L, thirdCompleted));
        assertTrue(timeline.expire(1_499L).isEmpty());

        List<ActivityTimeline.ExpiredActivity> expired = timeline.expire(1_500L);
        assertEquals(3, expired.size());
        assertEquals(first, expired.get(0).id());
        assertSame(firstCompleted, expired.get(0).completed());
        assertEquals(second, expired.get(1).id());
        assertNull(expired.get(1).completed());
        assertEquals(third, expired.get(2).id());
        assertSame(thirdCompleted, expired.get(2).completed());
        assertEquals(0, firstRuns.get());
        assertEquals(0, thirdRuns.get());
        assertFalse(timeline.performing(first));
        assertFalse(timeline.performing(second));
        assertFalse(timeline.performing(third));
        assertTrue(timeline.expire(1_500L).isEmpty());
    }

    /**
     * Verifies that explicit cancellation discards the stored completion callback.
     */
    @Test
    void cancellationDiscardsCompletion() {
        UUID id = UUID.randomUUID();
        AtomicInteger runs = new AtomicInteger();
        Runnable completed = runs::incrementAndGet;
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(id, CitizenActivity.WAVE, 500L, 1_000L, completed));
        assertTrue(timeline.stop(id));
        assertFalse(timeline.performing(id));
        assertTrue(timeline.expire(2_000L).isEmpty());
        assertEquals(0, runs.get());
    }

    /**
     * Verifies that a rejected replacement keeps the original completion callback.
     */
    @Test
    void rejectedReplacementKeepsOriginalCompletion() {
        UUID id = UUID.randomUUID();
        AtomicInteger originalRuns = new AtomicInteger();
        AtomicInteger replacementRuns = new AtomicInteger();
        Runnable original = originalRuns::incrementAndGet;
        Runnable replacement = replacementRuns::incrementAndGet;
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(id, CitizenActivity.WAVE, 500L, 1_000L, original));
        assertFalse(timeline.play(id, CitizenActivity.NOD, 500L, 1_100L, replacement));
        assertEquals(CitizenActivity.WAVE, timeline.activity(id));

        List<ActivityTimeline.ExpiredActivity> expired = timeline.expire(1_500L);
        assertEquals(1, expired.size());
        assertEquals(id, expired.get(0).id());
        assertEquals(CitizenActivity.WAVE, expired.get(0).activity());
        assertSame(original, expired.get(0).completed());
        assertEquals(0, originalRuns.get());
        assertEquals(0, replacementRuns.get());
    }

    /**
     * Verifies that an earlier deadline added after a later one expires without waiting for the later one.
     */
    @Test
    void expiresEarlierDeadlineAddedAfterLaterOne() {
        UUID later = UUID.randomUUID();
        UUID earlier = UUID.randomUUID();
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(later, CitizenActivity.WAVE, 5_000L, 1_000L));
        assertTrue(timeline.play(earlier, CitizenActivity.NOD, 250L, 1_000L));
        assertTrue(timeline.expire(1_249L).isEmpty());

        List<ActivityTimeline.ExpiredActivity> firstExpired = timeline.expire(1_250L);
        assertEquals(1, firstExpired.size());
        assertEquals(earlier, firstExpired.get(0).id());
        assertTrue(timeline.performing(later));
        assertTrue(timeline.expire(5_999L).isEmpty());

        List<ActivityTimeline.ExpiredActivity> secondExpired = timeline.expire(6_000L);
        assertEquals(1, secondExpired.size());
        assertEquals(later, secondExpired.get(0).id());
    }

    /**
     * Verifies that removing the earliest deadline still expires the remaining activity on time.
     */
    @Test
    void removalOfEarliestDeadlineStillExpiresRemaining() {
        UUID earliest = UUID.randomUUID();
        UUID remaining = UUID.randomUUID();
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(earliest, CitizenActivity.WAVE, 250L, 1_000L));
        assertTrue(timeline.play(remaining, CitizenActivity.NOD, 1_000L, 1_000L));
        assertTrue(timeline.stop(earliest));
        assertTrue(timeline.expire(1_999L).isEmpty());
        assertTrue(timeline.performing(remaining));

        List<ActivityTimeline.ExpiredActivity> expired = timeline.expire(2_000L);
        assertEquals(1, expired.size());
        assertEquals(remaining, expired.get(0).id());
        assertFalse(timeline.performing(remaining));
    }

    /**
     * Verifies that clearing or emptying the timeline resets scheduling for newer activities.
     */
    @Test
    void clearAndRescheduleUseNewDeadline() {
        UUID id = UUID.randomUUID();
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(id, CitizenActivity.WAVE, 250L, 1_000L));
        timeline.clear();
        assertTrue(timeline.expire(1_250L).isEmpty());

        assertTrue(timeline.play(id, CitizenActivity.NOD, 250L, 2_000L));
        assertTrue(timeline.stop(id));
        assertTrue(timeline.expire(2_250L).isEmpty());

        assertTrue(timeline.play(id, CitizenActivity.CLAP, 500L, 3_000L));
        assertTrue(timeline.expire(3_249L).isEmpty());
        List<ActivityTimeline.ExpiredActivity> expired = timeline.expire(3_500L);
        assertEquals(1, expired.size());
        assertEquals(id, expired.get(0).id());
        assertEquals(CitizenActivity.CLAP, expired.get(0).activity());
    }

    /**
     * Verifies that resetting the timeline discards stored completion callbacks.
     */
    @Test
    void clearDiscardsCompletion() {
        UUID id = UUID.randomUUID();
        AtomicInteger runs = new AtomicInteger();
        Runnable completed = runs::incrementAndGet;
        ActivityTimeline timeline = new ActivityTimeline();

        assertTrue(timeline.play(id, CitizenActivity.WAVE, 500L, 1_000L, completed));
        timeline.clear();
        assertTrue(timeline.expire(2_000L).isEmpty());
        assertEquals(0, runs.get());
    }
}
