package io.github.brov3r.citizens.network;

import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for {@link OnlineIds}.
 */
class OnlineIdsTest {
    /**
     * Verifies that a configured player limit of 254 leaves only eight identifiers and exhausts the pool.
     */
    @Test
    void exhaustsIdsAbovePlayerSlotReservation() {
        OnlineIds ids = new OnlineIds();
        int playerLimit = 254;
        int expectedCount = OnlineIds.LIMIT - playerLimit * 4;
        assertEquals(8, expectedCount);

        for (int i = 0; i < expectedCount; i++) {
            short id = ids.acquire(playerLimit, candidate -> false, 0L);
            assertEquals(OnlineIds.LIMIT - 1 - i, id);
        }
        assertEquals(-1, ids.acquire(playerLimit, candidate -> false, 0L));
    }

    /**
     * Verifies that occupied and already allocated identifiers are skipped in favour of lower free ones.
     */
    @Test
    void skipsOccupiedAndAlreadyAllocatedIds() {
        OnlineIds ids = new OnlineIds();
        IntPredicate occupied = candidate -> candidate == 1023 || candidate == 1022 || candidate == 1019;

        assertEquals(1021, ids.acquire(0, occupied, 0L));
        assertEquals(1020, ids.acquire(0, occupied, 0L));
        assertEquals(1018, ids.acquire(0, occupied, 0L));
    }

    /**
     * Verifies that a released identifier is reused only after its 6000 millisecond cooldown expires.
     */
    @Test
    void keepsReleasedIdOnCooldownBeforeReuse() {
        OnlineIds ids = new OnlineIds();
        int playerLimit = 255;
        IntPredicate unoccupied = candidate -> false;
        short released = ids.acquire(playerLimit, unoccupied, 1_000L);
        assertEquals(1023, released);

        ids.release(released, 1_000L);

        assertEquals(1022, ids.acquire(playerLimit, unoccupied, 6_999L));
        assertEquals(1021, ids.acquire(playerLimit, unoccupied, 6_999L));
        assertEquals(1020, ids.acquire(playerLimit, unoccupied, 6_999L));
        assertEquals(-1, ids.acquire(playerLimit, unoccupied, 6_999L));
        assertEquals(1023, ids.acquire(playerLimit, unoccupied, 7_000L));
    }

    /**
     * Verifies that invalid, unallocated, and duplicate releases do not allocate cooling entries.
     */
    @Test
    void ignoresInvalidAndDuplicateReleases() {
        OnlineIds ids = new OnlineIds();
        ids.release((short) -1, 0L);
        ids.release((short) OnlineIds.LIMIT, 0L);
        ids.release((short) 1023, 0L);
        assertEquals(1023, ids.acquire(0, candidate -> false, 0L));

        ids.release((short) 1023, 1_000L);
        ids.release((short) 1023, 2_000L);
        ids.release((short) 1023, 3_000L);
        assertEquals(1023, ids.acquire(0, candidate -> false, 7_000L));
    }
}
