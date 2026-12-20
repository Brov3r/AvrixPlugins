package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Bounded goal selection for temporary groups and individual stored citizens.
 * <p>
 * Goals are selected only when called for an active tracked citizen and never schedule background
 * work. A shared per-group objective covers night or rain shelter, unvisited building exploration,
 * bounded container inspection for food, water and medical supplies, group rest and waiting for
 * stragglers. Visited rooms, unreachable rooms and dangerous points are remembered with a time to
 * live. Planning scans are always separated by the configured interval, including after arrival or
 * danger invalidation. Actions are requested only as simulated activities through the supplied
 * predicate, and null is returned while the citizen is resting, waiting or busy.
 */
final class SurvivalGoals {

    private static final int[][] CARDINAL_DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[] FLANK_OFFSETS = {2, -2, 3, -3};
    private static final int MAX_SOCIAL_CANDIDATES = 8;
    private static final int MAX_ROOM_FAILURES = 2;
    private static final long HOLD_TIMEOUT_MULTIPLIER = 2L;
    private static final long OBJECTIVE_LIFETIME_MULTIPLIER = 4L;
    private static final double SUPPLY_WEIGHT = 1.5;
    // Number of grid points in a radius-three disk, including its center.
    private static final int NEARBY_TILES = 29;

    private final SurvivalOptions options;
    private final GoalWorld world;
    private final WorldNoises noises = new WorldNoises();
    private final int[][] scanTiles;
    private final int scanCount;

    /**
     * Creates a survival goal selector using the given options and loaded-world view.
     *
     * @param options parsed survival goal options
     * @param world loaded-world view used for bounded checks
     * @throws NullPointerException if options or world is null
     */
    SurvivalGoals(SurvivalOptions options, GoalWorld world) {
        this.options = Objects.requireNonNull(options, "options");
        this.world = Objects.requireNonNull(world, "world");
        int radius = options.scanRadius();
        this.scanTiles = Arrays.stream(LocalPerception.offsets())
                .filter(offset -> Math.max(Math.abs(offset[0]), Math.abs(offset[1])) <= radius)
                .toArray(int[][]::new);
        this.scanCount = Math.min(options.scanBudget(), scanTiles.length);
    }

    WorldNoises noises() {
        return noises;
    }

    // Keep nearby points of interest while sampling the full radius, even if the nearest
    // tiles are all inside remembered danger. Rotate each outer sample on subsequent plans.
    private int[] scanTile(int index, long seed) {
        int near = Math.max(scanCount / 2, Math.min(NEARBY_TILES, scanCount - 1));
        if (index < near || scanCount == scanTiles.length) {
            return scanTiles[index];
        }
        int outer = scanTiles.length - near;
        int slots = scanCount - near;
        int start = near + (index - near) * outer / slots;
        int end = near + (index + 1 - near) * outer / slots;
        return scanTiles[start + Math.floorMod(mix64(seed + index), end - start)];
    }

