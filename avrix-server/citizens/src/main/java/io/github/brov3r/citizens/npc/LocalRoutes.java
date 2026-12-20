package io.github.brov3r.citizens.npc;

/**
 * Same-floor accessibility of candidate stand tiles during a single goal selection.
 */
@FunctionalInterface
interface LocalRoutes {

    boolean contains(int x, int y);

    /**
     * Finds connected tiles once for all destinations, with two extra tiles for detours.
     *
     * @param world loaded terrain and door policy
     * @param x starting tile x coordinate
     * @param y starting tile y coordinate
     * @param z current floor
     * @param radius configured scan radius in tiles
     * @return a filter for reachable tiles inside the bounded area
     */
    static LocalRoutes scan(GoalWorld world, int x, int y, int z, int radius) {
        int reach = radius + 2;
        int side = reach * 2 + 1;
        int left = x - reach;
        int top = y - reach;
        boolean[] seen = new boolean[side * side];
        int[] queue = new int[seen.length];
        int[] offsets = {1, 0, -1, 0, 1};
        queue[0] = reach * side + reach;
        seen[queue[0]] = true;
        int size = 1;
        for (int i = 0; i < size; i++) {
            int sx = queue[i] % side;
            int sy = queue[i] / side;
            for (int direction = 0; direction < 4; direction++) {
                int nx = sx + offsets[direction];
                int ny = sy + offsets[direction + 1];
                if (nx < 0 || nx >= side || ny < 0 || ny >= side) {
                    continue;
                }
                int index = ny * side + nx;
                if (!seen[index] && world.walkable(left + nx, top + ny, z)
                        && world.routeAccessible(left + sx, top + sy, left + nx, top + ny, z)) {
                    seen[index] = true;
                    queue[size++] = index;
                }
            }
        }
        return (tx, ty) -> tx >= left && ty >= top && tx < left + side && ty < top + side
                && seen[(ty - top) * side + tx - left];
    }
}
