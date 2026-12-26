package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.WorldDistanceUtils;
import io.github.brov3r.citizens.movement.WorldInteraction;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;
import zombie.network.ServerMap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Bounded local perception and escape geometry for citizen personality behavior.
 * <p>
 * Scans loaded same-floor squares around a citizen using only grid squares and their moving
 * objects, with a bounded radius and object budget. Near squares are visited first so budget
 * exhaustion still favors nearby entities. Does not use global entity lists.
 */
final class LocalPerception {

    /**
     * Maximum square radius scanned around a citizen.
     */
    static final int MAX_RADIUS = 8;

    /**
     * Maximum moving objects examined during one local scan.
     */
    static final int MAX_OBJECTS = 128;

    /**
     * Number of escape directions attempted when fleeing.
     */
    static final int MAX_ESCAPE_DIRECTIONS = 3;

    private static final double ESCAPE_SPREAD = Math.PI / 4.0;
    private static final double[] ESCAPE_OFFSETS = {0.0, ESCAPE_SPREAD, -ESCAPE_SPREAD};
    private static final int[][] OFFSETS = buildOffsets();
    private static final TileWalkability DEFAULT_WALKABILITY = LocalPerception::defaultWalkable;

    private LocalPerception() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Horizontal world position of a perceived threat.
     *
     * @param x threat world x coordinate
     * @param y threat world y coordinate
     */
    record Threat(float x, float y) {
    }

    /**
     * Result of one local perception scan.
     *
     * @param threat closest alive non-fake zombie within danger radius, or null
     * @param social social player token selected within social radius, or null
     * @param socialX world x coordinate of the selected social player
     * @param socialY world y coordinate of the selected social player
     * @param socialZ world z coordinate of the selected social player
     * @param overflow whether the object budget was exhausted before the scan completed
     * @param <P> type of the social candidate token
     */
    record Sighting<P>(Threat threat, P social, float socialX, float socialY, float socialZ,
                       boolean overflow) {

        /**
         * Creates an empty sighting with no threat, no social candidate, and no overflow.
         *
         * @param <P> type of the social candidate token
         * @return empty sighting
         */
        static <P> Sighting<P> empty() {
            return new Sighting<>(null, null, 0f, 0f, 0f, false);
        }
    }

    /**
     * Resolves the moving objects of a loaded same-floor square.
     */
    @FunctionalInterface
    interface MovingObjectsLookup {

        /**
         * Returns the moving objects of a loaded square, or null when the square is missing.
         *
         * @param x tile x coordinate
         * @param y tile y coordinate
         * @param z integer floor
         * @return moving object list, or null when the square is not loaded
         */
        List<IsoMovingObject> movingObjects(int x, int y, int z);
    }

    /**
     * Result of one bounded zombie scan.
     *
     * @param nearest nearest matching valid zombie, or null when none was found
     * @param complete true when every scanned square was present and the object budget was not
     *                 exhausted
     * @param count number of matching valid zombies found within the scan radius
     */
    record ZombieScan(IsoZombie nearest, boolean complete, int count) {

        /**
         * Creates a zombie scan without an explicit count.
         *
         * @param nearest nearest matching valid zombie, or null when none was found
         * @param complete true when the scan completed without missing squares or overflow
         */
        ZombieScan(IsoZombie nearest, boolean complete) {
            this(nearest, complete, nearest == null ? 0 : 1);
        }
    }

    /**
     * Result of one bounded zombie threat scan including the total count of matching zombies.
     *
     * @param nearest nearest matching valid zombie position, or null when none was found
     * @param count number of matching valid zombies found within the scan radius
     * @param complete true when every scanned square was present and the object budget was not
     *                 exhausted
     */
    record ThreatScan(Threat nearest, int count, boolean complete) {

        /**
         * Creates an empty incomplete threat scan.
         *
         * @return empty threat scan
         */
        static ThreatScan none() {
            return new ThreatScan(null, 0, false);
        }
    }

    /**
     * Checks whether a tile is loaded and walkable for same-floor escape targets.
     */
    @FunctionalInterface
    interface TileWalkability {

        /**
         * Checks whether the given tile is loaded and walkable.
         *
         * @param x tile x coordinate
         * @param y tile y coordinate
         * @param z integer floor
         * @return true when the tile is loaded and walkable
         */
        boolean walkable(int x, int y, int z);
    }