    /**
     * Selects the next movement target or simulated activity for one tracked group member.
     *
     * @param state shared goal state of the member's group
     * @param memberIds ordered identifiers of the current group members
     * @param npc active citizen for whom the goal is evaluated
     * @param now current time in milliseconds
     * @param profile optional personality profile affecting social and activity behavior
     * @param index citizen index queried only by identifier or bounded nearby lookup
     * @param perform callback that starts one simulated activity and returns true when started
     * @return movement target, or null when resting, waiting, busy, disabled or no goal applies
     */
    synchronized Routines.Target goal(GroupState state, List<UUID> memberIds, Citizen npc, long now,
                                      Personalities.Profile profile, CitizenIndex index,
                                      Predicate<CitizenActivity> perform) {
        if (!options.enabled() || state == null || npc == null || index == null) {
            return null;
        }
        List<UUID> members = memberIds == null ? List.of() : memberIds;
        pruneMembers(state, members);
        pruneMemory(state, now);
        MemberState member = memberFor(state, npc.id(), now);
        member.facing = null;
        Predicate<CitizenActivity> activity = perform == null
                ? ignored -> false
                : perform;
        int floor = npc.z();
        int npcTileX = tile(npc.x());
        int npcTileY = tile(npc.y());
        boolean night = isNight(world.timeOfDay());
        boolean raining = world.raining();
        boolean indoors = world.interior(npcTileX, npcTileY, floor);
        boolean badWeather = night || raining;
        boolean urgentShelter = badWeather && !indoors;
        boolean stayIndoors = badWeather && indoors;

        if (state.objective == null) {
            if (now < state.planDueMillis) {
                return idle(members, npc, member, now, profile, index, activity,
                        urgentShelter);
            }
            state.objective = plan(state, members, npc, index, now, profile, badWeather,
                    indoors);
        } else if (!validObjective(state, npc, now, stayIndoors, urgentShelter)) {
            Objective invalid = state.objective;
            state.objective = null;
            abandonObjective(state, invalid, now);
            if (now < state.planDueMillis) {
                return idle(members, npc, member, now, profile, index, activity,
                        urgentShelter);
            }
            state.objective = plan(state, members, npc, index, now, profile, badWeather,
                    indoors);
        }
        Objective objective = state.objective;
        if (objective == null) {
            return idle(members, npc, member, now, profile, index, activity, urgentShelter);
        }
        if (objective.kind() == Kind.REST) {
            if (npc.id().equals(state.lookout) && members.size() > 1) {
                member.facing = lookOut(npc, objective, state.cue);
                return null;
            }
            if (tryNeed(member, now, activity)) {
                return null;
            }
            if (trySocial(members, npc, member, now, profile, index, activity)) {
                return null;
            }
            if (member.restTriedFor != objective.expiresAtMillis()
                    && activity.test(CitizenActivity.SIT)) {
                member.restTriedFor = objective.expiresAtMillis();
            }
            return null;
        }
        if (objective.kind() == Kind.INSPECT && members.size() > 1) {
            Citizen worker = state.searcher == null ? null : index.get(state.searcher);
            if (worker == null || worker.z() != floor || !members.contains(worker.id())) {
                state.searcher = npc.id();
            }
            if (!npc.id().equals(state.searcher)) {
                return coverSearch(state, members, npc, member, objective, now);
            }
        }
        if (objective.kind() == Kind.INSPECT && inspectAdjacent(npcTileX, npcTileY, objective)) {
            int present = world.containerMask(objective.x(), objective.y(), floor);
            if (present == 0) {
                state.objective = null;
                return null;
            }
            member.facing = new Facing(objective.x() + 0.5f, objective.y() + 0.5f);
            if (!activity.test(CitizenActivity.LOOT)) {
                return null;
            }
            member.supplies |= present & (GoalWorld.SUPPLY_FOOD | GoalWorld.SUPPLY_WATER);
            remember(state.inspected, pack(objective.x(), objective.y()),
                    addDeadline(now, options.memoryTtlMillis()), options.memoryEntries());
            completeObjective(state, objective);
            rememberVisited(state, objective.roomKey(), now);
            state.objective = null;
            return null;
        }
        if (objective.marker() && markerArrived(npcTileX, npcTileY, objective)) {
            completeObjective(state, objective);
            rememberVisited(state, objective.roomKey(), now);
            state.objective = null;
            return null;
        }
        if (objective.kind() == Kind.EXPLORE && !objective.marker()
                && targetArrived(npcTileX, npcTileY, objective)) {
            completeObjective(state, objective);
            state.objective = null;
            return null;
        }
        if (!urgentShelter) {
            if (trySocial(members, npc, member, now, profile, index, activity)) {
                return null;
            }
            if (tryNeed(member, now, activity)) {
                return null;
            }
        }
        if (holdForStraggler(state, members, npc, objective, index, now)) {
            return null;
        }
        if (objective.kind() == Kind.EXPLORE && !objective.marker() && members.size() > 1
                && !npc.id().equals(state.scout)) {
            Routines.Target flank = flank(state, members, npc, objective, now);
            if (flank != null) {
                if (Math.hypot(npc.x() - flank.x() - 0.5, npc.y() - flank.y() - 0.5) <= 1.1) {
                    member.facing = lookOut(npc, objective, state.cue);
                    return null;
                }
                return flank;
            }
        }
        return movementTarget(objective);
    }

    synchronized void routeFailed(GroupState state, Routines.Target target, long now) {
        long ttl = Math.min(options.memoryTtlMillis(),
                options.intervalMillis() * OBJECTIVE_LIFETIME_MULTIPLIER);
        remember(state.failedTiles, pack(target.x(), target.y()), addDeadline(now, ttl),
                options.memoryEntries());
        Objective current = state.objective;
        if (current != null && current.kind() != Kind.REST && movementTarget(current).equals(target)) {
            abandonObjective(state, current, now);
            state.objective = null;
        }
    }

    /**
     * Records a dangerous point in the group memory and invalidates a conflicting objective.
     *
     * @param state shared goal state of the citizen's group
     * @param x dangerous tile x coordinate
     * @param y dangerous tile y coordinate
     * @param now current time in milliseconds
     */
    synchronized void recordDanger(GroupState state, int x, int y, long now) {
        if (state == null || !options.enabled()) {
            return;
        }
        pruneMemory(state, now);
        remember(state.dangerPoints, pack(x, y), addDeadline(now, options.memoryTtlMillis()),
                options.memoryEntries());
        Objective objective = state.objective;
        state.warning = new Facing(x + 0.5f, y + 0.5f);
        state.warningUntil = addDeadline(now, 2_000L);
        if (objective == null) {
            return;
        }
        int avoid = options.dangerAvoidDistance();
        if (nearPoint(x, y, objective.x(), objective.y(), avoid)
                || nearPoint(x, y, objective.standX(), objective.standY(), avoid)) {
            // A threat does not imply the entrance is blocked.
            state.objective = null;
        }
    }

    private Routines.Target idle(List<UUID> members, Citizen npc, MemberState member, long now,
                                 Personalities.Profile profile, CitizenIndex index,
                                 Predicate<CitizenActivity> activity, boolean urgentShelter) {
        if (!urgentShelter) {
            if (trySocial(members, npc, member, now, profile, index, activity)) {
                return null;
            }
            if (tryNeed(member, now, activity)) {
                return null;
            }
        }
        return null;
    }

