package io.github.brov3r.survivex.player;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies overlap, checkpoint and reconnect accounting of the online session tracker.
 */
class SessionsTest {

    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final long HOUR = TimeUnit.HOURS.toNanos(1);

    @Test
    void duplicateSlotsOfOneAccountCountOnce() {
        AtomicLong clock = new AtomicLong();
        Sessions sessions = new Sessions(clock::get);

        sessions.connect("Alice");
        sessions.connect("ALICE");
        assertTrue(sessions.isActive("alice"));

        clock.addAndGet(2 * HOUR);
        assertEquals(2 * HOUR, sessions.totalNanos("alice"));

        sessions.disconnect("alice");
        assertEquals(2 * HOUR, sessions.totalNanos("alice"));

        sessions.disconnect("ALICE");
        clock.addAndGet(HOUR);
        assertEquals(2 * HOUR, sessions.totalNanos("alice"));
        assertFalse(sessions.isActive("alice"));
    }

    @Test
    void checkpointIncludesRunningSessionWithoutDoubleCounting() {
        AtomicLong clock = new AtomicLong();
        Sessions sessions = new Sessions(clock::get);

        sessions.connect("Alice");
        clock.addAndGet(30 * MINUTE);
        Map<String, Long> first = sessions.checkpoint();
        assertEquals(30 * MINUTE, first.get("alice").longValue());

        clock.addAndGet(30 * MINUTE);
        assertEquals(HOUR, sessions.totalNanos("alice"));
        Map<String, Long> second = sessions.checkpoint();
        assertEquals(HOUR, second.get("alice").longValue());

        sessions.disconnect("alice");
        assertEquals(HOUR, sessions.totalNanos("alice"));
    }

    @Test
    void reconnectAddsOnlyTimeSpentOnline() {
        AtomicLong clock = new AtomicLong();
        Sessions sessions = new Sessions(clock::get);

        sessions.connect("Alice");
        clock.addAndGet(HOUR);
        sessions.disconnect("alice");

        clock.addAndGet(2 * HOUR);

        sessions.connect("alice");
        clock.addAndGet(30 * MINUTE);
        sessions.disconnect("alice");

        assertEquals(HOUR + 30 * MINUTE, sessions.totalNanos("alice"));
        assertEquals(HOUR + 30 * MINUTE, sessions.checkpoint().get("alice").longValue());
    }

    @Test
    void checkpointActiveReturnsOnlyOnlineAccountsWithFractionalElapsedTime() {
        long storedAlice = 2 * HOUR;
        Map<String, Long> stored = new HashMap<>();
        for (int index = 0; index < 10_000; index++) {
            stored.put("offline-" + index, HOUR);
        }
        stored.put("alice", storedAlice);

        AtomicLong clock = new AtomicLong();
        Sessions sessions = new Sessions(clock::get);
        sessions.restore(stored);
        sessions.connect("Alice");

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(1_500));
        Map<String, Long> first = sessions.checkpointActive();
        assertEquals(1, first.size());
        assertEquals(storedAlice + TimeUnit.MILLISECONDS.toNanos(1_500),
                first.get("alice").longValue());
        assertFalse(first.containsKey("offline-0"));

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(500));
        Map<String, Long> second = sessions.checkpointActive();
        assertEquals(1, second.size());
        assertEquals(storedAlice + TimeUnit.SECONDS.toNanos(2), second.get("alice").longValue());

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(2_500));
        sessions.disconnect("alice");
        assertTrue(sessions.checkpointActive().isEmpty());
        assertEquals(storedAlice + TimeUnit.MILLISECONDS.toNanos(4_500), sessions.totalNanos("alice"));
        assertEquals(HOUR, sessions.totalNanos("offline-0"));
    }
}