    /**
     * Performs one bounded local perception scan around a citizen.
     * <p>
     * Only enabled features are evaluated. The scan returns empty without touching the world when
     * the server world is not loaded, and never returns a greeting candidate when the object
     * budget overflowed.
     *
     * @param npc citizen whose position and floor define the scan center
     * @param profile personality profile providing search radii and social settings
     * @param scanThreat whether threats should be collected
     * @param scanSocial whether social players should be collected
     * @return perception result for this scan
     */
    static Sighting<IsoPlayer> sense(Citizen npc, Personalities.Profile profile,
                                     boolean scanThreat, boolean scanSocial) {
        if (npc == null || profile == null || (!scanThreat && !scanSocial)) {
            return Sighting.empty();
        }
        float dangerRadius = scanThreat ? effectiveRadius(profile.dangerRadius()) : 0f;
        float socialRadius = scanSocial ? effectiveRadius(profile.socialRadius()) : 0f;
        return sense(npc, dangerRadius, socialRadius);
    }

    static Sighting<IsoPlayer> sense(Citizen npc, float dangerRadius, float socialRadius) {
        ServerMap map = readyMap();
        if (map == null) {
            return Sighting.empty();
        }
        boolean scanThreat = dangerRadius > 0;
        boolean scanSocial = socialRadius > 0;
        int radius = (int) Math.ceil(Math.max(dangerRadius, socialRadius));
        if (radius <= 0) {
            return Sighting.empty();
        }
        int centerX = tile(npc.x());
        int centerY = tile(npc.y());
        int floor = npc.z();
        Threat threat = null;
        IsoPlayer social = null;
        float socialX = 0f;
        float socialY = 0f;
        float socialZ = 0f;
        double threatDistance = Double.POSITIVE_INFINITY;
        double socialDistance = Double.POSITIVE_INFINITY;
        boolean overflow = false;
        int inspected = 0;
        for (int[] offset : OFFSETS) {
            int ox = offset[0];
            int oy = offset[1];
            if (Math.abs(ox) > radius || Math.abs(oy) > radius) {
                continue;
            }
            IsoGridSquare square = map.getGridSquare(centerX + ox, centerY + oy, floor);
            if (square == null) {
                continue;
            }
            List<IsoMovingObject> moving = square.getMovingObjects();
            for (int index = 0; index < moving.size(); index++) {
                if (inspected >= MAX_OBJECTS) {
                    overflow = true;
                    break;
                }
                IsoMovingObject object = moving.get(index);
                inspected++;
                if (object == null) {
                    continue;
                }
                if (object instanceof IsoZombie zombie) {
                    if (!scanThreat || !validZombie(zombie, map)
                            || !ZombieEncounterRules.sameFloor(zombie.getZ(), floor)
                            || !WorldDistanceUtils.isWithinRadius(npc.x(), npc.y(),
                            zombie.getX(), zombie.getY(), dangerRadius)) {
                        continue;
                    }
                    double distance = WorldDistanceUtils.distanceSquared2D(npc.x(), npc.y(),
                            zombie.getX(), zombie.getY());
                    if (threat == null || distance < threatDistance) {
                        threat = new Threat(zombie.getX(), zombie.getY());
                        threatDistance = distance;
                    }
                } else if (object instanceof IsoPlayer player) {
                    if (!scanSocial || !validPlayer(player)
                            || !ZombieEncounterRules.sameFloor(player.getZ(), floor)
                            || !WorldDistanceUtils.isWithinRadius(npc.x(), npc.y(),
                            player.getX(), player.getY(), socialRadius)) {
                        continue;
                    }
                    double distance = WorldDistanceUtils.distanceSquared2D(npc.x(), npc.y(),
                            player.getX(), player.getY());
                    if (social == null || distance < socialDistance) {
                        social = player;
                        socialX = player.getX();
                        socialY = player.getY();
                        socialZ = player.getZ();
                        socialDistance = distance;
                    }
                }
            }
            if (overflow) {
                break;
            }
        }
        return new Sighting<>(threat, social, socialX, socialY, socialZ, overflow);
    }

    /**
     * Finds the nearest valid zombie within a bounded loaded same-floor radius.
     * <p>
     * The search inspects at most {@link #MAX_OBJECTS} moving objects across loaded squares up
     * to {@link #MAX_RADIUS} tiles away. Invalid, fake-dead, dead, out-of-range, off-floor and
     * filtered zombies are ignored. Missing squares and budget exhaustion do not fail the search;
     * the nearest candidate found so far is returned.
     *
     * @param npc citizen whose position and floor define the scan center
     * @param radius requested square radius, clamped to {@link #MAX_RADIUS}
     * @param filter additional zombie acceptance predicate
     * @return nearest accepted zombie, or null when none was found or the world is not ready
     */
    static IsoZombie nearestZombie(Citizen npc, int radius, Predicate<IsoZombie> filter) {
        if (npc == null) {
            return null;
        }
        ServerMap map = readyMap();
        if (map == null) {
            return null;
        }
        return scanZombies(npc.x(), npc.y(), npc.z(), radius, filter, map,
                (x, y, z) -> movingObjectsAt(map, x, y, z)).nearest();
    }