    private Objective plan(GroupState state, List<UUID> members, Citizen npc, CitizenIndex index,
                           long now, Personalities.Profile profile, boolean badWeather,
                           boolean indoors) {
        long interval = Math.max(1L, options.intervalMillis());
        state.planDueMillis = addDeadline(now, interval);
        state.holdSinceMillis = -1L;
        long lifetime = interval > Long.MAX_VALUE / OBJECTIVE_LIFETIME_MULTIPLIER
                ? Long.MAX_VALUE
                : interval * OBJECTIVE_LIFETIME_MULTIPLIER;
        long expires = addDeadline(now, Math.max(interval, lifetime));
        int floor = npc.z();
        int centerX = tile(npc.x());
        int centerY = tile(npc.y());
        double sumX = 0.0;
        double sumY = 0.0;
        int count = 0;
        for (UUID id : members) {
            Citizen other = index.get(id);
            if (other == null || other.z() != floor || !Float.isFinite(other.x())
                    || !Float.isFinite(other.y())) {
                continue;
            }
            sumX += other.x();
            sumY += other.y();
            count++;
        }
        if (count > 0) {
            centerX = tile(sumX / count);
            centerY = tile(sumY / count);
        }
        boolean urgentShelter = badWeather && !indoors;
        state.cue = noises.heard(npc, now);
        state.scout = npc.id();
        state.searcher = null;
        state.positions.clear();
        if (!indoors) {
            remember(state.trail, pack(centerX, centerY), addDeadline(now, options.memoryTtlMillis()),
                    Math.min(6, options.memoryEntries()));
        }
        if (urgentShelter) {
            return scanShelterOrExplore(state, members, npc, profile, centerX, centerY, floor,
                    now, expires);
        }
        if (state.restReadyMillis < 0L) {
            state.restReadyMillis = addDeadline(now, options.restIntervalMillis());
        } else if (now >= state.restReadyMillis) {
            state.restReadyMillis = addDeadline(now, options.restIntervalMillis());
            state.lookout = members.size() > 1
                    ? members.get(Math.floorMod(state.restCount++, members.size())) : null;
            return new Objective(Kind.REST, centerX, centerY, floor, centerX, centerY,
                    addDeadline(now, options.restDurationMillis()), 0, 0L, false);
        }
        if (badWeather && indoors) {
            long currentRoom = world.roomKey(tile(npc.x()), tile(npc.y()), floor);
            return scanExplore(state, members, npc, profile, centerX, centerY, floor, now,
                    expires, true, false, currentRoom);
        }
        return scanExplore(state, members, npc, profile, centerX, centerY, floor, now, expires,
                true, true, 0L);
    }

    private Objective scanShelterOrExplore(GroupState state, List<UUID> members, Citizen npc,
                                           Personalities.Profile profile, int centerX,
                                           int centerY, int floor, long now, long expires) {
        long seed = planSeed(members, npc, profile, now);
        int npcTileX = tile(npc.x());
        int npcTileY = tile(npc.y());
        LocalRoutes routes = world.routesFrom(npcTileX, npcTileY, floor, options.scanRadius());
        double refX = centerX + 0.5;
        double refY = centerY + 0.5;
        boolean hasShelter = false;
        int shelterX = 0;
        int shelterY = 0;
        long shelterRoom = 0L;
        double bestShelterDistance = Double.MAX_VALUE;
        boolean hasFallback = false;
        int fallbackX = 0;
        int fallbackY = 0;
        double bestFallbackScore = Double.MAX_VALUE;
        for (int i = 0; i < scanCount; i++) {
            int[] offset = scanTile(i, seed);
            int x = centerX + offset[0];
            int y = centerY + offset[1];
            if (!routes.contains(x, y) || state.failedTiles.containsKey(pack(x, y))
                    || !world.loaded(x, y, floor)) {
                continue;
            }
            if (Math.max(Math.abs(x - npcTileX), Math.abs(y - npcTileY)) <= 1
                    || dangerNear(state, x, y, now)) {
                continue;
            }
            if (world.interior(x, y, floor)) {
                if (!world.walkable(x, y, floor)) {
                    continue;
                }
                long roomKey = world.roomKey(x, y, floor);
                if (roomKey == 0L || isUnreachable(state, roomKey, now)
                        || !validRoomMarker(x, y, floor, roomKey)) {
                    continue;
                }
                double distance = Math.sqrt(distanceSquared(npc.x(), npc.y(), x + 0.5,
                        y + 0.5));
                if (!hasShelter || distance < bestShelterDistance) {
                    hasShelter = true;
                    bestShelterDistance = distance;
                    shelterX = x;
                    shelterY = y;
                    shelterRoom = roomKey;
                }
            } else if (world.walkable(x, y, floor)) {
                double distance = Math.sqrt(distanceSquared(refX, refY, x + 0.5, y + 0.5));
                double score = travelCost(state, profile, centerX, centerY, x, y)
                        - distance + jitter(seed, x, y) * 1.5;
                if (!hasFallback || score < bestFallbackScore) {
                    hasFallback = true;
                    bestFallbackScore = score;
                    fallbackX = x;
                    fallbackY = y;
                }
            }
        }
        if (hasShelter) {
            return new Objective(Kind.SHELTER, shelterX, shelterY, floor, shelterX, shelterY,
                    expires, 0, shelterRoom, true);
        }
        if (hasFallback) {
            return new Objective(Kind.EXPLORE, fallbackX, fallbackY, floor, fallbackX, fallbackY,
                    expires, 0, 0L, false);
        }
        return null;
    }

