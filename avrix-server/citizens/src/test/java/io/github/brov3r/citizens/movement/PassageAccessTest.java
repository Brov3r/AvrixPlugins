package io.github.brov3r.citizens.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassageAccessTest {

    @Test
    void lockedDoorAllowedOnlyToPlayerInsideMatchingRoom() {
        Object doorRoom = new Object();
        Object oppositeRoom = new Object();
        Object otherRoom = new Object();

        assertTrue(PassageAccess.doorAllowed(true, true, false, doorRoom, doorRoom, oppositeRoom));
        assertTrue(PassageAccess.doorAllowed(true, true, false, oppositeRoom, doorRoom, oppositeRoom));
        assertTrue(PassageAccess.doorAllowed(true, true, false, null, null, oppositeRoom));
        assertFalse(PassageAccess.doorAllowed(true, true, false, otherRoom, doorRoom, oppositeRoom));
        assertFalse(PassageAccess.doorAllowed(true, true, true, doorRoom, doorRoom, oppositeRoom));
        assertFalse(PassageAccess.doorAllowed(true, false, false, doorRoom, doorRoom, oppositeRoom));
    }

    @Test
    void unlockedDoorAlwaysAllowed() {
        Object room = new Object();
        Object otherRoom = new Object();

        assertTrue(PassageAccess.doorAllowed(false, true, true, otherRoom, room, room));
        assertTrue(PassageAccess.doorAllowed(false, false, true, null, null, null));
    }

    @Test
    void lockedWindowAllowedOnlyWithoutExteriorActorSquare() {
        assertTrue(PassageAccess.windowAllowed(true, false));
        assertFalse(PassageAccess.windowAllowed(true, true));
    }

    @Test
    void unlockedWindowAlwaysAllowed() {
        assertTrue(PassageAccess.windowAllowed(false, false));
        assertTrue(PassageAccess.windowAllowed(false, true));
    }
}
