package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.SafehouseUtils;
import com.avrix.api.utils.WorldDistanceUtils;
import io.github.brov3r.citizens.movement.WorldInteraction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.network.ServerMap;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Safe interior shelter checks and bounded interior marker search for citizens.
 * <p>
 * All checks inspect only loaded same-floor squares from the server map, never force chunk loads
 * and never open doors. Marker selection validates interior geometry and reachability through a
 * bounded local cardinal walk search without repeating a threat scan for each candidate; callers
 * verify {@link #safe(Citizen, int)} after actual arrival before granting recovery.
 */
final class Shelter {

    private static final Logger LOGGER = LoggerFactory.getLogger(Shelter.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final int MAX_PATH_VISITS =
            (LocalPerception.MAX_RADIUS * 2 + 1) * (LocalPerception.MAX_RADIUS * 2 + 1);
    private static final int[][] CARDINAL_DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Shelter() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * World geometry queries used by the pure interior marker search.
     */
    interface Terrain {

        /**
         * Checks whether a loaded same-floor square belongs to an interior room.
         *
         * @param x tile x coordinate
         * @param y tile y coordinate
         * @param z integer floor
         * @return true when the square is loaded and inside a building or player-built room
         */
        boolean interior(int x, int y, int z);

        /**
         * Checks whether a loaded same-floor square is free for a citizen to occupy.
         *
         * @param x tile x coordinate
         * @param y tile y coordinate
         * @param z integer floor
         * @return true when the square is walkable with no fire, occupants or safehouse
         */
        boolean free(int x, int y, int z);

        /**
         * Checks whether a target square can be approached from one cardinal source square.
         *
         * @param sourceX source tile x coordinate
         * @param sourceY source tile y coordinate
         * @param targetX target tile x coordinate
         * @param targetY target tile y coordinate
         * @param z integer floor shared by both tiles
         * @return true when the source can approach the loaded target without passages or climbing
         */
        boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z);

        /**
         * Checks whether a loaded cardinal walking edge can be traversed by the citizen.
         *
         * @param sourceX source tile x coordinate
         * @param sourceY source tile y coordinate
         * @param targetX target tile x coordinate
         * @param targetY target tile y coordinate
         * @param z integer floor shared by both tiles
         * @return true when the cardinal walking edge is passable
         */
        default boolean passable(int sourceX, int sourceY, int targetX, int targetY, int z) {
            return approachable(sourceX, sourceY, targetX, targetY, z);
        }
    }

    /**
     * Checks whether a citizen currently stands on a safe interior shelter tile.
     * <p>
     * The citizen's actual tile must be loaded and walkable, inside a room, free of fire, other
     * occupants and safehouse claims, and clear of valid zombies within the requested radius.
     *
     * @param npc citizen whose actual position and floor are checked
     * @param safeRadius radius used for the bounded loaded zombie scan
     * @return true when the actual position satisfies every safety condition
     */
    static boolean safe(Citizen npc, int safeRadius) {
        return safe(npc, safeRadius, null);
    }

    /**
     * Checks whether a citizen currently stands on a safe interior shelter tile while ignoring
     * its own projected moving object as an occupant.
     *
     * @param npc citizen whose actual position and floor are checked
     * @param safeRadius radius used for the bounded loaded zombie scan
     * @param self own projected moving object to ignore, or null when unavailable
     * @return true when the actual position satisfies every safety condition
     */
    static boolean safe(Citizen npc, int safeRadius, IsoMovingObject self) {
        if (npc == null) {
            return false;
        }
        ServerMap map = LocalPerception.readyMap();
        if (map == null) {
            return false;
        }
        IsoGridSquare square = loadedSquare(map, tile(npc.x()), tile(npc.y()), npc.z());
        if (square == null
                || !WorldInteraction.walkable(square)
                || !square.isInARoom()
                || hasFire(square)
                || hasOccupant(square, self)
                || inSafehouse(square)) {
            return false;
        }
        return LocalPerception.clearOfZombies(npc, safeRadius);
    }

    /**
     * Searches for a nearby interior marker whose approach ends beside it inside the room.
     * <p>
     * Attempts zero through two select the first, second and third nearest valid markers. A marker
     * requires at least one free interior cardinal neighbor and must have no accessible exterior
     * cardinal neighbor. Callers invoke this only after the current position failed a separate
     * safety check, so markers on the current tile or adjacent tiles are always skipped and no
     * duplicate threat scan is performed; the returned schedule target uses approach semantics.
     *
     * @param npc citizen whose position and floor define the search center
     * @param radius requested square search radius, clamped to {@link LocalPerception#MAX_RADIUS}
     * @param attempt zero-based marker attempt in the range 0..2
     * @return approach target for the selected marker, or null when no valid marker is available
     */
    static Routines.Target find(Citizen npc, int radius, int attempt) {
        return find(npc, radius, attempt, null);
    }

    /**
     * Searches for a reachable nearby interior marker whose approach ends beside it inside the
     * room while ignoring the citizen's own projection as an occupant.
     *
     * @param npc citizen whose position and floor define the search center
     * @param radius requested square search radius, clamped to {@link LocalPerception#MAX_RADIUS}
     * @param attempt zero-based marker attempt in the range 0..2
     * @param self own projected moving object to ignore, or null when unavailable
     * @return approach target for the selected reachable marker, or null when none is available
     */
    static Routines.Target find(Citizen npc, int radius, int attempt, IsoMovingObject self) {
        if (npc == null || radius <= 0 || attempt < 0 || attempt >= MAX_ATTEMPTS) {
            return null;
        }
        ServerMap map = LocalPerception.readyMap();
        if (map == null) {
            return null;
        }
        int scanRadius = Math.min(radius, LocalPerception.MAX_RADIUS);
        int[] marker = findReachableMarker(npc.x(), npc.y(), npc.z(), scanRadius, attempt,
                false, new WorldTerrain(map, self));
        if (marker == null) {
            return null;
        }
        return new Routines.Target(marker[0], marker[1], true);
    }

    /**
     * Selects an interior marker using pure bounded same-floor geometry.
     *
     * @param npcX citizen world x coordinate
     * @param npcY citizen world y coordinate
     * @param floor integer floor shared by the citizen and markers
     * @param radius requested square search radius, clamped to {@link LocalPerception#MAX_RADIUS}
     * @param attempt zero-based marker attempt in the range 0..2
     * @param currentSafe whether the citizen's current position is currently safe
     * @param terrain world geometry queries
     * @return selected marker tile coordinates, or null when no valid marker is available
     */
    static int[] findMarker(float npcX, float npcY, int floor, int radius, int attempt,
                            boolean currentSafe, Terrain terrain) {
        return findMarker(npcX, npcY, floor, radius, attempt, currentSafe, terrain, null);
    }

    /**
     * Selects a nearby interior marker reachable from the citizen position through a bounded
     * local search over loaded cardinal passable edges.
     *
     * @param npcX citizen world x coordinate
     * @param npcY citizen world y coordinate
     * @param floor integer floor shared by the citizen and markers
     * @param radius requested square search radius, clamped to {@link LocalPerception#MAX_RADIUS}
     * @param attempt zero-based marker attempt in the range 0..2
     * @param currentSafe whether the citizen's current position is currently safe
     * @param terrain world geometry queries
     * @return selected reachable marker tile coordinates, or null when none is available
     */
    static int[] findReachableMarker(float npcX, float npcY, int floor, int radius, int attempt,
                                     boolean currentSafe, Terrain terrain) {
        if (terrain == null || !Float.isFinite(npcX) || !Float.isFinite(npcY)
                || radius <= 0 || attempt < 0 || attempt >= MAX_ATTEMPTS) {
            return null;
        }
        int scanRadius = Math.min(radius, LocalPerception.MAX_RADIUS);
        Set<Long> reachable = reachableTiles(npcX, npcY, floor, scanRadius, terrain);
        return findMarker(npcX, npcY, floor, radius, attempt, currentSafe, terrain, reachable);
    }

    private static int[] findMarker(float npcX, float npcY, int floor, int radius, int attempt,
                                    boolean currentSafe, Terrain terrain, Set<Long> reachable) {
        if (terrain == null || !Float.isFinite(npcX) || !Float.isFinite(npcY)
                || radius <= 0 || attempt < 0 || attempt >= MAX_ATTEMPTS) {
            return null;
        }
        int scanRadius = Math.min(radius, LocalPerception.MAX_RADIUS);
        int centerX = tile(npcX);
        int centerY = tile(npcY);
        int limit = attempt + 1;
        int[][] best = new int[limit][];
        double[] bestDistance = new double[limit];
        int size = 0;
        for (int[] offset : LocalPerception.offsets()) {
            int ox = offset[0];
            int oy = offset[1];
            if (Math.abs(ox) > scanRadius || Math.abs(oy) > scanRadius) {
                continue;
            }
            int x = centerX + ox;
            int y = centerY + oy;
            if (!terrain.interior(x, y, floor)) {
                continue;
            }
            if (!currentSafe && isCurrentOrAdjacent(x, y, centerX, centerY)) {
                continue;
            }
            double distance = WorldDistanceUtils.distanceSquared2D(npcX, npcY,
                    x + 0.5f, y + 0.5f);
            if (size == limit
                    && !precedes(distance, x, y, bestDistance[limit - 1], best[limit - 1])) {
                continue;
            }
            if (!interiorNeighbors(x, y, floor, terrain, reachable)) {
                continue;
            }
            int insert = size;
            while (insert > 0 && precedes(distance, x, y,
                    bestDistance[insert - 1], best[insert - 1])) {
                insert--;
            }
            if (insert >= limit) {
                continue;
            }
            if (size < limit) {
                size++;
            }
            for (int index = size - 1; index > insert; index--) {
                best[index] = best[index - 1];
                bestDistance[index] = bestDistance[index - 1];
            }
            best[insert] = new int[]{x, y};
            bestDistance[insert] = distance;
        }
        if (attempt >= size) {
            return null;
        }
        return best[attempt];
    }

    private static Set<Long> reachableTiles(float npcX, float npcY, int floor, int scanRadius,
                                            Terrain terrain) {
        int centerX = tile(npcX);
        int centerY = tile(npcY);
        Set<Long> visited = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        visited.add(tileKey(centerX, centerY));
        queue.add(new int[]{centerX, centerY});
        while (!queue.isEmpty() && visited.size() < MAX_PATH_VISITS) {
            int[] current = queue.poll();
            for (int[] direction : CARDINAL_DIRECTIONS) {
                int nx = current[0] + direction[0];
                int ny = current[1] + direction[1];
                if (Math.abs(nx - centerX) > scanRadius
                        || Math.abs(ny - centerY) > scanRadius) {
                    continue;
                }
                long key = tileKey(nx, ny);
                if (visited.contains(key)) {
                    continue;
                }
                if (!terrain.passable(current[0], current[1], nx, ny, floor)) {
                    continue;
                }
                visited.add(key);
                queue.add(new int[]{nx, ny});
                if (visited.size() >= MAX_PATH_VISITS) {
                    break;
                }
            }
        }
        return visited;
    }

    private static long tileKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static boolean precedes(double distance, int x, int y,
                                    double otherDistance, int[] other) {
        if (distance != otherDistance) {
            return distance < otherDistance;
        }
        if (x != other[0]) {
            return x < other[0];
        }
        return y < other[1];
    }

    private static boolean isCurrentOrAdjacent(int x, int y, int centerX, int centerY) {
        return Math.abs(x - centerX) <= 1 && Math.abs(y - centerY) <= 1;
    }

    private static boolean interiorNeighbors(int x, int y, int floor, Terrain terrain,
                                             Set<Long> reachable) {
        boolean freeInterior = false;
        for (int[] direction : CARDINAL_DIRECTIONS) {
            int nx = x + direction[0];
            int ny = y + direction[1];
            if (!terrain.approachable(nx, ny, x, y, floor)) {
                continue;
            }
            if (!terrain.interior(nx, ny, floor)) {
                return false;
            }
            if (terrain.free(nx, ny, floor)
                    && (reachable == null || reachable.contains(tileKey(nx, ny)))) {
                freeInterior = true;
            }
        }
        return freeInterior;
    }

    private static IsoGridSquare loadedSquare(ServerMap map, int x, int y, int z) {
        if (map == null) {
            return null;
        }
        IsoGridSquare square = map.getGridSquare(x, y, z);
        if (square == null || square.getX() != x || square.getY() != y || square.getZ() != z) {
            return null;
        }
        return square;
    }

    private static boolean freeSquare(IsoGridSquare square, IsoMovingObject self) {
        return WorldInteraction.walkable(square)
                && !hasFire(square)
                && !hasOccupant(square, self)
                && !inSafehouse(square);
    }

    private static boolean hasFire(IsoGridSquare square) {
        try {
            return square.haveFire() || square.hasFireObject() || square.hasLitCampfire();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect fire state for shelter square", e);
            return true;
        }
    }

    private static boolean hasOccupant(IsoGridSquare square, IsoMovingObject self) {
        return hasOtherOccupant(square.getMovingObjects(), self);
    }

    /**
     * Checks whether a moving object list contains any non-null occupant other than the given
     * citizen projection.
     *
     * @param moving moving object list of a loaded square, may be null
     * @param self own projected moving object to ignore, may be null
     * @return true when at least one other occupant is present
     */
    static boolean hasOtherOccupant(List<?> moving, Object self) {
        if (moving == null || moving.isEmpty()) {
            return false;
        }
        for (int index = 0; index < moving.size(); index++) {
            Object object = moving.get(index);
            if (object != null && object != self) {
                return true;
            }
        }
        return false;
    }

    private static boolean inSafehouse(IsoGridSquare square) {
        try {
            return SafehouseUtils.getAt(square) != null;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect safehouse state for shelter square", e);
            return true;
        }
    }

    private static int tile(float coordinate) {
        return (int) Math.floor(coordinate);
    }

    private static final class WorldTerrain implements Terrain {

        private final ServerMap map;
        private final IsoMovingObject self;

        private WorldTerrain(ServerMap map, IsoMovingObject self) {
            this.map = map;
            this.self = self;
        }

        /**
         * Checks whether a loaded same-floor square belongs to a room.
         *
         * @param x tile x coordinate
         * @param y tile y coordinate
         * @param z integer floor
         * @return true when the square is loaded and inside a building or player-built room
         */
        @Override
        public boolean interior(int x, int y, int z) {
            IsoGridSquare square = loadedSquare(map, x, y, z);
            return square != null && square.isInARoom();
        }

        /**
         * Checks whether a loaded same-floor square is free for a citizen to occupy.
         *
         * @param x tile x coordinate
         * @param y tile y coordinate
         * @param z integer floor
         * @return true when the square is loaded and free of obstacles, fire, occupants and safehouses
         */
        @Override
        public boolean free(int x, int y, int z) {
            IsoGridSquare square = loadedSquare(map, x, y, z);
            return square != null && freeSquare(square, self);
        }

        /**
         * Checks whether a target square can be approached from one cardinal source square.
         *
         * @param sourceX source tile x coordinate
         * @param sourceY source tile y coordinate
         * @param targetX target tile x coordinate
         * @param targetY target tile y coordinate
         * @param z integer floor shared by both tiles
         * @return true when the source can approach the loaded target without passages or climbing
         */
        @Override
        public boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z) {
            return WorldInteraction.approachable(sourceX, sourceY, targetX, targetY, z);
        }

        /**
         * Checks whether a loaded cardinal walking edge is passable for normal walking, matching
         * the movement grid rules including already open doors.
         *
         * @param sourceX source tile x coordinate
         * @param sourceY source tile y coordinate
         * @param targetX target tile x coordinate
         * @param targetY target tile y coordinate
         * @param z integer floor shared by both tiles
         * @return true when both loaded squares are walkable and the shared edge is open
         */
        @Override
        public boolean passable(int sourceX, int sourceY, int targetX, int targetY, int z) {
            int dx = targetX - sourceX;
            int dy = targetY - sourceY;
            if (Math.abs(dx) + Math.abs(dy) != 1) {
                return false;
            }
            IsoGridSquare from = loadedSquare(map, sourceX, sourceY, z);
            IsoGridSquare to = loadedSquare(map, targetX, targetY, z);
            if (from == null || to == null
                    || !WorldInteraction.walkable(from)
                    || !WorldInteraction.walkable(to)) {
                return false;
            }
            if (from.testCollideAdjacentAdvanced(dx, dy, 0, false)
                    || from.isWallTo(to)
                    || from.isWindowTo(to)
                    || from.isDoorBlockedTo(to)
                    || from.isHoppableTo(to)) {
                return false;
            }
            IsoGridSquare owner = dx < 0 || dy < 0 ? from : to;
            return !hasFenceFlags(owner, dx == 0 && dy != 0);
        }
    }

    private static boolean hasFenceFlags(IsoGridSquare owner, boolean north) {
        return owner.has(north ? IsoFlagType.HoppableN : IsoFlagType.HoppableW)
                || owner.has(north ? IsoFlagType.TallHoppableN : IsoFlagType.TallHoppableW)
                || owner.getHoppableWall(north) != null;
    }
}