    private Objective scanExplore(GroupState state, List<UUID> members, Citizen npc,
                                  Personalities.Profile profile, int centerX, int centerY,
                                  int floor, long now, long expires, boolean allowInterior,
                                  boolean allowExterior, long restrictRoom) {
        long seed = planSeed(members, npc, profile, now);
        int npcTileX = tile(npc.x());
        int npcTileY = tile(npc.y());
        LocalRoutes routes = world.routesFrom(npcTileX, npcTileY, floor, options.scanRadius());
        double refX = centerX + 0.5;
        double refY = centerY + 0.5;
        boolean hasInspect = false;
        double bestInspectScore = Double.MAX_VALUE;
        int inspectX = 0;
        int inspectY = 0;
        int inspectStandX = 0;
        int inspectStandY = 0;
        int inspectMask = 0;
        long inspectRoom = 0L;

        boolean hasMarker = false;
        double bestMarkerScore = Double.MAX_VALUE;
        int markerX = 0;
        int markerY = 0;
        long markerRoom = 0L;

        boolean hasAny = false;
        double bestAnyScore = Double.MAX_VALUE;
        int anyX = 0;
        int anyY = 0;

        for (int i = 0; i < scanCount; i++) {
            int[] offset = scanTile(i, seed);
            int x = centerX + offset[0];
            int y = centerY + offset[1];
            if (state.failedTiles.containsKey(pack(x, y)) || !world.loaded(x, y, floor)
                    || dangerNear(state, x, y, now)) {
                continue;
            }
            boolean interior = world.interior(x, y, floor);
            boolean walkable = routes.contains(x, y) && world.walkable(x, y, floor);
            double distance = Math.sqrt(distanceSquared(refX, refY, x + 0.5, y + 0.5));
            double jitter = jitter(seed, x, y);
            if (interior && allowInterior) {
                long roomKey = world.roomKey(x, y, floor);
                if (roomKey == 0L || isUnreachable(state, roomKey, now)
                        || (restrictRoom != 0L && roomKey != restrictRoom)) {
                    continue;
                }
                int mask = state.inspected.containsKey(pack(x, y)) ? 0 : world.containerMask(x, y, floor);
                if (mask != 0 && (x != npcTileX || y != npcTileY)) {
                    int[] stand = standForInspect(state, routes, x, y, floor, now);
                    if (stand != null) {
                        double score = distance - Integer.bitCount(mask) * SUPPLY_WEIGHT
                                + jitter * 0.5;
                        MemberState seeker = state.members.get(npc.id());
                        if (seeker != null) {
                            score -= seeker.valueOf(mask, now, options.needIntervalMillis());
                        }
                        if (npc.health() < Citizen.MAX_HEALTH && (mask & GoalWorld.SUPPLY_MEDICAL) != 0) {
                            score -= options.scanRadius() * (1.0 - npc.health() / (double) Citizen.MAX_HEALTH);
                        }
                        if (!hasInspect || score < bestInspectScore) {
                            hasInspect = true;
                            bestInspectScore = score;
                            inspectX = x;
                            inspectY = y;
                            inspectStandX = stand[0];
                            inspectStandY = stand[1];
                            inspectMask = mask;
                            inspectRoom = roomKey;
                        }
                    }
                }
                if (walkable && !isVisited(state, roomKey, now)
                        && Math.max(Math.abs(x - npcTileX), Math.abs(y - npcTileY)) > 1
                        && validRoomMarker(x, y, floor, roomKey)) {
                    double score = distance + jitter * 0.5;
                    if (!hasMarker || score < bestMarkerScore) {
                        hasMarker = true;
                        bestMarkerScore = score;
                        markerX = x;
                        markerY = y;
                        markerRoom = roomKey;
                    }
                }
            } else if (!interior && allowExterior && walkable
                    && Math.max(Math.abs(x - npcTileX), Math.abs(y - npcTileY)) > 1) {
                double score = travelCost(state, profile, centerX, centerY, x, y)
                        - distance + jitter * 1.5;
                if (!hasAny || score < bestAnyScore) {
                    hasAny = true;
                    bestAnyScore = score;
                    anyX = x;
                    anyY = y;
                }
            }
        }
        if (hasInspect) {
            state.searcher = npc.id();
            return new Objective(Kind.INSPECT, inspectX, inspectY, floor, inspectStandX,
                    inspectStandY, expires, inspectMask, inspectRoom, false);
        }
        if (hasMarker) {
            return new Objective(Kind.EXPLORE, markerX, markerY, floor, markerX, markerY,
                    expires, 0, markerRoom, true);
        }
        if (hasAny) {
            return new Objective(Kind.EXPLORE, anyX, anyY, floor, anyX, anyY, expires, 0, 0L,
                    false);
        }
        return null;
    }

    private boolean validRoomMarker(int x, int y, int floor, long roomKey) {
        boolean interiorEntry = false;
        for (int[] direction : CARDINAL_DIRECTIONS) {
            int nx = x + direction[0];
            int ny = y + direction[1];
            if (!world.routeAccessible(nx, ny, x, y, floor)) {
                continue;
            }
            if (!world.interior(nx, ny, floor) || !world.walkable(nx, ny, floor)) {
                return false;
            }
            long neighborRoom = world.roomKey(nx, ny, floor);
            if (roomKey != 0L && neighborRoom != roomKey) {
                return false;
            }
            interiorEntry = true;
        }
        return interiorEntry;
    }

