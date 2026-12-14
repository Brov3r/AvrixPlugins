package io.github.brov3r.citizens.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for {@link Gait} speed values and automatic gait resolution.
 */
class GaitTest {

    /**
     * Verifies that each gait reports its configured movement speed.
     */
    @Test
    void speedsMatchGaitDefinitions() {
        assertEquals(Navigator.SPEED, Gait.WALK.speed(), 0f);
        assertEquals(1.5f, Gait.WALK.speed(), 0f);
        assertEquals(3f, Gait.RUN.speed(), 0f);
        assertEquals(0.9f, Gait.SNEAK.speed(), 0f);
        assertEquals(Gait.WALK.speed(), Gait.AUTO.speed(), 0f);
    }

    /**
     * Verifies that automatic gait runs only when the player is farther than five tiles.
     */
    @Test
    void autoGaitResolvesByDistanceToPlayer() {
        assertEquals(Gait.WALK, Gait.AUTO.resolve(0f));
        assertEquals(Gait.WALK, Gait.AUTO.resolve(5f));
        assertEquals(Gait.RUN, Gait.AUTO.resolve(5.01f));
        assertEquals(Gait.RUN, Gait.AUTO.resolve(100f));
        assertEquals(Gait.WALK, Gait.AUTO.resolve(Float.NaN));
        assertEquals(Gait.WALK, Gait.AUTO.resolve(-1f));
    }

    /**
     * Verifies that explicit non-automatic gaits are returned unchanged for any distance.
     */
    @Test
    void explicitGaitsRemainUnchanged() {
        for (float distance : new float[]{0f, 5f, 50f}) {
            assertEquals(Gait.WALK, Gait.WALK.resolve(distance));
            assertEquals(Gait.RUN, Gait.RUN.resolve(distance));
            assertEquals(Gait.SNEAK, Gait.SNEAK.resolve(distance));
        }
    }
}
