package io.github.brov3r.citizens.network;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link Audience}.
 */
class AudienceTest {
    /**
     * Verifies that a reconnect replaces the old observer with the new connection and starts a fresh snapshot window.
     */
    @Test
    void reconnectSwitchesConnectionAndResetsSnapshotWindow() {
        Audience<String> audience = new Audience<>(250L);
        List<String> events = new ArrayList<>();
        assertTrue(audience.sync(List.of("old-connection"), token -> {
            events.add("join:" + token);
            return true;
        }, token -> events.add("leave:" + token)));
        audience.markSnapshot("old-connection", 1_000L);
        assertFalse(audience.trySnapshot("old-connection", 1_100L));

        assertTrue(audience.sync(List.of("new-connection"), token -> {
            events.add("join:" + token);
            return true;
        }, token -> events.add("leave:" + token)));

        assertEquals(List.of("join:old-connection", "leave:old-connection", "join:new-connection"), events);
        assertFalse(audience.contains("old-connection"));
        assertTrue(audience.contains("new-connection"));
        assertEquals(1, audience.size());
        assertTrue(audience.trySnapshot("new-connection", 1_200L));
    }

    /**
     * Verifies that two observers are independent and removing one leaves the other untouched.
     */
    @Test
    void tracksTwoWatchersIndependently() {
        Audience<String> audience = new Audience<>(250L);
        List<String> joined = new ArrayList<>();
        List<String> left = new ArrayList<>();
        audience.sync(List.of("first", "second"), token -> {
            joined.add(token);
            return true;
        }, token -> left.add(token));
        assertEquals(List.of("first", "second"), joined);
        assertTrue(left.isEmpty());
        assertEquals(2, audience.size());

        audience.sync(List.of("first"), token -> {
            joined.add(token);
            return true;
        }, token -> left.add(token));
        assertEquals(List.of("second"), left);
        assertEquals(List.of("first", "second"), joined);
        assertEquals(1, audience.size());
        assertTrue(audience.contains("first"));
        assertFalse(audience.contains("second"));
    }

    /**
     * Verifies that duplicate split-screen candidates spawn an observer only once across passes.
     */
    @Test
    void deduplicatesSplitScreenCandidatesAndSpawnsOnce() {
        Audience<String> audience = new Audience<>(250L);
        List<String> joins = new ArrayList<>();
        List<String> leaves = new ArrayList<>();
        assertTrue(audience.sync(List.of("connection", "connection", "connection"), token -> {
            joins.add(token);
            return true;
        }, token -> leaves.add(token)));
        assertEquals(List.of("connection"), joins);
        assertTrue(leaves.isEmpty());
        assertEquals(1, audience.size());

        assertFalse(audience.sync(List.of("connection", "connection"), token -> {
            joins.add(token);
            return true;
        }, token -> leaves.add(token)));
        assertEquals(List.of("connection"), joins);
        assertTrue(leaves.isEmpty());
        assertEquals(1, audience.size());
    }

    /**
     * Verifies that a failed join is not tracked and does not block another observer.
     */
    @Test
    void failedJoinDoesNotTrackObserverOrBlockOthers() {
        Audience<String> audience = new Audience<>(250L);
        List<String> joins = new ArrayList<>();
        assertTrue(audience.sync(List.of("broken", "working"), token -> {
            joins.add(token);
            return !"broken".equals(token);
        }, token -> {
        }));
        assertEquals(List.of("broken", "working"), joins);
        assertFalse(audience.contains("broken"));
        assertTrue(audience.contains("working"));
        assertEquals(1, audience.size());

        assertTrue(audience.sync(List.of("broken", "working"), token -> {
            joins.add(token);
            return true;
        }, token -> {
        }));
        assertEquals(List.of("broken", "working", "broken"), joins);
        assertTrue(audience.contains("broken"));
        assertEquals(2, audience.size());
    }

    /**
     * Verifies that snapshot rate limiting is per observer and allows a timed retry after the interval.
     */
    @Test
    void rateLimitsSnapshotsPerObserverAndAllowsTimedRetry() {
        Audience<String> audience = new Audience<>(250L);
        assertTrue(audience.trySnapshot("first", 1_000L));
        assertFalse(audience.trySnapshot("first", 1_249L));
        assertTrue(audience.trySnapshot("second", 1_001L));
        assertFalse(audience.trySnapshot("second", 1_250L));
        assertTrue(audience.trySnapshot("first", 1_250L));
        assertTrue(audience.trySnapshot("second", 1_251L));
    }

    /**
     * Verifies that dropping a stale observer forgets membership and its snapshot window.
     */
    @Test
    void dropForgetsObserverAndSnapshotWindow() {
        Audience<String> audience = new Audience<>(250L);
        audience.sync(List.of("stale"), token -> true, token -> {
        });
        assertTrue(audience.trySnapshot("stale", 1_000L));
        assertFalse(audience.trySnapshot("stale", 1_100L));

        assertTrue(audience.drop("stale"));
        assertFalse(audience.drop("stale"));
        assertTrue(audience.isEmpty());
        assertTrue(audience.trySnapshot("stale", 1_100L));
    }

    /**
     * Verifies that a negative snapshot interval is rejected.
     */
    @Test
    void rejectsNegativeSnapshotInterval() {
        assertThrows(IllegalArgumentException.class, () -> new Audience<>(-1L));
    }
}