    /**
     * Checks whether no valid zombie exists within a bounded loaded same-floor radius.
     * <p>
     * This uses the same square and object scan as {@link #nearestZombie(Citizen, int, Predicate)}
     * but fails closed: an unready world, missing loaded square, exhausted object budget or any
     * valid zombie in range returns false.
     *
     * @param npc citizen whose position and floor define the scan center
     * @param radius requested square radius, clamped to {@link #MAX_RADIUS}
     * @return true only when the complete bounded scan found no valid zombie
     */
    static boolean clearOfZombies(Citizen npc, int radius) {
        if (npc == null) {
            return false;
        }
        ServerMap map = readyMap();
        if (map == null) {
            return false;
        }
        return clearOfZombies(npc.x(), npc.y(), npc.z(), radius, map,
                (x, y, z) -> movingObjectsAt(map, x, y, z));
    }

    /**
     * Checks whether a bounded zombie scan of explicit square data is complete and clear.
     *
     * @param centerX center world x coordinate
     * @param centerY center world y coordinate
     * @param floor integer floor scanned by both center and squares
     * @param radius requested square radius, clamped to {@link #MAX_RADIUS}
     * @param map loaded server map used to validate zombie identity, may be null in headless scans
     * @param lookup provider of moving objects per square, returning null for a missing square
     * @return true only when the scan completed without missing squares, overflow or danger
     */
    static boolean clearOfZombies(float centerX, float centerY, int floor, int radius,
                                  ServerMap map, MovingObjectsLookup lookup) {
        ZombieScan scan = scanZombies(centerX, centerY, floor, radius,
                zombie -> true, map, lookup);
        return scan.complete() && scan.nearest() == null;
    }

    /**
     * Scans loaded same-floor squares near a center using a bounded near-first object budget.
     *
     * @param centerX center world x coordinate
     * @param centerY center world y coordinate
     * @param floor integer floor scanned by both center and squares
     * @param radius requested square radius, clamped to {@link #MAX_RADIUS}
     * @param filter additional zombie acceptance predicate
     * @param map loaded server map used to validate zombie identity, may be null in headless scans
     * @param lookup provider of moving objects per square, returning null for a missing square
     * @return nearest accepted zombie, count of matching zombies and whether the scan completed
     *         without missing squares or object budget exhaustion
     */
    static ZombieScan scanZombies(float centerX, float centerY, int floor, int radius,
                                  Predicate<IsoZombie> filter, ServerMap map,
                                  MovingObjectsLookup lookup) {
        if (lookup == null || filter == null || radius <= 0
                || !Float.isFinite(centerX) || !Float.isFinite(centerY)) {
            return new ZombieScan(null, false, 0);
        }
        int scanRadius = Math.min(radius, MAX_RADIUS);
        int centerTileX = tile(centerX);
        int centerTileY = tile(centerY);
        IsoZombie nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int count = 0;
        boolean complete = true;
        int inspected = 0;
        for (int[] offset : OFFSETS) {
            int ox = offset[0];
            int oy = offset[1];
            if (Math.abs(ox) > scanRadius || Math.abs(oy) > scanRadius) {
                continue;
            }
            List<IsoMovingObject> moving = lookup.movingObjects(
                    centerTileX + ox, centerTileY + oy, floor);
            if (moving == null) {
                complete = false;
                continue;
            }
            for (int index = 0; index < moving.size(); index++) {
                if (inspected >= MAX_OBJECTS) {
                    return new ZombieScan(nearest, false, count);
                }
                IsoMovingObject object = moving.get(index);
                inspected++;
                if (!(object instanceof IsoZombie zombie)) {
                    continue;
                }
                if (map == null) {
                    complete = false;
                    continue;
                }
                if (!validZombie(zombie, map)
                        || !ZombieEncounterRules.sameFloor(zombie.getZ(), floor)
                        || !WorldDistanceUtils.isWithinRadius(centerX, centerY,
                        zombie.getX(), zombie.getY(), scanRadius)
                        || !filter.test(zombie)) {
                    continue;
                }
                count++;
                double distance = WorldDistanceUtils.distanceSquared2D(centerX, centerY,
                        zombie.getX(), zombie.getY());
                if (nearest == null || distance < nearestDistance) {
                    nearest = zombie;
                    nearestDistance = distance;
                }
            }
        }
        return new ZombieScan(nearest, complete, count);
    }

