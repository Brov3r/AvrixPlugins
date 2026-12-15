package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShelterReachabilityTest {

    private static final int FLOOR = 0;

    @Test
    void unreachableNearestMarkerIsSkippedForReachableMarkerInEnterableRoom() {
        FakeTerrain terrain = new FakeTerrain()
                .exterior(0, 0)
                .exterior(0, 1)
                .room(0, 2, "A")
                .marker(1, 2, "A")
                .room(2, 1, "B")
                .marker(2, 0, "B");

        assertArrayEquals(new int[]{2, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 8, 0, false, terrain));
        assertArrayEquals(new int[]{1, 2},
                Shelter.findReachableMarker(0.5f, 0.5f, FLOOR, 8, 0, false, terrain));
        assertNull(Shelter.findReachableMarker(0.5f, 0.5f, FLOOR, 8, 1, false, terrain));
    }

    @Test
    void passableDoorEdgeOnRouteIsPreservedWhileDoorCannotBeFinalApproachEdge() {
        FakeTerrain withDoorOnRoute = new FakeTerrain()
                .exterior(0, 0)
                .room(1, 0, "R")
                .marker(2, 0, "R")
                .door(0, 0, 1, 0);

        assertArrayEquals(new int[]{2, 0},
                Shelter.findReachableMarker(0.5f, 0.5f, FLOOR, 8, 0, false, withDoorOnRoute));

        FakeTerrain withDoorAsFinalApproach = new FakeTerrain()
                .exterior(0, 0)
                .room(1, 0, "R")
                .marker(2, 0, "R")
                .door(1, 0, 2, 0);

        assertNull(Shelter.findReachableMarker(0.5f, 0.5f, FLOOR, 8, 0, false,
                withDoorAsFinalApproach));
    }

    @Test
    void ownProjectionIsNotCountedAsAnotherOccupant() {
        Object self = new Object();
        Object other = new Object();

        assertFalse(Shelter.hasOtherOccupant(List.of(self), self));
        assertTrue(Shelter.hasOtherOccupant(List.of(self, other), self));
        assertFalse(Shelter.hasOtherOccupant(List.of(), self));
        assertFalse(Shelter.hasOtherOccupant(null, self));
        assertTrue(Shelter.hasOtherOccupant(List.of(other), null));
    }

    private static long tileKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private record Cell(boolean loaded, boolean walkable, String room, boolean free) {
    }

    private record EdgeKey(int sourceX, int sourceY, int targetX, int targetY) {
    }

    private static final class FakeTerrain implements Shelter.Terrain {
        private final Map<Long, Cell> cells = new HashMap<>();
        private final Set<EdgeKey> blockedEdges = new HashSet<>();
        private final Set<EdgeKey> doorEdges = new HashSet<>();

        FakeTerrain room(int x, int y, String room) {
            cells.put(tileKey(x, y), new Cell(true, true, room, true));
            return this;
        }

        FakeTerrain marker(int x, int y, String room) {
            cells.put(tileKey(x, y), new Cell(true, false, room, false));
            return this;
        }

        FakeTerrain exterior(int x, int y) {
            cells.put(tileKey(x, y), new Cell(true, true, null, false));
            return this;
        }

        FakeTerrain blocked(int x, int y, int nx, int ny) {
            blockedEdges.add(new EdgeKey(x, y, nx, ny));
            blockedEdges.add(new EdgeKey(nx, ny, x, y));
            return this;
        }

        FakeTerrain door(int x, int y, int nx, int ny) {
            doorEdges.add(new EdgeKey(x, y, nx, ny));
            doorEdges.add(new EdgeKey(nx, ny, x, y));
            return this;
        }

        @Override
        public boolean interior(int x, int y, int z) {
            Cell cell = cell(x, y, z);
            return cell != null && cell.loaded() && cell.room() != null;
        }

        @Override
        public boolean free(int x, int y, int z) {
            Cell cell = cell(x, y, z);
            return cell != null && cell.loaded() && cell.walkable() && cell.free();
        }

        @Override
        public boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z) {
            if (z != FLOOR || Math.abs(targetX - sourceX) + Math.abs(targetY - sourceY) != 1) {
                return false;
            }
            Cell source = cell(sourceX, sourceY, z);
            Cell target = cell(targetX, targetY, z);
            if (source == null || target == null || !source.loaded() || !target.loaded()
                    || !source.walkable()) {
                return false;
            }
            EdgeKey edge = new EdgeKey(sourceX, sourceY, targetX, targetY);
            return !blockedEdges.contains(edge) && !doorEdges.contains(edge);
        }

        @Override
        public boolean passable(int sourceX, int sourceY, int targetX, int targetY, int z) {
            if (z != FLOOR || Math.abs(targetX - sourceX) + Math.abs(targetY - sourceY) != 1) {
                return false;
            }
            Cell source = cell(sourceX, sourceY, z);
            Cell target = cell(targetX, targetY, z);
            if (source == null || target == null || !source.loaded() || !target.loaded()
                    || !source.walkable() || !target.walkable()) {
                return false;
            }
            return !blockedEdges.contains(new EdgeKey(sourceX, sourceY, targetX, targetY));
        }

        private Cell cell(int x, int y, int z) {
            return z == FLOOR ? cells.get(tileKey(x, y)) : null;
        }
    }
}
