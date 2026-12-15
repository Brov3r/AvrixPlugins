package io.github.brov3r.citizens.movement;

import zombie.core.properties.IsoPropertyType;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.objects.GridSquareEdgeFacingDirection;
import zombie.network.ServerMap;

/**
 * World collision and floor queries for cardinal grid movement.
 */
final class WorldGrid {

    private static final StepCheck DEFAULT_CHECK = new DefaultCheck();

    private WorldGrid() {
    }

    /**
     * Tests whether stepping between adjacent grid cells is allowed.
     */
    @FunctionalInterface
    interface StepCheck {
        /**
         * Checks whether moving from one grid cell to a cardinal neighbor is allowed.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when both cells are walkable and the edge between them is open
         */
        boolean canStep(int x, int y, int nx, int ny, int z);

        /**
         * Describes a climbable fence crossing between adjacent grid cells.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return climb descriptor when the edge can be crossed by climbing, or null when climbing is not supported
         */
        default Climb climb(int x, int y, int nx, int ny, int z) {
            return null;
        }

        /**
         * Returns extra traversal cost for moving through a grid cell.
         *
         * @param x cell x coordinate
         * @param y cell y coordinate
         * @param z vertical level of the cell
         * @return non-negative extra cost added to the step cost; zero when the cell has no extra cost
         */
        default int penalty(int x, int y, int z) {
            return 0;
        }

        /**
         * Describes an openable door or window crossing on a blocked cardinal edge.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return openable passage for the edge, or null when the edge is not a usable passage
         */
        default Passage passage(int x, int y, int nx, int ny, int z) {
            return null;
        }

        /**
         * Checks whether moving between two cells is allowed, including adjacent diagonals.
         * <p>
         * Cardinal moves delegate to {@link #canStep}. Diagonal moves require all four orthogonal
         * edges of the two-by-two cell block to be open and never use climbing.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when the cells are adjacent and the required walking edges are open
         */
        default boolean canWalk(int x, int y, int nx, int ny, int z) {
            int dx = nx - x;
            int dy = ny - y;
            if (Math.abs(dx) + Math.abs(dy) == 1) {
                return canStep(x, y, nx, ny, z);
            }
            if (Math.abs(dx) != 1 || Math.abs(dy) != 1) {
                return false;
            }
            return canStep(x, y, nx, y, z)
                    && canStep(nx, y, nx, ny, z)
                    && canStep(x, y, x, ny, z)
                    && canStep(x, ny, nx, ny, z);
        }

        /**
         * Checks whether a cell can finish an approach toward the destination cell.
         * <p>
         * The default implementation delegates to {@link #canWalk(int, int, int, int, int)}.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when the approach edge is allowed
         */
        default boolean canApproach(int x, int y, int nx, int ny, int z) {
            return canWalk(x, y, nx, ny, z);
        }
    }

    /**
     * Returns the step check backed by the loaded game world without forcing chunks to load.
     *
     * @return step check querying the current server map
     */
    static StepCheck defaultCheck() {
        return DEFAULT_CHECK;
    }

    /**
     * Checks a cardinal walking step using loaded grid squares from the server map.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @return true when both cells are walkable and no normal-walk obstacle or fence blocks the edge
     */
    static boolean canStep(int x, int y, int nx, int ny, int z) {
        int dx = nx - x;
        int dy = ny - y;
        if (Math.abs(dx) + Math.abs(dy) != 1) {
            return false;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return false;
        }
        IsoGridSquare from = map.getGridSquare(x, y, z);
        IsoGridSquare to = map.getGridSquare(nx, ny, z);
        if (!walkable(from) || !walkable(to)) {
            return false;
        }
        return canWalkEdge(from, to, dx, dy);
    }

    /**
     * Checks whether a fence between two adjacent cells can be climbed using loaded game squares.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @return climb descriptor for a low or tall fence, or null when the edge is not climbable
     */
    static Climb climb(int x, int y, int nx, int ny, int z) {
        int dx = nx - x;
        int dy = ny - y;
        if (Math.abs(dx) + Math.abs(dy) != 1) {
            return null;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return null;
        }
        IsoGridSquare from = map.getGridSquare(x, y, z);
        IsoGridSquare to = map.getGridSquare(nx, ny, z);
        if (!walkable(from) || !walkable(to)) {
            return null;
        }
        boolean north = isNorthSide(dx, dy);
        IsoGridSquare owner = edgeOwner(from, to, dx, dy);
        if (!climbEdgeClear(from, to, owner, north)) {
            return null;
        }
        if (isLowFence(owner, north)) {
            return new Climb(x, y, nx, ny, z, false);
        }
        if (isHighFence(map, from, to, owner, north, z)) {
            return new Climb(x, y, nx, ny, z, true);
        }
        return null;
    }