    private int[] standForInspect(GroupState state, LocalRoutes routes, int x, int y,
                                  int floor, long now) {
        for (int[] direction : CARDINAL_DIRECTIONS) {
            int nx = x + direction[0];
            int ny = y + direction[1];
            if (!routes.contains(nx, ny) || !world.walkable(nx, ny, floor)
                    || !world.approachable(nx, ny, x, y, floor)) {
                continue;
            }
            if (dangerNear(state, nx, ny, now)) {
                continue;
            }
            return new int[]{nx, ny};
        }
        return null;
    }

    private static double travelCost(GroupState state, Personalities.Profile profile,
                                     int fromX, int fromY, int x, int y) {
        double cost = state.cue == null ? 0 : state.cue.cost(fromX, fromY, x, y, profile);
        for (long key : state.trail.keySet()) {
            int priorX = (int) (key >> 32);
            int priorY = (int) key;
            if (priorX == fromX && priorY == fromY) {
                continue;
            }
            double distance = Math.hypot(x - priorX, y - priorY);
            cost += Math.max(0, 6 - distance) * 2;
        }
        return cost;
    }

    private boolean validObjective(GroupState state, Citizen npc, long now,
                                   boolean stayIndoors, boolean urgentShelter) {
        Objective objective = state.objective;
        if (objective == null || now >= objective.expiresAtMillis()
                || objective.z() != npc.z()) {
            return false;
        }
        if (objective.kind() == Kind.REST) {
            return !urgentShelter;
        }
        if (dangerNear(state, objective.x(), objective.y(), now)) {
            return false;
        }
        if (stayIndoors && !objectiveIndoor(objective)) {
            return false;
        }
        if (objective.kind() == Kind.INSPECT) {
            if (!world.loaded(objective.x(), objective.y(), objective.z())
                    || !world.interior(objective.x(), objective.y(), objective.z())) {
                return false;
            }
            return world.walkable(objective.standX(), objective.standY(), objective.z())
                    && world.approachable(objective.standX(), objective.standY(),
                    objective.x(), objective.y(), objective.z());
        }
        if (!world.loaded(objective.x(), objective.y(), objective.z())
                || !world.walkable(objective.x(), objective.y(), objective.z())) {
            return false;
        }
        return !objective.marker()
                || world.interior(objective.x(), objective.y(), objective.z());
    }

    private boolean objectiveIndoor(Objective objective) {
        if (objective.kind() == Kind.REST) {
            return true;
        }
        return world.interior(objective.x(), objective.y(), objective.z());
    }

    private Routines.Target movementTarget(Objective objective) {
        return new Routines.Target(objective.x(), objective.y(),
                objective.kind() == Kind.INSPECT);
    }

    private Routines.Target coverSearch(GroupState state, List<UUID> members, Citizen npc,
                                        MemberState member, Objective objective, long now) {
        double distance = Math.hypot(npc.x() - objective.standX() - 0.5,
                npc.y() - objective.standY() - 0.5);
        if (distance > 3.0) {
            Routines.Target cover = flank(state, members, npc, objective, now);
            if (cover != null && Math.hypot(npc.x() - cover.x() - 0.5, npc.y() - cover.y() - 0.5) > 1.1) {
                return cover;
            }
        }
        member.facing = lookOut(npc, objective, state.cue);
        return null;
    }

    private Routines.Target flank(GroupState state, List<UUID> members, Citizen npc,
                                  Objective objective, long now) {
        Routines.Target reserved = state.positions.get(npc.id());
        if (reserved != null && !state.failedTiles.containsKey(pack(reserved.x(), reserved.y()))
                && !dangerNear(state, reserved.x(), reserved.y(), now)
                && world.walkable(reserved.x(), reserved.y(), npc.z())) {
            return reserved;
        }
        state.positions.remove(npc.id());
        double dx = objective.standX() + 0.5 - npc.x();
        double dy = objective.standY() + 0.5 - npc.y();
        int side = members.indexOf(npc.id()) % 2 == 0 ? 1 : -1;
        int lateralX = Math.abs(dx) >= Math.abs(dy) ? 0 : side;
        int lateralY = lateralX == 0 ? side : 0;
        for (int offset : FLANK_OFFSETS) {
            int x = objective.standX() + offset * lateralX;
            int y = objective.standY() + offset * lateralY;
            Routines.Target candidate = new Routines.Target(x, y, false);
            if (state.positions.containsValue(candidate) || state.failedTiles.containsKey(pack(x, y))
                    || dangerNear(state, x, y, now) || !world.walkable(x, y, npc.z())
                    || world.roomKey(x, y, npc.z()) != objective.roomKey()) {
                continue;
            }
            state.positions.put(npc.id(), candidate);
            return candidate;
        }
        return null;
    }

    private static Facing lookOut(Citizen npc, Objective objective, WorldNoises.Cue cue) {
        if (cue != null) {
            return new Facing(cue.x() + 0.5f, cue.y() + 0.5f);
        }
        return new Facing(2 * npc.x() - objective.x() - 0.5f, 2 * npc.y() - objective.y() - 0.5f);
    }

