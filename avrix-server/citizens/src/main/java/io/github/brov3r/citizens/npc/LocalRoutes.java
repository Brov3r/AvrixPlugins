package io.github.brov3r.citizens.npc;

/**
 * Same-floor accessibility of candidate stand tiles during a single goal selection.
 */
@FunctionalInterface
interface LocalRoutes {

    int DETOUR_MARGIN = 2;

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
        int reach = radius + DETOUR_MARGIN;
        int side = reach * 2 + 1;
        int left = x - reach;
        int top = y - reach;
        final byte blocked = -1;
        final byte open = 1;
        final byte reached = 2;
        byte[] tiles = new byte[side * side];
        int[] queue = new int[tiles.length];
        int[] offsets = {1, 0, -1, 0, 1};
        queue[0] = reach * side + reach;
        tiles[queue[0]] = reached;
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
                // Tile safety is shared by all entrances. A blocked edge rules out only that entrance.
                if (tiles[index] == 0) {
                    tiles[index] = world.walkable(left + nx, top + ny, z) ? open : blocked;
                }
                if (tiles[index] == open
                        && world.routeAccessible(left + sx, top + sy, left + nx, top + ny, z)) {
                    tiles[index] = reached;
                    queue[size++] = index;
                }
            }
        }
        return (tx, ty) -> tx >= left && ty >= top && tx < left + side && ty < top + side
                && tiles[(ty - top) * side + tx - left] == reached;
    }
}