    /**
     * Scans bounded loaded same-floor squares for valid zombie threats and their count.
     * <p>
     * The search uses the same near-first square order, {@link #MAX_RADIUS} clamp and
     * {@link #MAX_OBJECTS} object budget as {@link #scanZombies(float, float, int, int, Predicate,
     * ServerMap, MovingObjectsLookup)}. Missing loaded squares and budget exhaustion do not fail
     * the scan; the nearest threat and count found so far are returned.
     *
     * @param npc citizen whose position and floor define the scan center
     * @param radius requested square radius, clamped to {@link #MAX_RADIUS}
     * @return nearest zombie threat, matching zombie count and completion flag
     */
    static ThreatScan scanThreats(Citizen npc, int radius) {
        if (npc == null) {
            return ThreatScan.none();
        }
        ServerMap map = readyMap();
        if (map == null) {
            return ThreatScan.none();
        }
        return scanThreats(npc.x(), npc.y(), npc.z(), radius, map,
                (x, y, z) -> movingObjectsAt(map, x, y, z), zombie -> true);
    }

    /**
     * Scans bounded same-floor squares of explicit data for valid zombie threats and their count.
     *
     * @param centerX center world x coordinate
     * @param centerY center world y coordinate
     * @param floor integer floor scanned by both center and squares
     * @param radius requested square radius, clamped to {@link #MAX_RADIUS}
     * @param map loaded server map used to validate zombie identity, may be null in headless scans
     * @param lookup provider of moving objects per square, returning null for a missing square
     * @param filter additional zombie acceptance predicate
     * @return nearest zombie threat, matching zombie count and completion flag
     */
    static ThreatScan scanThreats(float centerX, float centerY, int floor, int radius,
                                  ServerMap map, MovingObjectsLookup lookup,
                                  Predicate<IsoZombie> filter) {
        ZombieScan scan = scanZombies(centerX, centerY, floor, radius, filter, map, lookup);
        IsoZombie nearest = scan.nearest();
        Threat threat = nearest == null
                ? null : new Threat(nearest.getX(), nearest.getY());
        return new ThreatScan(threat, scan.count(), scan.complete());
    }

    /**
     * Plans an escape tile away from a threat for the given citizen.
     *
     * @param npc fleeing citizen
     * @param threat perceived threat position
     * @param fleeDistance requested flee distance in tiles
     * @return escape target tile, or null when no safe escape was found
     */
    static Routines.Target escape(Citizen npc, Threat threat, int fleeDistance) {
        if (npc == null || threat == null) {
            return null;
        }
        return escapeTarget(npc.x(), npc.y(), npc.z(), threat.x(), threat.y(),
                fleeDistance, DEFAULT_WALKABILITY);
    }

    /**
     * Plans an escape target tile using pure same-floor geometry.
     * <p>
     * Tries up to three directions away from the threat. Each candidate requires both its target
     * tile and the cardinal tile Navigator.come stops on adjacent to the target to be loaded and
     * walkable, and the adjacent approach endpoint must be strictly farther from the threat than
     * the citizen's current position.
     *
     * @param citizenX citizen world x coordinate
     * @param citizenY citizen world y coordinate
     * @param z integer floor shared by the citizen and threat
     * @param threatX threat world x coordinate
     * @param threatY threat world y coordinate
     * @param fleeDistance requested flee distance in tiles, clamped to at least one tile
     * @param walkability loaded tile walkability predicate
     * @return escape target tile, or null when no direction is safe
     */
    static Routines.Target escapeTarget(float citizenX, float citizenY, int z,
                                        float threatX, float threatY, int fleeDistance,
                                        TileWalkability walkability) {
        if (!Float.isFinite(citizenX) || !Float.isFinite(citizenY)
                || !Float.isFinite(threatX) || !Float.isFinite(threatY)
                || walkability == null) {
            return null;
        }
        double awayX = (double) citizenX - threatX;
        double awayY = (double) citizenY - threatY;
        double baseAngle = awayX == 0.0 && awayY == 0.0
                ? 0.0 : Math.atan2(awayY, awayX);
        int distance = Math.max(1, fleeDistance);
        int citizenTileX = tile(citizenX);
        int citizenTileY = tile(citizenY);
        double currentDistance = Math.hypot(awayX, awayY);
        for (int index = 0;
                index < MAX_ESCAPE_DIRECTIONS && index < ESCAPE_OFFSETS.length;
                index++) {
            double angle = baseAngle + ESCAPE_OFFSETS[index];
            int targetX = tile((float) (citizenX + Math.cos(angle) * distance));
            int targetY = tile((float) (citizenY + Math.sin(angle) * distance));
            if (targetX == citizenTileX && targetY == citizenTileY) {
                continue;
            }
            if (!walkability.walkable(targetX, targetY, z)) {
                continue;
            }
            int[] endpoint = approachEndpoint(targetX, targetY, citizenTileX, citizenTileY);
            if (endpoint == null
                    || (endpoint[0] == citizenTileX && endpoint[1] == citizenTileY)
                    || !walkability.walkable(endpoint[0], endpoint[1], z)) {
                continue;
            }
            double endpointDistance = Math.hypot(endpoint[0] + 0.5 - threatX,
                    endpoint[1] + 0.5 - threatY);
            if (!(endpointDistance > currentDistance)) {
                continue;
            }
            return new Routines.Target(targetX, targetY);
        }
        return null;
    }

