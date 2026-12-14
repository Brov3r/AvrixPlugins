package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.npc.CitizenIndex;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the falling death timing and lifecycle rules of {@link Replication} without game startup.
 */
class ReplicationDeathTest {
    /**
     * Verifies that fall presentation requires an active connected audience and no climb in progress.
     */
    @Test
    void fallPresentationRequiresAudienceAndNoClimb() {
        assertTrue(Replication.canPresentFall(true, false));
        assertFalse(Replication.canPresentFall(false, false));
        assertFalse(Replication.canPresentFall(true, true));
        assertFalse(Replication.canPresentFall(false, true));
    }

    /**
     * Verifies that the falling deadline expires exactly 1050 milliseconds after death begins.
     */
    @Test
    void fallDeadlineExpiresAfter1050Milliseconds() {
        assertEquals(1050L, Replication.DEATH_FALL_MILLIS);
        long start = 5_000L;
        long deadline = Replication.fallDeadline(start);

        assertEquals(6_050L, deadline);
        assertFalse(Replication.fallExpired(deadline, start + 1_049L));
        assertTrue(Replication.fallExpired(deadline, deadline));
        assertTrue(Replication.fallExpired(deadline, deadline + 1L));
    }

    /**
     * Verifies that missing or null deaths stay inactive and all lifecycle calls are idempotent.
     */
    @Test
    void missingDeathsStayInactiveAcrossLifecycleCalls() {
        Replication replication = new Replication(new CitizenIndex());
        UUID missing = UUID.randomUUID();

        replication.beginDeath(null, 1_000L);
        replication.beginDeath(missing, 1_000L);
        assertFalse(replication.falling(null));
        assertFalse(replication.falling(missing));
        assertFalse(replication.active(missing));

        replication.finishDeaths(10_000L);
        replication.remove(missing, 10_000L);
        replication.remove(null, 10_000L);
        replication.close();
        assertFalse(replication.falling(missing));
        assertFalse(replication.falling(null));
        assertTrue(replication.activeIds().isEmpty());
    }
}
