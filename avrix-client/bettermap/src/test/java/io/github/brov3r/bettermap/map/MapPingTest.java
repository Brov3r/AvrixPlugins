package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapPingTest {
    @Test
    void encodesReadablePayload() {
        assertEquals("[BM1:abcd1234] Ping 10600,9800", MapPing.encode("abcd1234", 10600, 9800));
    }

    @Test
    void parsesEncodedPayload() {
        MapPing.Parsed parsed = MapPing.parse("[BM1:abcd1234] Ping 10600,9800");

        assertNotNull(parsed);
        assertEquals("abcd1234", parsed.id());
        assertEquals(10600, parsed.x());
        assertEquals(9800, parsed.y());
    }

    @Test
    void parsesBoundaryCoordinates() {
        MapPing.Parsed zero = MapPing.parse(MapPing.encode("00000000", 0, 0));
        MapPing.Parsed largest = MapPing.parse(MapPing.encode("ffffffff", Integer.MAX_VALUE, Integer.MAX_VALUE));

        assertNotNull(zero);
        assertEquals(0, zero.x());
        assertEquals(0, zero.y());
        assertNotNull(largest);
        assertEquals(Integer.MAX_VALUE, largest.x());
        assertEquals(Integer.MAX_VALUE, largest.y());
    }

    @Test
    void rejectsMalformedOrExtendedPayloads() {
        List<String> invalid = List.of(
                "[BM1:abcd123] Ping 10600,9800",
                "[BM1:abcd12345] Ping 10600,9800",
                "[BM1:ABCD1234] Ping 10600,9800",
                "[BM1:abcd123g] Ping 10600,9800",
                "[BM2:abcd1234] Ping 10600,9800",
                "[BM1:abcd1234] ping 10600,9800",
                "[BM1:abcd1234] Ping 10600, 9800",
                "[BM1:abcd1234] Ping 010600,9800",
                "[BM1:abcd1234] Ping -1,9800",
                "[BM1:abcd1234] Ping 10600",
                "[BM1:abcd1234] Ping 10600,",
                "[BM1:abcd1234] Ping ,9800",
                "[BM1:abcd1234] Ping 10600,9800,0",
                "[BM1:abcd1234] Ping 2147483648,0",
                "[BM1:abcd1234] Ping 10600,9800 ",
                " [BM1:abcd1234] Ping 10600,9800",
                "[BM1:abcd1234] Ping 10600,9800 extra",
                "[BM1:abcd1234] Ping 10600,9800\n",
                "");
        assertNull(MapPing.parse(null));
        for (String text : invalid) {
            assertNull(MapPing.parse(text), text);
        }
    }

    @Test
    void rejectsInvalidEncodeArguments() {
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode(null, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode("abcd123", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode("abcd12345", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode("ABCD1234", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode("abcd123g", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode("abcd1234", -1, 2));
        assertThrows(IllegalArgumentException.class, () -> MapPing.encode("abcd1234", 1, -1));
    }

    @Test
    void ignoresDuplicateAuthorAndIdWhileActive() {
        MapPing.Cache cache = new MapPing.Cache();
        Point first = new Point(100.0, 200.0);
        long now = 1_000L;

        assertTrue(cache.add("alice", "abcd1234", first, now, true));
        assertFalse(cache.add("alice", "abcd1234", new Point(300.0, 400.0), now + 1L, true));

        List<MapPing> active = cache.active(now + 2L, entry -> true);
        assertEquals(1, active.size());
        assertEquals("alice", active.getFirst().author());
        assertEquals(first, active.getFirst().point());
        assertEquals(now + MapPing.LIFETIME_NANOS, active.getFirst().expiresAt());
    }

    @Test
    void allowsSameIdForDifferentAuthorAndDifferentIdForSameAuthor() {
        MapPing.Cache cache = new MapPing.Cache();
        Point point = new Point(10.0, 20.0);

        assertTrue(cache.add("alice", "abcd1234", point, 0L, true));
        assertTrue(cache.add("bob", "abcd1234", point, 0L, true));
        assertTrue(cache.add("alice", "abcd1235", point, 0L, false));

        assertEquals(3, cache.active(1L, entry -> true).size());
    }

    @Test
    void expiresPingsAfterFifteenSeconds() {
        MapPing.Cache cache = new MapPing.Cache();
        long now = 5_000L;
        long expiresAt = now + MapPing.LIFETIME_NANOS;

        assertTrue(cache.add("alice", "abcd1234", new Point(10.0, 20.0), now, true));
        assertEquals(1, cache.active(expiresAt - 1L, entry -> true).size());
        assertTrue(cache.active(expiresAt, entry -> true).isEmpty());
    }

    @Test
    void acceptsSameAuthorAndIdAgainAfterExpiry() {
        MapPing.Cache cache = new MapPing.Cache();
        Point point = new Point(10.0, 20.0);
        long now = 1_000L;

        assertTrue(cache.add("alice", "abcd1234", point, now, true));
        long replayAt = now + MapPing.LIFETIME_NANOS;

        assertTrue(cache.add("alice", "abcd1234", new Point(30.0, 40.0), replayAt, true));
        List<MapPing> active = cache.active(replayAt, entry -> true);
        assertEquals(1, active.size());
        assertEquals(new Point(30.0, 40.0), active.getFirst().point());
        assertEquals(replayAt + MapPing.LIFETIME_NANOS, active.getFirst().expiresAt());
    }

    @Test
    void removesEntryWhenGroupMembershipIsLost() {
        MapPing.Cache cache = new MapPing.Cache();

        assertTrue(cache.add("alice", "abcd1234", new Point(10.0, 20.0), 0L, true));
        assertTrue(cache.active(1L, entry -> false).isEmpty());
        assertTrue(cache.active(2L, entry -> true).isEmpty());
    }

    @Test
    void keepsCacheBoundedByEvictingOldestEntry() {
        MapPing.Cache cache = new MapPing.Cache();
        int count = MapPing.MAX_CACHED + 5;

        for (int i = 0; i < count; i++) {
            String id = String.format("%08x", i);
            assertTrue(cache.add("alice", id, new Point(i, 0.0), 0L, true));
        }

        List<MapPing> active = cache.active(1L, entry -> true);
        assertEquals(MapPing.MAX_CACHED, active.size());
        assertEquals(new Point(5.0, 0.0), active.getFirst().point());
        assertEquals(new Point(count - 1.0, 0.0), active.getLast().point());
    }

    @Test
    void clearRemovesAllEntries() {
        MapPing.Cache cache = new MapPing.Cache();
        assertTrue(cache.add("alice", "abcd1234", new Point(10.0, 20.0), 0L, true));

        cache.clear();

        assertTrue(cache.active(1L, entry -> true).isEmpty());
    }
}
