package io.github.brov3r.citizens.movement;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldGridTest {

    @Test
    void defaultClimbReturnsNullAndCanWalkDelegatesCardinalSteps() {
        WorldGrid.StepCheck open = (x, y, nx, ny, z) -> true;
        assertNull(open.climb(0, 0, 0, -1, 0));
        assertTrue(open.canWalk(0, 0, 1, 0, 0));
        assertTrue(open.canWalk(0, 0, -1, 0, 0));
        assertTrue(open.canWalk(0, 0, 0, 1, 0));
        assertTrue(open.canWalk(0, 0, 0, -1, 0));
        assertTrue(open.canWalk(0, 0, 1, 1, 0));

        WorldGrid.StepCheck blockedStep = (x, y, nx, ny, z) ->
                !(z == 2 && x == 0 && y == 0 && nx == 1 && ny == 0);
        assertFalse(blockedStep.canWalk(0, 0, 1, 0, 2));
        assertTrue(blockedStep.canWalk(0, 0, 1, 0, 0));
    }

    @Test
    void canWalkRejectsUnsupportedDeltas() {
        WorldGrid.StepCheck open = (x, y, nx, ny, z) -> true;
        assertFalse(open.canWalk(3, 4, 3, 4, 0));
        assertFalse(open.canWalk(3, 4, 5, 4, 0));
        assertFalse(open.canWalk(3, 4, 3, 6, 0));
        assertFalse(open.canWalk(3, 4, 5, 5, 0));
        assertFalse(open.canWalk(3, 4, 4, 6, 0));
        assertFalse(open.canWalk(3, 4, 5, 6, 0));
    }

    @Test
    void diagonalCanWalkRequiresAllFourOrthogonalEdgesInEveryCorner() {
        int[][] corners = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int[] corner : corners) {
            int x = 4;
            int y = 7;
            int nx = x + corner[0];
            int ny = y + corner[1];
            Set<Edge> blocked = new HashSet<>();
            WorldGrid.StepCheck check = (sx, sy, tx, ty, z) ->
                    !blocked.contains(edge(sx, sy, tx, ty, z));
            assertTrue(check.canWalk(x, y, nx, ny, 3));

            Edge[] edges = {
                edge(x, y, nx, y, 3),
                edge(nx, y, nx, ny, 3),
                edge(x, y, x, ny, 3),
                edge(x, ny, nx, ny, 3)
            };
            for (Edge edge : edges) {
                blocked.add(edge);
                assertFalse(check.canWalk(x, y, nx, ny, 3));
                blocked.remove(edge);
            }
            assertTrue(check.canWalk(x, y, nx, ny, 3));
        }
    }

    @Test
    void canWalkNeverUsesClimbForDiagonalOrCardinalEdges() {
        WorldGrid.StepCheck climbOnly = new WorldGrid.StepCheck() {
            @Override
            public boolean canStep(int x, int y, int nx, int ny, int z) {
                return false;
            }

            @Override
            public Climb climb(int x, int y, int nx, int ny, int z) {
                return new Climb(x, y, x + 1, y, z, false);
            }
        };
        assertFalse(climbOnly.canWalk(0, 0, 1, 1, 0));
        assertFalse(climbOnly.canWalk(0, 0, -1, 1, 0));
        assertFalse(climbOnly.canWalk(1, 0, 0, 1, 0));
        assertFalse(climbOnly.canWalk(0, 0, 1, 0, 0));
    }

    @Test
    void fenceOrientationUsesSourceForNorthWestAndDestinationForSouthEast() {
        assertTrue(WorldGrid.usesSourceSquare(0, -1));
        assertTrue(WorldGrid.usesSourceSquare(-1, 0));
        assertFalse(WorldGrid.usesSourceSquare(0, 1));
        assertFalse(WorldGrid.usesSourceSquare(1, 0));

        assertTrue(WorldGrid.isNorthSide(0, -1));
        assertTrue(WorldGrid.isNorthSide(0, 1));
        assertFalse(WorldGrid.isNorthSide(-1, 0));
        assertFalse(WorldGrid.isNorthSide(1, 0));
    }

    private static Edge edge(int x1, int y1, int x2, int y2, int z) {
        if (x1 > x2 || (x1 == x2 && y1 > y2)) {
            return new Edge(x2, y2, x1, y1, z);
        }
        return new Edge(x1, y1, x2, y2, z);
    }

    private record Edge(int x1, int y1, int x2, int y2, int z) {
    }
}