    /**
     * Returns extra traversal cost for a loaded grid cell from vegetation.
     *
     * @param x cell x coordinate
     * @param y cell y coordinate
     * @param z vertical level of the cell
     * @return additional movement cost, or zero when the square is unloaded or has no vegetation cost
     */
    static int penalty(int x, int y, int z) {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return 0;
        }
        IsoGridSquare square = map.getGridSquare(x, y, z);
        if (square == null) {
            return 0;
        }
        return hasVegetationPenalty(square) ? 15 : 0;
    }

    /**
     * Describes an openable door or window crossing on a blocked cardinal edge.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @return passage descriptor, or null when the edge has no usable passage
     */
    static Passage passage(int x, int y, int nx, int ny, int z) {
        return WorldPassage.lookup(x, y, nx, ny, z);
    }

    /**
     * Checks whether a loaded square applies the vanilla bush or hedge movement cost.
     *
     * @param square loaded grid square
     * @return true when the square contains a bush or has a low or high hedge movement property
     */
    private static boolean hasVegetationPenalty(IsoGridSquare square) {
        String movement = square.getProperties().get(IsoPropertyType.MOVEMENT);
        return square.hasBush()
                || "HedgeLow".equalsIgnoreCase(movement)
                || "HedgeHigh".equalsIgnoreCase(movement);
    }

    /**
     * Checks whether a loaded walkable square can finish an approach toward an adjacent target.
     * <p>
     * The source square must be walkable on the target floor and the target square must be loaded,
     * which permits solid furniture targets. The source must be able to reach the target and the
     * shared edge must not contain a wall, opening, window frame, hoppable edge, or fence.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx target cell x coordinate
     * @param ny target cell y coordinate
     * @param z vertical level shared by both cells
     * @return true when the target is loaded and reachable from the adjacent source cell
     */
    static boolean approachable(int x, int y, int nx, int ny, int z) {
        int dx = nx - x;
        int dy = ny - y;
        if (Math.abs(dx) + Math.abs(dy) != 1) {
            return false;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return false;
        }
        IsoGridSquare from = map.getGridSquare(x, y, z);
        IsoGridSquare to = map.getGridSquare(nx, ny, z);
        if (!walkable(from) || to == null || from.z != z || to.z != z) {
            return false;
        }
        if (!from.canReachTo(to)
                || from.isSomethingTo(to)
                || from.getDoorTo(to) != null
                || from.getWindowTo(to) != null
                || from.getWindowFrameTo(to) != null
                || from.isHoppableTo(to)) {
            return false;
        }
        IsoGridSquare owner = usesSourceSquare(dx, dy) ? from : to;
        return !hasFenceFlags(owner, isNorthSide(dx, dy));
    }

    /**
     * Checks whether walking between two cells is allowed, including adjacent diagonals.
     *
     * @param x source cell x coordinate
     * @param y source cell y coordinate
     * @param nx destination cell x coordinate
     * @param ny destination cell y coordinate
     * @param z vertical level shared by both cells
     * @return true when the cells are adjacent and the required walking edges are open
     */
    static boolean canWalk(int x, int y, int nx, int ny, int z) {
        int dx = nx - x;
        int dy = ny - y;
        if (Math.abs(dx) + Math.abs(dy) == 1) {
            return canStep(x, y, nx, ny, z);
        }
        if (Math.abs(dx) != 1 || Math.abs(dy) != 1) {
            return false;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return false;
        }
        IsoGridSquare from = map.getGridSquare(x, y, z);
        IsoGridSquare horizontal = map.getGridSquare(nx, y, z);
        IsoGridSquare vertical = map.getGridSquare(x, ny, z);
        IsoGridSquare to = map.getGridSquare(nx, ny, z);
        if (!walkable(from) || !walkable(horizontal) || !walkable(vertical) || !walkable(to)) {
            return false;
        }
        if (!canWalkEdge(from, horizontal, dx, 0)
                || !canWalkEdge(horizontal, to, 0, dy)
                || !canWalkEdge(from, vertical, 0, dy)
                || !canWalkEdge(vertical, to, dx, 0)) {
            return false;
        }
        return !from.testCollideAdjacentAdvanced(dx, dy, 0, false);
    }

    /**
     * Checks whether the shared edge between two cardinal neighbors is open for normal walking.
     *
     * @param from source square
     * @param to destination square
     * @param dx cardinal horizontal delta
     * @param dy cardinal vertical delta
     * @return true when collision, wall, window, door, and climb flags allow normal walking
     */
    private static boolean canWalkEdge(IsoGridSquare from, IsoGridSquare to, int dx, int dy) {
        if (from.testCollideAdjacentAdvanced(dx, dy, 0, false)
                || from.isWallTo(to)
                || from.isWindowTo(to)
                || from.isDoorBlockedTo(to)
                || from.isHoppableTo(to)) {
            return false;
        }
        IsoGridSquare owner = edgeOwner(from, to, dx, dy);
        return !hasFenceFlags(owner, isNorthSide(dx, dy));
    }

    /**
     * Checks whether a fence edge carries low or tall hoppable flags that normal walking must reject.
     *
     * @param owner square that owns the north or west edge
     * @param north true for a north/south edge, false for a west/east edge
     * @return true when the edge has any hoppable fence flags
     */
    static boolean hasFenceFlags(IsoGridSquare owner, boolean north) {
        return owner.has(hoppableFlag(north))
                || owner.has(tallHoppableFlag(north))
                || owner.getHoppableWall(north) != null;
    }

    /**
     * Checks that a climb edge has no window, window frame, door, stairs, or water obstacles.
     *
     * @param from source square
     * @param to destination square
     * @param owner square that owns the north or west edge
     * @param north true for a north/south edge, false for a west/east edge
     * @return true when common climb obstacles are absent
     */
    private static boolean climbEdgeClear(IsoGridSquare from, IsoGridSquare to,
            IsoGridSquare owner, boolean north) {
        GridSquareEdgeFacingDirection facing = facing(north);
        if (owner.isWindow(facing)
                || owner.getWindow(facing) != null
                || owner.getWindowFrame(facing) != null
                || owner.has(north ? IsoFlagType.WindowN : IsoFlagType.WindowW)
                || owner.isDoor(facing)
                || owner.has(north ? IsoFlagType.DoorWallN : IsoFlagType.DoorWallW)
                || from.isWindowTo(to)
                || from.isDoorBlockedTo(to)
                || from.isStairBlockedTo(to)) {
            return false;
        }
        return !to.has(IsoFlagType.water);
    }

    /**
     * Checks whether the edge is a low fence with an actual hoppable object and no non-hoppable wall.
     *
     * @param owner square that owns the north or west edge
     * @param north true for a north/south edge, false for a west/east edge
     * @return true when the edge is a valid low fence
     */
    private static boolean isLowFence(IsoGridSquare owner, boolean north) {
        GridSquareEdgeFacingDirection facing = facing(north);
        if (!owner.has(hoppableFlag(north))) {
            return false;
        }
        IsoObject hop = owner.getHoppableOrWindowFrame(facing);
        return hop != null
                && hop.isHoppable(facing)
                && !owner.hasNonHoppableWall(north);
    }

    /**
     * Checks whether the edge is a tall hoppable fence that passes vanilla climb-over-wall conditions.
     *
     * @param map loaded server map
     * @param from source square
     * @param to destination square
     * @param owner square that owns the north or west edge
     * @param north true for a north/south edge, false for a west/east edge
     * @param z vertical level shared by both cells
     * @return true when the edge is a valid tall fence climb
     */
    private static boolean isHighFence(ServerMap map, IsoGridSquare from, IsoGridSquare to,
            IsoGridSquare owner, boolean north, int z) {
        if ((!owner.has(tallHoppableFlag(north)) && owner.getHoppableWall(north) == null)
                || owner.hasNonHoppableWall(north)
                || from.haveRoof
                || to.haveRoof
                || from.getBuilding() != null
                || to.getBuilding() != null
                || owner.has(IsoFlagType.CantClimb)
                || !owner.has(IsoObjectType.wall)
                || !owner.has(collideFlag(north))
                || owner.has(hoppableFlag(north))) {
            return false;
        }
        IsoGridSquare aboveFrom = map.getGridSquare(from.x, from.y, z + 1);
        IsoGridSquare aboveTo = map.getGridSquare(to.x, to.y, z + 1);
        IsoGridSquare aboveOwner = owner == from ? aboveFrom : aboveTo;
        IsoFlagType collide = collideFlag(north);
        if (blocksClimbAbove(aboveFrom)
                || blocksClimbAbove(aboveTo)
                || (aboveOwner != null && aboveOwner.has(collide))) {
            return false;
        }
        return !to.has(IsoFlagType.water)
                && (to.TreatAsSolidFloor() || to.HasStairsBelow());
    }

    /**
     * Checks whether the square above blocks climbing with a sloped roof without an eave.
     *
     * @param above square directly above the cell, or null when loaded
     * @return true when the roof above prevents climbing
     */
    private static boolean blocksClimbAbove(IsoGridSquare above) {
        return above != null && above.HasSlopedRoof() && !above.HasEave();
    }

    private static IsoGridSquare edgeOwner(IsoGridSquare from, IsoGridSquare to, int dx, int dy) {
        return usesSourceSquare(dx, dy) ? from : to;
    }

    /**
     * Returns whether a cardinal move uses the source square as the owner of its north or west edge.
     *
     * @param dx horizontal grid delta
     * @param dy vertical grid delta
     * @return true for north and west moves, false for south and east moves
     */
    static boolean usesSourceSquare(int dx, int dy) {
        return dx < 0 || dy < 0;
    }

    /**
     * Returns whether a cardinal move crosses a north/south edge rather than a west/east edge.
     *
     * @param dx horizontal grid delta
     * @param dy vertical grid delta
     * @return true for north and south moves, false for west and east moves
     */
    static boolean isNorthSide(int dx, int dy) {
        return dx == 0 && dy != 0;
    }

    private static IsoFlagType hoppableFlag(boolean north) {
        return north ? IsoFlagType.HoppableN : IsoFlagType.HoppableW;
    }

    private static IsoFlagType tallHoppableFlag(boolean north) {
        return north ? IsoFlagType.TallHoppableN : IsoFlagType.TallHoppableW;
    }

    private static IsoFlagType collideFlag(boolean north) {
        return north ? IsoFlagType.collideN : IsoFlagType.collideW;
    }

    private static GridSquareEdgeFacingDirection facing(boolean north) {
        return north ? GridSquareEdgeFacingDirection.NORTH_SOUTH : GridSquareEdgeFacingDirection.EAST_WEST;
    }

    /**
     * Checks whether a loaded square is walkable for normal grid movement.
     *
     * @param square grid square resolved from the loaded server map, may be null
     * @return true when the square exists with a floor and none of the blocking surface features
     */
    static boolean walkable(IsoGridSquare square) {
        return square != null
                && square.hasFloor()
                && !square.isSolid()
                && !square.isSolidTrans()
                && !square.has(IsoObjectType.tree)
                && !square.HasStairs()
                && !square.hasSlopedSurface()
                && !square.isWaterSquare()
                && !square.isVehicleIntersecting();
    }

    /**
     * Step check backed by the loaded server map.
     */
    private static final class DefaultCheck implements StepCheck {

        /**
         * Checks a cardinal walking step using loaded grid squares.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when normal walking between the cells is allowed
         */
        @Override
        public boolean canStep(int x, int y, int nx, int ny, int z) {
            return WorldGrid.canStep(x, y, nx, ny, z);
        }

        /**
         * Checks whether the edge between adjacent cells can be climbed as a low or tall fence.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return climb descriptor for a climbable fence, or null when climbing is not allowed
         */
        @Override
        public Climb climb(int x, int y, int nx, int ny, int z) {
            return WorldGrid.climb(x, y, nx, ny, z);
        }

        /**
         * Returns extra traversal cost for a loaded grid cell from vegetation.
         *
         * @param x cell x coordinate
         * @param y cell y coordinate
         * @param z vertical level of the cell
         * @return additional movement cost, or zero when the square is unloaded or has no vegetation cost
         */
        @Override
        public int penalty(int x, int y, int z) {
            return WorldGrid.penalty(x, y, z);
        }

        /**
         * Describes an openable door or window crossing on a blocked cardinal edge.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return passage descriptor, or null when the edge has no usable passage
         */
        @Override
        public Passage passage(int x, int y, int nx, int ny, int z) {
            return WorldGrid.passage(x, y, nx, ny, z);
        }

        /**
         * Checks walking between adjacent cells, using a diagonal collision check for diagonal moves.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when the move is open for normal walking
         */
        @Override
        public boolean canWalk(int x, int y, int nx, int ny, int z) {
            return WorldGrid.canWalk(x, y, nx, ny, z);
        }
    }
}