    private static int[] approachEndpoint(int targetX, int targetY,
                                          int citizenTileX, int citizenTileY) {
        int dx = citizenTileX - targetX;
        int dy = citizenTileY - targetY;
        if (dx == 0 && dy == 0) {
            return null;
        }
        if (Math.abs(dx) >= Math.abs(dy) && dx != 0) {
            return new int[]{targetX + Integer.signum(dx), targetY};
        }
        return new int[]{targetX, targetY + Integer.signum(dy)};
    }

    /**
     * Checks whether a zombie is alive, not fake-dead, and present in the loaded server zombie map.
     *
     * @param zombie zombie candidate to validate, may be null
     * @param map loaded server map, may be null
     * @return true when the zombie is valid and matches its online id in the given map
     */
    static boolean validZombie(IsoZombie zombie, ServerMap map) {
        if (zombie == null || map == null || map.zombieMap == null) {
            return false;
        }
        if (zombie.isFakeDead() || !zombie.isAlive() || zombie.isDead()) {
            return false;
        }
        short zombieId = zombie.getOnlineID();
        return zombieId != -1 && map.zombieMap.get(zombieId) == zombie;
    }

    private static boolean validPlayer(IsoPlayer player) {
        if (!player.isAlive() || player.isDead()) {
            return false;
        }
        short playerId = player.getOnlineID();
        return playerId >= 0 && GameServer.IDToPlayerMap.get(playerId) == player;
    }

    private static float effectiveRadius(int radius) {
        if (radius <= 0) {
            return 0f;
        }
        return Math.min(radius, MAX_RADIUS);
    }

    private static boolean defaultWalkable(int x, int y, int z) {
        ServerMap map = readyMap();
        if (map == null) {
            return false;
        }
        return WorldInteraction.walkable(map.getGridSquare(x, y, z));
    }

    /**
     * Returns the loaded server map when the server world is ready for loaded-square queries.
     *
     * @return ready server map, or null when the map or world is not available
     */
    static ServerMap readyMap() {
        ServerMap map = ServerMap.instance;
        if (map == null || map.cellMap == null || IsoWorld.instance == null) {
            return null;
        }
        return map;
    }

    private static List<IsoMovingObject> movingObjectsAt(ServerMap map, int x, int y, int z) {
        IsoGridSquare square = map.getGridSquare(x, y, z);
        return square == null ? null : square.getMovingObjects();
    }

    /**
     * Returns the bounded near-first tile offsets scanned around a center tile.
     *
     * @return shared offset array covering every tile within {@link #MAX_RADIUS}
     */
    static int[][] offsets() {
        return OFFSETS;
    }

    private static int[][] buildOffsets() {
        List<int[]> offsets = new ArrayList<>();
        for (int ox = -MAX_RADIUS; ox <= MAX_RADIUS; ox++) {
            for (int oy = -MAX_RADIUS; oy <= MAX_RADIUS; oy++) {
                offsets.add(new int[]{ox, oy});
            }
        }
        offsets.sort(Comparator.comparingInt((int[] offset) ->
                        offset[0] * offset[0] + offset[1] * offset[1])
                .thenComparingInt(offset -> Math.max(Math.abs(offset[0]), Math.abs(offset[1])))
                .thenComparingInt(offset -> offset[0])
                .thenComparingInt(offset -> offset[1]));
        return offsets.toArray(new int[0][]);
    }

    private static int tile(float coordinate) {
        return (int) Math.floor(coordinate);
    }
}
