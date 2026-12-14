package io.github.brov3r.citizens.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link Climb} geometry and crossing-kind validation.
 */
class ClimbTest {

    @Test
    void sixArgumentConstructorDefaultsWindowFlagToFalse() {
        Climb low = new Climb(1, 2, 2, 2, 0, false);
        Climb high = new Climb(1, 2, 1, 1, 3, true);

        assertFalse(low.high());
        assertFalse(low.window());
        assertTrue(high.high());
        assertFalse(high.window());
        assertEquals(3, high.z());
    }

    @Test
    void windowClimbRetainsCardinalGeometry() {
        Climb climb = new Climb(-3, 4, -3, 5, 1, false, true);

        assertEquals(-3, climb.x());
        assertEquals(4, climb.y());
        assertEquals(-3, climb.nx());
        assertEquals(5, climb.ny());
        assertEquals(1, climb.z());
        assertFalse(climb.high());
        assertTrue(climb.window());
    }

    @Test
    void rejectsHighCombinedWithWindow() {
        assertThrows(IllegalArgumentException.class, () -> new Climb(0, 0, 1, 0, 0, true, true));
    }

    @Test
    void rejectsNonCardinalOrStationaryWindowEdges() {
        assertThrows(IllegalArgumentException.class, () -> new Climb(0, 0, 0, 0, 0, false, true));
        assertThrows(IllegalArgumentException.class, () -> new Climb(0, 0, 1, 1, 0, false, true));
        assertThrows(IllegalArgumentException.class, () -> new Climb(0, 0, 2, 0, 0, false, true));
    }
}