    private boolean holdForStraggler(GroupState state, List<UUID> members, Citizen npc,
                                     Objective objective, CitizenIndex index, long now) {
        if (members.size() <= 1) {
            state.holdSinceMillis = -1L;
            return false;
        }
        double goalX = objective.x() + 0.5;
        double goalY = objective.y() + 0.5;
        Citizen laggard = null;
        double laggardDistance = -1.0;
        for (UUID id : members) {
            Citizen other = index.get(id);
            if (other == null || other.z() != npc.z() || !Float.isFinite(other.x())
                    || !Float.isFinite(other.y())) {
                continue;
            }
            double distance = distanceSquared(other.x(), other.y(), goalX, goalY);
            if (distance > laggardDistance) {
                laggardDistance = distance;
                laggard = other;
            }
        }
        if (laggard == null) {
            state.holdSinceMillis = -1L;
            return false;
        }
        if (laggardDistance <= (double) options.waitDistance() * options.waitDistance()) {
            state.holdSinceMillis = -1L;
            return false;
        }
        if (laggard.id().equals(npc.id())) {
            return false;
        }
        double separation = Math.sqrt(distanceSquared(laggard.x(), laggard.y(), npc.x(), npc.y()));
        if (separation <= options.waitDistance()) {
            return false;
        }
        if (state.holdSinceMillis < 0L || now < state.holdSinceMillis) {
            state.holdSinceMillis = now;
        }
        long timeout = Math.max(1L, options.intervalMillis()) * HOLD_TIMEOUT_MULTIPLIER;
        if (now - state.holdSinceMillis > timeout) {
            state.holdSinceMillis = -1L;
            return false;
        }
        return true;
    }

    private boolean trySocial(List<UUID> members, Citizen npc, MemberState member, long now,
                              Personalities.Profile profile, CitizenIndex index,
                              Predicate<CitizenActivity> perform) {
        if (now < member.socialReadyMillis || now < member.nextSocialCheckMillis) {
            return false;
        }
        double chance = options.socialChance();
        int radius = options.socialRadius();
        long cooldown = options.socialCooldownMillis();
        if (profile != null) {
            chance = profile.socialChance();
            if (profile.socialRadius() > 0) {
                radius = profile.socialRadius();
            }
            if (profile.socialCooldownMillis() > 0L) {
                cooldown = profile.socialCooldownMillis();
            }
        }
        if (chance <= 0.0 || radius <= 0) {
            return false;
        }
        long throttle = Math.max(1L, options.intervalMillis());
        member.nextSocialCheckMillis = now + throttle;
        List<Citizen> nearby = index.nearby(npc.x(), npc.y(), radius);
        Citizen target = null;
        double bestDistance = Double.MAX_VALUE;
        int inspected = 0;
        for (Citizen candidate : nearby) {
            if (inspected >= MAX_SOCIAL_CANDIDATES) {
                break;
            }
            inspected++;
            if (candidate == null || candidate.id().equals(npc.id())
                    || candidate.z() != npc.z()) {
                continue;
            }
            double distance = distanceSquared(npc.x(), npc.y(), candidate.x(), candidate.y());
            if (distance < bestDistance) {
                bestDistance = distance;
                target = candidate;
            }
        }
        if (target == null) {
            return false;
        }
        long seed = mix64(npc.id().getMostSignificantBits() ^ npc.id().getLeastSignificantBits()
                ^ target.id().getMostSignificantBits() ^ profileSeed(profile)
                ^ (now / throttle));
        double roll = (seed >>> 11) * 0x1.0p-53;
        if (chance < 1.0 && roll >= chance) {
            return false;
        }
        CitizenActivity gesture = socialGesture(seed, members.contains(target.id()));
        if (!perform.test(gesture)) {
            return false;
        }
        member.facing = new Facing(target.x(), target.y());
        long wait = Math.max(1L, cooldown);
        member.socialReadyMillis = addDeadline(now, wait);
        member.nextSocialCheckMillis = addDeadline(now, wait);
        return true;
    }

    private boolean tryNeed(MemberState member, long now, Predicate<CitizenActivity> perform) {
        if (now < member.nextNeedMillis) {
            return false;
        }
        CitizenActivity activity = member.mostUrgent(now, options.needIntervalMillis());
        boolean started = perform.test(activity);
        long interval = Math.max(1L, options.needIntervalMillis());
        if (started) {
            member.fulfilled(activity, now);
            member.nextNeedMillis = addDeadline(now, interval);
        } else {
            member.nextNeedMillis = addDeadline(now,
                    Math.max(1L, Math.min(interval, options.intervalMillis())));
        }
        return started;
    }

    private MemberState memberFor(GroupState state, UUID id, long now) {
        MemberState member = state.members.get(id);
        if (member != null) {
            return member;
        }
        member = new MemberState();
        member.lastMeal = now;
        member.lastDrink = now;
        member.lastWash = now;
        member.nextNeedMillis = addDeadline(now, Math.max(1L, options.needIntervalMillis()));
        state.members.put(id, member);
        return member;
    }

    private static void pruneMembers(GroupState state, List<UUID> members) {
        Iterator<Map.Entry<UUID, MemberState>> iterator = state.members.entrySet().iterator();
        while (iterator.hasNext()) {
            if (!members.contains(iterator.next().getKey())) {
                iterator.remove();
            }
        }
    }

    private void pruneMemory(GroupState state, long now) {
        pruneExpired(state.inspected, now);
        pruneExpired(state.trail, now);
        pruneExpired(state.visitedRooms, now);
        pruneExpired(state.dangerPoints, now);
        pruneExpired(state.unreachableRooms, now);
        pruneExpired(state.failedTiles, now);
    }

    private static void pruneExpired(Map<Long, Long> memory, long now) {
        Iterator<Map.Entry<Long, Long>> iterator = memory.entrySet().iterator();
        while (iterator.hasNext()) {
            if (now >= iterator.next().getValue()) {
                iterator.remove();
            }
        }
    }

