package io.github.brov3r.citizens.network;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for hit reaction gating rules of {@link Replication} without game startup.
 */
class ReplicationHitReactionTest {
    /**
     * Verifies that a non-lethal health decrease triggers one reaction when not climbing or falling.
     */
    @Test
    void nonLethalHealthDecreaseTriggersHitReaction() {
        long now = 5_000L;

        assertTrue(Replication.shouldPlayHitReaction(100, 80,
                Replication.NO_HIT_MILLIS, now, false, false));
        assertTrue(Replication.shouldPlayHitReaction(100, 1,
                Replication.NO_HIT_MILLIS, now, false, false));
    }

    /**
     * Verifies that unchanged or increased health, lethal outcomes, climbing and falling are ignored.
     */
    @Test
    void hitReactionRejectsRepeatDeathClimbAndFall() {
        long now = 5_000L;

        assertFalse(Replication.shouldPlayHitReaction(100, 100,
                Replication.NO_HIT_MILLIS, now, false, false));
        assertFalse(Replication.shouldPlayHitReaction(80, 100,
                Replication.NO_HIT_MILLIS, now, false, false));
        assertFalse(Replication.shouldPlayHitReaction(20, 0,
                Replication.NO_HIT_MILLIS, now, false, false));
        assertFalse(Replication.shouldPlayHitReaction(100, 80,
                Replication.NO_HIT_MILLIS, now, true, false));
        assertFalse(Replication.shouldPlayHitReaction(100, 80,
                Replication.NO_HIT_MILLIS, now, false, true));
    }

    /**
     * Verifies that rapid successive health decreases are throttled by the hit reaction cooldown.
     */
    @Test
    void hitReactionCooldownPreventsSpam() {
        long lastHit = 10_000L;

        assertFalse(Replication.shouldPlayHitReaction(100, 80,
                lastHit, lastHit, false, false));
        assertFalse(Replication.shouldPlayHitReaction(80, 60,
                lastHit, lastHit + Replication.HIT_REACTION_COOLDOWN_MILLIS - 1L, false, false));
        assertTrue(Replication.shouldPlayHitReaction(80, 60,
                lastHit, lastHit + Replication.HIT_REACTION_COOLDOWN_MILLIS, false, false));
    }
}
