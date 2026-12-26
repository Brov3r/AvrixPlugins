package io.github.brov3r.citizens.npc;

/**
 * Read-only loaded-world view used by autonomous wanderer goals.
 * <p>
 * Implementations inspect only already loaded squares and bounded containers. No method may load
 * chunks, mutate the world, or scan global entity lists.
 */
interface GoalWorld {

    /**
     * Supply bit indicating that a container holds food.
     */
    int SUPPLY_FOOD = 1;

    /**
     * Supply bit indicating that a container holds a water source.
     */
    int SUPPLY_WATER = 2;

    /**
     * Supply bit indicating that a container holds medical supplies.
     */
    int SUPPLY_MEDICAL = 4;

    /**
     * Checks whether a same-floor tile is loaded in the server world.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return true when the exact tile is currently loaded
     */
    boolean loaded(int x, int y, int z);

    /**
     * Checks whether a loaded same-floor tile is free and safe to stand on.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return true when the tile is loaded, walkable and not blocked by fire or occupants
     */
    boolean walkable(int x, int y, int z);

    /**
     * Filters destinations by local connectivity. Sparse views without a terrain map
     * leave route validation to the navigator.
     *
     * @param x starting tile x coordinate
     * @param y starting tile y coordinate
     * @param z current floor
     * @param radius maximum scan distance along either axis
     * @return reachable destination filter for this selection
     */
    default LocalRoutes routesFrom(int x, int y, int z, int radius) {
        return (targetX, targetY) -> true;
    }

    /**
     * Bounds outdoor movement to the area where the citizen can remain active.
     *
     * @param citizen member choosing the next waypoint
     * @return a position filter for this selection
     */
    default LocalRoutes travelArea(Citizen citizen) {
        return (x, y) -> true;
    }

    /**
     * Checks whether a loaded same-floor tile belongs to an interior room.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return true when the loaded tile is inside a building or player-built room
     */
    boolean interior(int x, int y, int z);

    /**
     * Returns a stable non-zero room identifier for a loaded interior tile.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return stable room key, or zero when the tile is not a loaded interior tile
     */
    long roomKey(int x, int y, int z);

    /**
     * Checks which bounded supply kinds are present in static containers on one loaded tile.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return bitmask of {@link #SUPPLY_FOOD}, {@link #SUPPLY_WATER} and
     *         {@link #SUPPLY_MEDICAL}, or zero when nothing was found
     */
    int containerMask(int x, int y, int z);

    /**
     * Checks whether a stand tile can approach a target tile across a shared edge.
     *
     * @param sourceX source stand tile x coordinate
     * @param sourceY source stand tile y coordinate
     * @param targetX target tile x coordinate
     * @param targetY target tile y coordinate
     * @param z integer floor shared by both tiles
     * @return true when the edge allows normal approach to the target
     */
    boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z);

    /**
     * Checks whether a cardinal neighbor can finish an autonomous route beside a target tile.
     * <p>
     * This includes normal approachable edges and door edges that the autonomous navigator may
     * open, so marker validation can reject any exterior or cross-room goal neighbor.
     *
     * @param sourceX source neighbor tile x coordinate
     * @param sourceY source neighbor tile y coordinate
     * @param targetX target tile x coordinate
     * @param targetY target tile y coordinate
     * @param z integer floor shared by both tiles
     * @return true when the neighbor can be chosen as an autonomous route goal beside the target
     */
    default boolean routeAccessible(int sourceX, int sourceY, int targetX, int targetY, int z) {
        return approachable(sourceX, sourceY, targetX, targetY, z);
    }

    /**
     * Returns the current world time of day as fractional hours.
     *
     * @return fractional hour in the range zero inclusive to 24 exclusive, or zero when unavailable
     */
    float timeOfDay();

    /**
     * Checks whether precipitation is currently active in the world.
     *
     * @return true when it is currently raining
     */
    boolean raining();

    /**
     * Indicates whether the outside temperature warrants shelter.
     *
     * @return true in cold weather
     */
    default boolean cold() {
        return false;
    }

    /**
     * Detects visible evidence of a disturbance without modifying the square.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z current floor
     * @return true for a corpse, shattered glass or a broken window
     */
    default boolean clue(int x, int y, int z) {
        return false;
    }
}
