package io.github.brov3r.survivex.vehicle;

import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.network.ServerMap;
import zombie.vehicles.BaseVehicle;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Searches for a small set of safe landing tiles around a vehicle.
 * <p>
 * The search is a bounded breadth-first walk over loaded server squares on the floor of the
 * vehicle. Walls, windows, doors, stairs, fire, deep water, solid props and other vehicles stop
 * the walk, while squares covered by the vehicle itself are only traversed. Returned squares
 * never intersect a vehicle and are ordered by their distance from the vehicle square.
 */
final class VehicleLanding {

    private static final int MAX_DISTANCE = 5;
    private static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private VehicleLanding() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Finds safe landing tiles around a vehicle.
     *
     * @param vehicle vehicle whose nearby tiles are inspected
     * @return landing tiles ordered by distance, or an empty list when none are available
     */
    static List<IsoGridSquare> nearby(BaseVehicle vehicle) {
        IsoGridSquare start = vehicle == null ? null : vehicle.getSquare();
        if (start == null || ServerMap.instance == null || !walkable(start)) {
            return List.of();
        }
        int z = start.getZ();
        List<IsoGridSquare> landings = new ArrayList<>();
        Deque<Step> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.addLast(new Step(start, 0));
        seen.add(key(start.getX(), start.getY()));
        while (!queue.isEmpty()) {
            Step step = queue.removeFirst();
            IsoGridSquare square = step.square();
            if (step.distance() >= MAX_DISTANCE) {
                continue;
            }
            for (int[] offset : STEPS) {
                int x = square.getX() + offset[0];
                int y = square.getY() + offset[1];
                long key = key(x, y);
                if (seen.contains(key)) {
                    continue;
                }
                IsoGridSquare next = ServerMap.instance.getGridSquare(x, y, z);
                if (next == null || square.isSomethingTo(next) || !walkable(next)) {
                    continue;
                }
                if (vehicle.isIntersectingSquare(next)) {
                    seen.add(key);
                    queue.addLast(new Step(next, step.distance() + 1));
                    continue;
                }
                if (next.isVehicleIntersecting()) {
                    continue;
                }
                landings.add(next);
                seen.add(key);
                queue.addLast(new Step(next, step.distance() + 1));
            }
        }
        return landings;
    }

    /**
     * Checks whether a square belongs to a loaded chunk and has a walkable floor without fire,
     * deep water, stairs or props.
     *
     * @param square candidate square
     * @return {@code true} if a moving object may stand on the square and cross it
     */
    private static boolean walkable(IsoGridSquare square) {
        IsoChunk chunk = square.getChunk();
        if (chunk == null || !chunk.loaded) {
            return false;
        }
        if (!square.hasFloor() || square.haveFire() || square.hasFireObject()) {
            return false;
        }
        if (square.isWaterSquare() && !square.hasFloorOverWater()) {
            return false;
        }
        if (square.HasStairs()) {
            return false;
        }
        return square.isFree(false);
    }

    /**
     * Builds a coordinate key for the visited set.
     *
     * @param x world tile X
     * @param y world tile Y
     * @return unique key for the tile
     */
    private static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xffffffffL);
    }

    /**
     * One breadth-first search step.
     *
     * @param square   visited square
     * @param distance number of orthogonal steps from the vehicle square
     */
    private record Step(IsoGridSquare square, int distance) {
    }
}
