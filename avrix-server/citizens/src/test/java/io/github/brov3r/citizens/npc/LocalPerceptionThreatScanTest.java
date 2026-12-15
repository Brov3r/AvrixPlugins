package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import zombie.iso.IsoMovingObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalPerceptionThreatScanTest {

    private static final int FLOOR = 0;

    @Test
    void threatScanUsesBoundedSquaresAndFailsClosedOnMissingOrOverflow() {
        Citizen citizen = citizen();
        LocalPerception.ThreatScan headless = LocalPerception.scanThreats(citizen, 4);
        assertNull(headless.nearest());
        assertEquals(0, headless.count());
        assertFalse(headless.complete());

        LocalPerception.MovingObjectsLookup empty = (x, y, z) -> List.of();
        LocalPerception.ThreatScan complete = LocalPerception.scanThreats(
                citizen.x(), citizen.y(), FLOOR, 2, null, empty, zombie -> true);
        assertNull(complete.nearest());
        assertEquals(0, complete.count());
        assertTrue(complete.complete());

        LocalPerception.MovingObjectsLookup missing = (x, y, z) ->
                x == 1 && y == 0 && z == FLOOR ? null : List.of();
        assertFalse(LocalPerception.scanThreats(
                citizen.x(), citizen.y(), FLOOR, 2, null, missing, zombie -> true).complete());

        List<IsoMovingObject> objects = new ArrayList<>();
        for (int index = 0; index < LocalPerception.MAX_OBJECTS; index++) {
            objects.add(null);
        }
        LocalPerception.MovingObjectsLookup crowded = (x, y, z) ->
                x == 0 && y == 0 && z == FLOOR ? objects : List.of();
        assertTrue(LocalPerception.scanThreats(
                citizen.x(), citizen.y(), FLOOR, 1, null, crowded, zombie -> true).complete());
        objects.add(null);
        assertFalse(LocalPerception.scanThreats(
                citizen.x(), citizen.y(), FLOOR, 1, null, crowded, zombie -> true).complete());

        AtomicInteger maxOffset = new AtomicInteger();
        LocalPerception.MovingObjectsLookup tracking = (x, y, z) -> {
            maxOffset.set(Math.max(maxOffset.get(), Math.max(Math.abs(x), Math.abs(y))));
            return List.of();
        };
        LocalPerception.scanThreats(
                citizen.x(), citizen.y(), FLOOR, 100, null, tracking, zombie -> true);
        assertEquals(LocalPerception.MAX_RADIUS, maxOffset.get());

        LocalPerception.ThreatScan invalid = LocalPerception.scanThreats(
                Float.NaN, 0f, FLOOR, 2, null, empty, zombie -> true);
        assertNull(invalid.nearest());
        assertFalse(invalid.complete());
        assertFalse(LocalPerception.scanThreats(
                citizen.x(), citizen.y(), FLOOR, 2, null, null, zombie -> true).complete());
    }

    private static Citizen citizen() {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000004"),
                "Alice", false, List.of(), "", 0.5f, 0.5f, FLOOR, 0f, Gait.WALK,
                false, false, Citizen.MAX_HEALTH, List.of());
    }
}
