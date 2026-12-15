package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;
import zombie.iso.IsoMovingObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShelterTest {

    private static final int FLOOR = 0;

    @Test
    void findMarkerRequiresFreeInteriorNeighborAndRejectsAccessibleExterior() {
        FakeTerrain terrain = new FakeTerrain()
                .room(1, 0, "R", true, true)
                .room(2, 0, "R", false, false)
                .exterior(2, 1)
                .room(3, 0, "R", false, false)
                .room(4, 0, "R", true, true);

        int[] marker = Shelter.findMarker(0.5f, 0.5f, FLOOR, 4, 0, true, terrain);

        assertArrayEquals(new int[]{3, 0}, marker);
        assertNull(Shelter.findMarker(0.5f, 0.5f, FLOOR, 4, 1, true, terrain));
    }

    @Test
    void findMarkerAttemptsSkipEarlierMarkersNearestFirst() {
        FakeTerrain terrain = new FakeTerrain()
                .room(1, 0, "R", true, true)
                .room(2, 0, "R", true, true)
                .room(3, 0, "R", true, true)
                .room(4, 0, "R", true, true);

        assertArrayEquals(new int[]{1, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 8, 0, true, terrain));
        assertArrayEquals(new int[]{2, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 8, 1, true, terrain));
        assertArrayEquals(new int[]{3, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 8, 2, true, terrain));
        assertNull(Shelter.findMarker(0.5f, 0.5f, FLOOR, 8, 3, true, terrain));
        assertNull(Shelter.findMarker(0.5f, 0.5f, FLOOR, 2, 2, true, terrain));
    }

    @Test
    void findMarkerSkipsCurrentAndAdjacentMarkersWhenCurrentPositionUnsafe() {
        FakeTerrain terrain = new FakeTerrain()
                .room(0, 0, "R", true, true)
                .room(1, 0, "R", true, true)
                .room(2, 0, "R", true, true)
                .room(3, 0, "R", true, true);

        assertArrayEquals(new int[]{0, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 4, 0, true, terrain));
        assertArrayEquals(new int[]{2, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 4, 0, false, terrain));
        assertArrayEquals(new int[]{3, 0},
                Shelter.findMarker(0.5f, 0.5f, FLOOR, 4, 1, false, terrain));
        assertNull(Shelter.findMarker(0.5f, 0.5f, FLOOR, 4, 2, false, terrain));
    }

    @Test
    void shelterAndPerceptionFailClosedWithoutWorldOrValidAttempts() {
        Citizen citizen = citizen(2.5f, 2.5f, FLOOR);

        assertFalse(Shelter.safe(citizen, 4));
        assertFalse(Shelter.safe(null, 4));
        assertNull(Shelter.find(citizen, 4, 0));
        assertNull(Shelter.find(citizen, 0, 0));
        assertNull(Shelter.find(citizen, 4, -1));
        assertNull(Shelter.find(citizen, 4, 3));
        assertNull(Shelter.find(null, 4, 0));
        assertNull(LocalPerception.nearestZombie(citizen, 4, zombie -> true));
        assertNull(LocalPerception.nearestZombie(null, 4, zombie -> true));
        assertFalse(LocalPerception.clearOfZombies(citizen, 4));
        assertFalse(LocalPerception.clearOfZombies(null, 4));
        assertFalse(LocalPerception.validZombie(null, null));
    }

    @Test
    void boundedZombieScanFailsClosedOnMissingSquaresOverflowAndRadius() {
        Citizen citizen = citizen(0.5f, 0.5f, FLOOR);
        LocalPerception.MovingObjectsLookup empty = (x, y, z) -> List.of();

        assertTrue(LocalPerception.clearOfZombies(
                citizen.x(), citizen.y(), FLOOR, 2, null, empty));
        LocalPerception.ZombieScan complete = LocalPerception.scanZombies(
                citizen.x(), citizen.y(), FLOOR, 2, zombie -> true, null, empty);
        assertTrue(complete.complete());
        assertNull(complete.nearest());

        LocalPerception.MovingObjectsLookup missing = (x, y, z) ->
                x == 1 && y == 0 && z == FLOOR ? null : List.of();
        assertFalse(LocalPerception.clearOfZombies(
                citizen.x(), citizen.y(), FLOOR, 2, null, missing));
        assertFalse(LocalPerception.scanZombies(
                citizen.x(), citizen.y(), FLOOR, 2, zombie -> true, null, missing).complete());

        List<IsoMovingObject> objects = new ArrayList<>();
        for (int index = 0; index < LocalPerception.MAX_OBJECTS; index++) {
            objects.add(null);
        }
        LocalPerception.MovingObjectsLookup crowded = (x, y, z) ->
                x == 0 && y == 0 && z == FLOOR ? objects : List.of();
        assertTrue(LocalPerception.clearOfZombies(
                citizen.x(), citizen.y(), FLOOR, 1, null, crowded));

        objects.add(null);
        assertFalse(LocalPerception.clearOfZombies(
                citizen.x(), citizen.y(), FLOOR, 1, null, crowded));
        assertFalse(LocalPerception.scanZombies(
                citizen.x(), citizen.y(), FLOOR, 1, zombie -> true, null, crowded).complete());

        AtomicInteger maxOffset = new AtomicInteger();
        LocalPerception.MovingObjectsLookup tracking = (x, y, z) -> {
            maxOffset.set(Math.max(maxOffset.get(), Math.max(Math.abs(x), Math.abs(y))));
            return List.of();
        };
        assertTrue(LocalPerception.clearOfZombies(
                citizen.x(), citizen.y(), FLOOR, 100, null, tracking));
        assertEquals(LocalPerception.MAX_RADIUS, maxOffset.get());
    }

    private static Citizen citizen(float x, float y, int z) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000004"), "Alice",
                false, List.of(), "", x, y, z, 0f);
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

        FakeTerrain room(int x, int y, String room, boolean walkable, boolean free) {
            cells.put(tileKey(x, y), new Cell(true, walkable, room, free));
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
            return !blockedEdges.contains(new EdgeKey(sourceX, sourceY, targetX, targetY));
        }

        private Cell cell(int x, int y, int z) {
            return z == FLOOR ? cells.get(tileKey(x, y)) : null;
        }
    }
}