    private void rememberVisited(GroupState state, long roomKey, long now) {
        if (roomKey == 0L) {
            return;
        }
        remember(state.visitedRooms, roomKey,
                addDeadline(now, options.memoryTtlMillis()), options.memoryEntries());
    }

    private boolean isVisited(GroupState state, long roomKey, long now) {
        Long expiresAt = state.visitedRooms.get(roomKey);
        if (expiresAt == null) {
            return false;
        }
        if (now >= expiresAt) {
            state.visitedRooms.remove(roomKey);
            return false;
        }
        return true;
    }

    private boolean isUnreachable(GroupState state, long roomKey, long now) {
        if (roomKey == 0L) {
            return false;
        }
        Long expiresAt = state.unreachableRooms.get(roomKey);
        if (expiresAt == null) {
            return false;
        }
        if (now >= expiresAt) {
            state.unreachableRooms.remove(roomKey);
            return false;
        }
        return true;
    }

    private void abandonObjective(GroupState state, Objective objective, long now) {
        if (objective == null || objective.roomKey() == 0L) {
            return;
        }
        long key = objective.roomKey();
        Integer previous = state.roomFailures.remove(key);
        int failures = (previous == null ? 0 : previous) + 1;
        if (failures >= MAX_ROOM_FAILURES) {
            long ttl = Math.min(options.memoryTtlMillis(),
                    Math.max(1_000L, options.intervalMillis() * OBJECTIVE_LIFETIME_MULTIPLIER));
            remember(state.unreachableRooms, key, addDeadline(now, ttl), options.memoryEntries());
            return;
        }
        state.roomFailures.put(key, failures);
        Iterator<Map.Entry<Long, Integer>> iterator = state.roomFailures.entrySet().iterator();
        while (state.roomFailures.size() > options.memoryEntries() && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    private static void completeObjective(GroupState state, Objective objective) {
        if (objective != null && objective.roomKey() != 0L) {
            state.roomFailures.remove(objective.roomKey());
        }
    }

    private boolean dangerNear(GroupState state, int x, int y, long now) {
        int distance = options.dangerAvoidDistance();
        for (Map.Entry<Long, Long> entry : state.dangerPoints.entrySet()) {
            if (now >= entry.getValue()) {
                continue;
            }
            long key = entry.getKey();
            int dangerX = (int) (key >> 32);
            int dangerY = (int) key;
            if (nearPoint(x, y, dangerX, dangerY, distance)) {
                return true;
            }
        }
        return false;
    }

    private static boolean nearPoint(int ax, int ay, int bx, int by, int distance) {
        double dx = (double) ax - bx;
        double dy = (double) ay - by;
        return dx * dx + dy * dy <= (double) distance * distance;
    }

    private static void remember(Map<Long, Long> memory, long key, long expiresAt,
                                 int maxEntries) {
        memory.remove(key);
        memory.put(key, expiresAt);
        Iterator<Map.Entry<Long, Long>> iterator = memory.entrySet().iterator();
        while (memory.size() > maxEntries && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    private boolean isNight(float timeOfDay) {
        int hour = hourOf(timeOfDay);
        int start = options.nightStartHour();
        int end = options.nightEndHour();
        if (start == end) {
            return false;
        }
        if (start < end) {
            return hour >= start && hour < end;
        }
        return hour >= start || hour < end;
    }

    private static int hourOf(float timeOfDay) {
        if (!Float.isFinite(timeOfDay)) {
            return 12;
        }
        float normalized = timeOfDay % 24f;
        if (normalized < 0f) {
            normalized += 24f;
        }
        return (int) Math.floor(normalized);
    }

    private boolean inspectAdjacent(int tileX, int tileY, Objective objective) {
        int manhattan = Math.abs(tileX - objective.x()) + Math.abs(tileY - objective.y());
        return manhattan == 1
                && world.approachable(tileX, tileY, objective.x(), objective.y(),
                objective.z());
    }

    private boolean markerArrived(int tileX, int tileY, Objective objective) {
        int manhattan = Math.abs(tileX - objective.x()) + Math.abs(tileY - objective.y());
        if (manhattan != 1 || !world.interior(tileX, tileY, objective.z())) {
            return false;
        }
        if (objective.roomKey() != 0L
                && world.roomKey(tileX, tileY, objective.z()) != objective.roomKey()) {
            return false;
        }
        return world.routeAccessible(tileX, tileY, objective.x(), objective.y(),
                objective.z());
    }

    private boolean targetArrived(int tileX, int tileY, Objective objective) {
        int manhattan = Math.abs(tileX - objective.x()) + Math.abs(tileY - objective.y());
        return manhattan == 1
                && world.routeAccessible(tileX, tileY, objective.x(), objective.y(),
                objective.z());
    }

    private long planSeed(List<UUID> members, Citizen npc,
                          Personalities.Profile profile, long now) {
        UUID anchor = members.isEmpty() ? npc.id() : members.get(0);
        long timeBucket = now / Math.max(1L, options.intervalMillis());
        return mix64(anchor.getMostSignificantBits() ^ anchor.getLeastSignificantBits()
                ^ profileSeed(profile) ^ timeBucket);
    }

    private static long profileSeed(Personalities.Profile profile) {
        return profile == null || profile.id() == null ? 0L : profile.id().hashCode();
    }

    private static CitizenActivity socialGesture(long seed, boolean companion) {
        CitizenActivity[] gestures = companion
                ? new CitizenActivity[]{CitizenActivity.WAVE, CitizenActivity.NOD,
                        CitizenActivity.THUMBS_UP, CitizenActivity.THANK}
                : new CitizenActivity[]{CitizenActivity.WAVE, CitizenActivity.NOD,
                        CitizenActivity.THUMBS_UP};
        int index = (int) Long.remainderUnsigned(seed >>> 8, gestures.length);
        return gestures[index];
    }

    private static double jitter(long seed, int x, int y) {
        long hash = mix64(seed ^ (((long) x) << 32) ^ (y & 0xffffffffL));
        return (hash >>> 11) * 0x1.0p-53;
    }

    private static double distanceSquared(double ax, double ay, double bx, double by) {
        double dx = ax - bx;
        double dy = ay - by;
        return dx * dx + dy * dy;
    }

    private static long mix64(long value) {
        long mixed = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
        return mixed ^ (mixed >>> 31);
    }

    private static long addDeadline(long now, long delay) {
        if (delay <= 0L) {
            return now;
        }
        long deadline = now + delay;
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    private static long pack(int x, int y) {
        return (((long) x) << 32) | (y & 0xffffffffL);
    }

    private static int tile(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    /**
     * Shared goal memory and objective state of one temporary group.
     */
    static final class GroupState {
        private Objective objective;
        private Facing warning;
        private long warningUntil;
        private UUID scout;
        private UUID searcher;
        private UUID lookout;
        private int restCount;
        private final Map<UUID, Routines.Target> positions = new HashMap<>();
        private final Map<Long, Long> inspected = new LinkedHashMap<>();
        private WorldNoises.Cue cue;
        private final Map<Long, Long> trail = new LinkedHashMap<>();
        private long planDueMillis;
        private long restReadyMillis = -1L;
        private long holdSinceMillis = -1L;
        private final Map<Long, Long> visitedRooms = new LinkedHashMap<>();
        private final Map<Long, Long> unreachableRooms = new LinkedHashMap<>();
        private final Map<Long, Long> failedTiles = new LinkedHashMap<>();
        private final Map<Long, Integer> roomFailures = new LinkedHashMap<>();
        private final Map<Long, Long> dangerPoints = new LinkedHashMap<>();
        private final Map<UUID, MemberState> members = new HashMap<>();

        /**
         * Creates an empty group goal state.
         */
        GroupState() {
        }

        Facing facing(UUID id) {
            MemberState member = members.get(id);
            return member == null ? null : member.facing;
        }

        Facing warning(Citizen citizen, long now) {
            if (warning == null || now >= warningUntil
                    || Math.hypot(warning.x() - citizen.x(), warning.y() - citizen.y()) > 8.0) {
                return null;
            }
            return warning;
        }
    }

    record Facing(float x, float y) {
    }

    private static final class MemberState {
        private long socialReadyMillis;
        private long nextSocialCheckMillis;
        private long nextNeedMillis;
        private long lastMeal;
        private long lastDrink;
        private long lastWash;
        private int supplies;
        private Facing facing;
        private long restTriedFor = Long.MIN_VALUE;

        private double valueOf(int mask, long now, long interval) {
            double food = (mask & ~supplies & GoalWorld.SUPPLY_FOOD) != 0
                    ? urgency(now, lastMeal, interval) : 0;
            double water = (mask & ~supplies & GoalWorld.SUPPLY_WATER) != 0
                    ? urgency(now, lastDrink, interval) * 1.25 : 0;
            return Math.max(food, water) * SUPPLY_WEIGHT;
        }

        private CitizenActivity mostUrgent(long now, long interval) {
            double food = urgency(now, lastMeal, interval)
                    + ((supplies & GoalWorld.SUPPLY_FOOD) != 0 ? 1 : 0);
            double water = urgency(now, lastDrink, interval) * 1.25
                    + ((supplies & GoalWorld.SUPPLY_WATER) != 0 ? 1 : 0);
            if (urgency(now, lastWash, interval) * 0.65 > Math.max(food, water)) {
                return CitizenActivity.WASH;
            }
            return water >= food ? CitizenActivity.DRINK : CitizenActivity.EAT;
        }

        private static double urgency(long now, long since, long interval) {
            return Math.clamp((now - since) / (double) Math.max(1L, interval), 0.0, 6.0);
        }

        private void fulfilled(CitizenActivity activity, long now) {
            if (activity == CitizenActivity.DRINK) {
                lastDrink = now;
                supplies &= ~GoalWorld.SUPPLY_WATER;
            } else if (activity == CitizenActivity.EAT) {
                lastMeal = now;
                supplies &= ~GoalWorld.SUPPLY_FOOD;
            } else {
                lastWash = now;
            }
        }
    }

    private enum Kind {
        /** Move the group to a loaded interior shelter marker. */
        SHELTER,
        /** Explore an unvisited room marker or distant exterior stroll tile. */
        EXPLORE,
        /** Approach a bounded supply container from a cardinal stand tile. */
        INSPECT,
        /** Keep the group resting at its current position for a short duration. */
        REST
    }

    private record Objective(Kind kind, int x, int y, int z, int standX, int standY,
                             long expiresAtMillis, int supplyMask, long roomKey,
                             boolean marker) {
    }
}
