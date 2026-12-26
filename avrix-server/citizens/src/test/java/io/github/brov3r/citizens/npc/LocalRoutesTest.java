package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalRoutesTest {

    @Test
    void protectedAreaBlocksEntryButAllowsLeavingAndPassingTheFarEdge() {
        assertTrue(GameGoalWorld.crossesBoundary(9, 20, 10, 20, 10, 20, 14, 25));
        assertTrue(GameGoalWorld.crossesBoundary(14, 25, 13, 24, 10, 20, 14, 25));
        assertFalse(GameGoalWorld.crossesBoundary(10, 20, 9, 20, 10, 20, 14, 25));
        assertFalse(GameGoalWorld.crossesBoundary(14, 23, 14, 24, 10, 20, 14, 25));
        assertFalse(GameGoalWorld.crossesBoundary(10, 20, 11, 21, 10, 20, 14, 25));
    }

    @Test
    void checksEachNeighborOnceButKeepsAlternativeEntrances() {
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(0, 0, 0).walkableExterior(1, 0, 0)
                .walkableExterior(0, 1, 0).walkableExterior(1, 1, 0).block(0, 0, 1, 0, 0);
        LocalRoutes routes = LocalRoutes.scan(world, 0, 0, 0, 2);
        assertTrue(routes.contains(1, 0));
        // Three other floor tiles and the eight exterior neighbors of the square.
        assertEquals(11, world.walkableCalls());
    }

    @Test
    void wallSeparatesNearbySuppliesUntilDoorProvidesDetour() {
        FakeGoalWorld world = new FakeGoalWorld()
                .walkableExterior(5, 6, 0).walkableExterior(5, 7, 0)
                .interiorFloor(6, 6, 0, 8).interiorFloor(6, 7, 0, 8)
                .block(5, 6, 6, 6, 0).block(5, 7, 6, 7, 0)
                .container(7, 6, 0, 8, GoalWorld.SUPPLY_FOOD);
        LocalRoutes outside = LocalRoutes.scan(world, 5, 6, 0, 2);
        assertTrue(outside.contains(5, 7));
        assertFalse(outside.contains(6, 6));

        world.door(5, 7, 6, 7, 0);
        LocalRoutes inside = LocalRoutes.scan(world, 5, 6, 0, 2);
        assertTrue(inside.contains(6, 6));
        assertFalse(inside.contains(7, 6));
    }

    @Test
    void scanStaysOnFloorAndCannotJumpGapsOrLeaveDetourArea() {
        FakeGoalWorld world = new FakeGoalWorld();
        for (int x = -5; x <= 0; x++) {
            world.walkableExterior(x, 0, 1);
        }
        world.walkableExterior(1, 0, 0).walkableExterior(2, 0, 1);
        LocalRoutes routes = LocalRoutes.scan(world, 0, 0, 1, 2);
        assertTrue(routes.contains(-4, 0));
        assertFalse(routes.contains(-5, 0));
        assertFalse(routes.contains(2, 0));
    }
}
