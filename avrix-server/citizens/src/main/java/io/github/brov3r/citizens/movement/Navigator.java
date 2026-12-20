package io.github.brov3r.citizens.movement;

import io.github.brov3r.citizens.npc.Citizen;
import zombie.characters.IsoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Continuous grid navigator that walks, climbs fences, turns, and moves without teleporting.
 * <p>
 * Routes are planned incrementally with bounded 8-way A* search and string pulling on walking
 * stretches. Translation uses the resolved gait speed and is clamped to a 0.1 second step.
 */
public final class Navigator {

    /**
     * Maximum walking translation speed in world units per second.
     */
    public static final float SPEED = 1.5f;

    private static final float TURN_SPEED = 4.0f;
    private static final float TURN_THRESHOLD = 0.4f;
    private static final float REVERSE_THRESHOLD = (float) (Math.PI * 0.75);
    private static final float MAX_STEP_SECONDS = 0.1f;
    private static final float ANGLE_EPSILON = 1e-4f;
    private static final float DISTANCE_EPSILON = 1e-5f;
    private static final float CORNER_TOLERANCE = 0.05f;
    private static final int MAX_SMOOTH_STEPS = 10;
    private static final float LOW_CLIMB_SECONDS = 1.5f;
    private static final float HIGH_CLIMB_SECONDS = 3.0f;
    private static final float WINDOW_CLIMB_SECONDS = 2.0f;
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Mode mode;
    private Route route;
    private List<Route.Cell> path;
    private List<Route.Edge> edges;
    private int pathIndex;
    private int targetX;
    private int targetY;
    private int z;
    private WorldGrid.StepCheck check;
    private float faceTarget;
    private float pivotTarget;
    private float movementAngle;
    private float positionX;
    private float positionY;
    private boolean coming;
    private Gait gaitOverride;
    private boolean replanned;
    private Route.DirectedEdge excludedPassage;
    private String blockedReason = "";
    private boolean edgeTraversalStarted;
    private Climb activeClimb;
    private boolean climbLanded;
    private float climbElapsed;
    private float climbDuration;
    private float climbStartX;
    private float climbStartY;
    private float climbEndX;
    private float climbEndY;
    private float climbAngle;
    private Passage activePassage;
    private IsoPlayer passageActor;
    private boolean passageAborted;

    private Navigator() {
    }

    /**
     * Spawns a copy of the origin citizen on the first safe and available adjacent tile center.
     *
     * @param origin citizen whose coordinates identify the sender and whose profile is copied
     * @param available predicate receiving each candidate relocation and returning true when it is free
     * @return relocated citizen facing the origin coordinates, or null when no adjacent tile is safe and available
     * @throws NullPointerException if origin or available is null
     */
    public static Citizen spawn(Citizen origin, Predicate<Citizen> available) {
        return spawn(origin, available, WorldGrid.defaultCheck());
    }

    /**
     * Spawns a citizen using an explicit availability predicate and step predicate.
     *
     * @param origin citizen whose coordinates identify the sender and whose profile is copied
     * @param available predicate receiving each candidate relocation and returning true when it is free
     * @param check step traversability predicate
     * @return relocated citizen facing the origin coordinates, or null when no adjacent tile is safe and available
     * @throws NullPointerException if origin, available, or check is null
     */
    static Citizen spawn(Citizen origin, Predicate<Citizen> available, WorldGrid.StepCheck check) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(available, "available");
        Objects.requireNonNull(check, "check");
        int originX = tile(origin.x());
        int originY = tile(origin.y());
        for (int[] direction : DIRECTIONS) {
            int x = originX + direction[0];
            int y = originY + direction[1];
            if (!check.canStep(originX, originY, x, y, origin.z())) {
                continue;
            }
            float spawnX = center(x);
            float spawnY = center(y);
            float angle = normalizeAngle((float) Math.atan2(origin.y() - spawnY, origin.x() - spawnX));
            Citizen candidate = origin.at(spawnX, spawnY, origin.z(), angle);
            if (!available.test(candidate)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    /**
     * Creates a navigator that moves a citizen to an open cardinal neighbor of the target tile.
     * <p>
     * The target tile itself is never entered. The caller is responsible for ensuring that the
     * citizen and the target tile are on the same floor.
     *
     * @param citizen citizen whose current position and floor are used as the route start
     * @param targetX x coordinate of the target tile to approach
     * @param targetY y coordinate of the target tile to approach
     * @return navigator that will plan and follow the route when advanced
     * @throws NullPointerException if citizen is null
     */
    public static Navigator come(Citizen citizen, int targetX, int targetY) {
        return come(citizen, targetX, targetY, WorldGrid.defaultCheck());
    }

    /**
     * Creates an autonomous approach navigator allowing ordinary unlocked doors en route
     * to a destination or the accessible side of solid furniture.
     * <p>
     * The override is used for movement speed and reported gait while the route is active and
     * never changes the citizen gait. When the override is null, the citizen gait is used.
     *
     * @param citizen citizen whose current position and floor are used as the route start
     * @param targetX x coordinate of the target tile to approach
     * @param targetY y coordinate of the target tile to approach
     * @param gait route gait override, or null to use the citizen gait
     * @return navigator that will plan and follow the route when advanced
     * @throws NullPointerException if citizen is null
     */
    public static Navigator autonomous(Citizen citizen, int targetX, int targetY, Gait gait) {
        return autonomous(citizen, targetX, targetY, gait, WorldGrid.defaultCheck());
    }

    /**
     * Creates an autonomous approach navigator using a route gait override and step predicate.
     *
     * @param citizen citizen whose current position and floor are used as the route start
     * @param targetX x coordinate of the target tile to approach
     * @param targetY y coordinate of the target tile to approach
     * @param gait route gait override, or null to use the citizen gait
     * @param check step traversability predicate
     * @return navigator that will plan and follow the route when advanced
     * @throws NullPointerException if citizen or check is null
     */
    static Navigator autonomous(Citizen citizen, int targetX, int targetY, Gait gait,
                                WorldGrid.StepCheck check) {
        Objects.requireNonNull(check, "check");
        WorldGrid.StepCheck routeCheck = new ApproachCheck(check, targetX, targetY,
                check == WorldGrid.defaultCheck(), true);
        Navigator navigator = come(citizen, targetX, targetY, routeCheck);
        navigator.gaitOverride = gait;
        return navigator;
    }

    /**
     * Creates a specialized approach navigator that stops beside a target tile such as furniture.
     * <p>
     * Passages and climbing are disabled for the whole route. The optional gait override applies
     * while the route is active and never changes the citizen gait.
     *
     * @param npc citizen whose current position and floor are used as the route start
     * @param targetX x coordinate of the target tile to approach
     * @param targetY y coordinate of the target tile to approach
     * @param gait route gait override, or null to use the citizen gait
     * @return approach navigator, or null when the citizen already stands on the target tile
     * @throws NullPointerException if npc is null
     */
    public static Navigator approach(Citizen npc, int targetX, int targetY, Gait gait) {
        return approach(npc, targetX, targetY, gait, WorldGrid.defaultCheck(), true);
    }

    /**
     * Creates a specialized approach navigator using an explicit step predicate.
     *
     * @param npc citizen whose current position and floor are used as the route start
     * @param targetX x coordinate of the target tile to approach
     * @param targetY y coordinate of the target tile to approach
     * @param gait route gait override, or null to use the citizen gait
     * @param check step traversability predicate that supplies target approach access
     * @return approach navigator, or null when the citizen already stands on the target tile
     * @throws NullPointerException if npc or check is null
     */
    static Navigator approach(Citizen npc, int targetX, int targetY, Gait gait,
                              WorldGrid.StepCheck check) {
        return approach(npc, targetX, targetY, gait, check, false);
    }

    private static Navigator approach(Citizen npc, int targetX, int targetY, Gait gait,
                                      WorldGrid.StepCheck check, boolean loadedTarget) {
        Objects.requireNonNull(npc, "npc");
        Objects.requireNonNull(check, "check");
        if (tile(npc.x()) == targetX && tile(npc.y()) == targetY) {
            return null;
        }
        WorldGrid.StepCheck routeCheck = new ApproachCheck(check, targetX, targetY, loadedTarget, false);
        Navigator navigator = come(npc, targetX, targetY, routeCheck);
        navigator.gaitOverride = gait;
        return navigator;
    }

    /**
     * Creates a navigation toward a target tile using an explicit step predicate.
     *
     * @param citizen citizen whose current position and floor are used as the route start
     * @param targetX x coordinate of the target tile to approach
     * @param targetY y coordinate of the target tile to approach
     * @param check step traversability predicate
     * @return navigator that will plan and follow the route when advanced
     * @throws NullPointerException if citizen or check is null
     */
    static Navigator come(Citizen citizen, int targetX, int targetY, WorldGrid.StepCheck check) {
        Objects.requireNonNull(citizen, "citizen");
        Objects.requireNonNull(check, "check");
        Navigator navigator = new Navigator();
        navigator.mode = Mode.PLANNING;
        navigator.coming = true;
        navigator.z = citizen.z();
        navigator.targetX = targetX;
        navigator.targetY = targetY;
        navigator.check = check;
        navigator.positionX = citizen.x();
        navigator.positionY = citizen.y();
        navigator.movementAngle = normalizeAngle(citizen.angle());
        navigator.route = new Route(tile(citizen.x()), tile(citizen.y()), citizen.z(),
                targetX, targetY, check);
        return navigator;
    }

    /**
     * Creates a navigator that turns in place toward the given angle by the shortest arc.
     *
     * @param angle target facing direction in radians
     * @return navigator that only rotates the citizen without translating it
     * @throws IllegalArgumentException if angle is not finite
     */
    public static Navigator face(float angle) {
        if (!Float.isFinite(angle)) {
            throw new IllegalArgumentException("angle must be finite: " + angle);
        }
        Navigator navigator = new Navigator();
        navigator.mode = Mode.TURNING;
        navigator.coming = false;
        navigator.faceTarget = normalizeAngle(angle);
        navigator.movementAngle = navigator.faceTarget;
        return navigator;
    }

    /**
     * Resolves the gait for the current citizen state.
     * <p>
     * Approaching navigation resolves against the distance to the target tile center using the
     * route gait override when present, or the citizen gait otherwise. Turning navigation and
     * finished navigation resolve the base citizen gait against zero distance.
     *
     * @param current citizen state whose profile gait and position are used
     * @return resolved gait for this navigation
     * @throws NullPointerException if current is null
     */
    public Gait gait(Citizen current) {
        Objects.requireNonNull(current, "current");
        if (!coming || done()) {
            return current.gait().resolve(0f);
        }
        Gait gait = gaitOverride == null ? current.gait() : gaitOverride;
        return gait.resolve(distance(center(targetX) - current.x(), center(targetY) - current.y()));
    }

    /**
     * Returns the fence crossing currently in progress.
     *
     * @return active directed crossing, or null when no fence crossing is underway
     */
    public Climb climbing() {
        return activeClimb;
    }

    /**
     * Returns the travel direction used for movement packets.
     * <p>
     * This direction is independent of the gradually rotated visual facing while translating.
     *
     * @return current travel direction in radians
     */
    public float movementAngle() {
        return movementAngle;
    }

    /**
     * Closes any door or window opened by this navigator and aborts an active passage crossing.
     * <p>
     * Calling this method when no passage is active has no effect. An in-progress crossing is
     * stopped and replanned on the next advance without moving the citizen.
     */
    public void cancelPassage() {
        boolean crossing = activePassage != null;
        closeActivePassage();
        if (!crossing) {
            return;
        }
        if (mode == Mode.CLIMBING) {
            activeClimb = null;
            climbLanded = false;
            climbElapsed = 0f;
        }
        if (mode == Mode.MOVING || mode == Mode.PIVOTING || mode == Mode.CLIMBING) {
            passageAborted = true;
        }
    }

    /**
     * Advances navigation by the given elapsed time, clamped to 0.1 seconds.
     *
     * @param current citizen state before this tick
     * @param seconds elapsed time in seconds; non-positive or NaN values do not advance movement or turning
     * @return citizen state after planning, translation, and turning for this tick
     * @throws NullPointerException if current is null
     */
    public Citizen advance(Citizen current, float seconds) {
        return advance(current, seconds, null);
    }

    /**
     * Advances navigation by the given elapsed time, clamped to 0.1 seconds, using an optional actor
     * for door and window interactions.
     *
     * @param current citizen state before this tick
     * @param seconds elapsed time in seconds; non-positive or NaN values do not advance movement or turning
     * @param actor player used to open and close passages, may be null
     * @return citizen state after planning, translation, and turning for this tick
     * @throws NullPointerException if current is null
     */
    public Citizen advance(Citizen current, float seconds, IsoPlayer actor) {
        Objects.requireNonNull(current, "current");
        if (mode == Mode.DONE || mode == Mode.BLOCKED) {
            return current;
        }
        if (passageAborted) {
            passageAborted = false;
            return stopForReplan(current, current.x(), current.y(), current.angle());
        }
        float dt = clampSeconds(seconds);
        float x = current.x();
        float y = current.y();
        float angle = current.angle();

        if (mode == Mode.TURNING) {
            return advanceTurn(current, angle, dt, actor);
        }

        if (mode == Mode.PIVOTING) {
            float delta = angleDelta(angle, pivotTarget);
            if (Math.abs(delta) <= ANGLE_EPSILON) {
                angle = pivotTarget;
                mode = Mode.MOVING;
            } else {
                if (dt <= 0f) {
                    return current.at(x, y, current.z(), normalizeAngle(angle));
                }
                float maxTurn = TURN_SPEED * dt;
                if (Math.abs(delta) <= maxTurn) {
                    angle = pivotTarget;
                } else {
                    angle = normalizeAngle(angle + Math.signum(delta) * maxTurn);
                }
                positionX = x;
                positionY = y;
                return current.at(x, y, current.z(), angle);
            }
        }

        if (mode == Mode.CLIMBING) {
            if (climbLanded) {
                climbLanded = false;
                activeClimb = null;
                pathIndex++;
                mode = Mode.MOVING;
            } else {
                if (!isActiveCrossingOpen()) {
                    Route.DirectedEdge excluded = activePassage != null
                            ? activeEdgeExclusion() : null;
                    return stopForReplan(current, x, y, angle, excluded);
                }
                if (dt <= 0f) {
                    return current.at(x, y, current.z(), normalizeAngle(angle));
                }
                climbElapsed += dt;
                angle = climbAngle;
                movementAngle = normalizeAngle(climbAngle);
                if (climbElapsed >= climbDuration) {
                    x = climbEndX;
                    y = climbEndY;
                    climbElapsed = climbDuration;
                    activeClimb = null;
                    climbLanded = true;
                    closeActivePassage();
                    positionX = x;
                    positionY = y;
                    return current.at(x, y, current.z(), normalizeAngle(angle));
                }
                float progress = climbElapsed / climbDuration;
                x = climbStartX + (climbEndX - climbStartX) * progress;
                y = climbStartY + (climbEndY - climbStartY) * progress;
                positionX = x;
                positionY = y;
                return current.at(x, y, current.z(), normalizeAngle(angle));
            }
        }

        if (mode == Mode.PLANNING) {
            Route.Status status = route.step();
            if (status == Route.Status.PLANNING) {
                positionX = x;
                positionY = y;
                return current;
            }
            if (status == Route.Status.NO_PATH) {
                String reason = route.noPathReason();
                if (replanned) {
                    reason = "replan: " + reason;
                }
                route = null;
                path = null;
                edges = null;
                pathIndex = 0;
                activeClimb = null;
                climbLanded = false;
                markBlocked(reason);
                positionX = x;
                positionY = y;
                return current;
            }
            List<Route.Cell> rawPath = route.path();
            List<Route.Edge> rawEdges = route.edges();
            route = null;
            setPath(rawPath, rawEdges);
            pathIndex = 0;
            mode = Mode.MOVING;
        }

        if (mode == Mode.MOVING) {
            float budget = gait(current).speed() * dt;
            float turnBudget = TURN_SPEED * dt;
            while (mode == Mode.MOVING) {
                if (path == null || pathIndex >= path.size()) {
                    if (!isFinalEdgeOpen()) {
                        return stopForReplan(current, x, y, angle);
                    }
                    float goalAngle = normalizeAngle((float) Math.atan2(
                            center(targetY) - y, center(targetX) - x));
                    faceTarget = goalAngle;
                    movementAngle = goalAngle;
                    if (Math.abs(angleDelta(angle, faceTarget)) <= ANGLE_EPSILON) {
                        angle = faceTarget;
                        return finishApproach(current, x, y, angle, actor);
                    }
                    mode = Mode.TURNING;
                    break;
                }
                Route.Cell target = path.get(pathIndex);
                float tx = center(target.x());
                float ty = center(target.y());
                float dx = tx - x;
                float dy = ty - y;
                float distance = distance(dx, dy);
                if (distance <= DISTANCE_EPSILON) {
                    x = tx;
                    y = ty;
                    pathIndex++;
                    continue;
                }
                Route.Edge edge = null;
                if (pathIndex > 0) {
                    Route.Cell from = path.get(pathIndex - 1);
                    edge = edges.get(pathIndex - 1);
                    if (!isEdgeOpen(edge, from, target)) {
                        Route.DirectedEdge excluded = edge != null && edge.passage() != null
                                ? new Route.DirectedEdge(from.x(), from.y(), target.x(), target.y())
                                : null;
                        return stopForReplan(current, x, y, angle, excluded);
                    }
                }
                float moveAngle = normalizeAngle((float) Math.atan2(dy, dx));
                if (edge != null && edge.passage() != null && edge.climb() == null
                        && activePassage == null) {
                    Route.Cell departure = path.get(pathIndex - 1);
                    if (distance(center(departure.x()) - x, center(departure.y()) - y)
                            > DISTANCE_EPSILON) {
                        return stopForReplan(current, x, y, angle);
                    }
                    movementAngle = moveAngle;
                    if (Math.abs(angleDelta(angle, moveAngle)) > ANGLE_EPSILON) {
                        mode = Mode.PIVOTING;
                        pivotTarget = moveAngle;
                        break;
                    }
                    angle = moveAngle;
                    if (dt <= 0f) {
                        break;
                    }
                    if (!openPassage(edge.passage(), actor)) {
                        return stopForReplan(current, x, y, angle,
                                new Route.DirectedEdge(departure.x(), departure.y(),
                                        target.x(), target.y()));
                    }
                }
                if (edge != null && edge.climb() != null) {
                    movementAngle = moveAngle;
                    if (Math.abs(angleDelta(angle, moveAngle)) > ANGLE_EPSILON) {
                        mode = Mode.PIVOTING;
                        pivotTarget = moveAngle;
                        break;
                    }
                    angle = moveAngle;
                    Route.Cell departure = path.get(pathIndex - 1);
                    if (edge.passage() != null && activePassage == null) {
                        if (distance(center(departure.x()) - x, center(departure.y()) - y)
                                > DISTANCE_EPSILON) {
                            return stopForReplan(current, x, y, angle);
                        }
                        if (dt <= 0f) {
                            break;
                        }
                        if (!openPassage(edge.passage(), actor)) {
                            return stopForReplan(current, x, y, angle,
                                    new Route.DirectedEdge(departure.x(), departure.y(),
                                            target.x(), target.y()));
                        }
                    }
                    activeClimb = edge.climb();
                    climbLanded = false;
                    climbElapsed = 0f;
                    climbDuration = activeClimb.window() ? WINDOW_CLIMB_SECONDS
                            : activeClimb.high() ? HIGH_CLIMB_SECONDS : LOW_CLIMB_SECONDS;
                    climbStartX = center(departure.x());
                    climbStartY = center(departure.y());
                    climbEndX = tx;
                    climbEndY = ty;
                    climbAngle = moveAngle;
                    x = climbStartX;
                    y = climbStartY;
                    edgeTraversalStarted = true;
                    mode = Mode.CLIMBING;
                    break;
                }
                float headingDelta = angleDelta(angle, moveAngle);
                float travelDelta = angleDelta(movementAngle, moveAngle);
                boolean pivot = false;
                if (edge == null) {
                    pivot = pathIndex == 0 && Math.abs(headingDelta) > TURN_THRESHOLD;
                } else {
                    if (!edgeTraversalStarted && Math.abs(headingDelta) > TURN_THRESHOLD) {
                        pivot = true;
                    }
                    if (edgeTraversalStarted && Math.abs(travelDelta) > REVERSE_THRESHOLD) {
                        pivot = true;
                    }
                }
                if (pivot) {
                    mode = Mode.PIVOTING;
                    pivotTarget = moveAngle;
                    movementAngle = moveAngle;
                    break;
                }
                movementAngle = moveAngle;
                if (Math.abs(headingDelta) <= ANGLE_EPSILON) {
                    angle = moveAngle;
                } else if (turnBudget > 0f) {
                    float turn = Math.min(Math.abs(headingDelta), turnBudget);
                    if (Math.abs(headingDelta) <= turn) {
                        angle = moveAngle;
                    } else {
                        angle = normalizeAngle(angle + Math.signum(headingDelta) * turn);
                    }
                    turnBudget -= turn;
                }
                if (budget <= 0f) {
                    break;
                }
                if (budget >= distance) {
                    x = tx;
                    y = ty;
                    budget -= distance;
                    if (edge != null && edge.passage() != null) {
                        closeActivePassage();
                    }
                    pathIndex++;
                    if (edge != null) {
                        edgeTraversalStarted = true;
                    }
                } else {
                    x += (dx / distance) * budget;
                    y += (dy / distance) * budget;
                    budget = 0f;
                    if (edge != null) {
                        edgeTraversalStarted = true;
                    }
                    if (distance(tx - x, ty - y) <= DISTANCE_EPSILON) {
                        x = tx;
                        y = ty;
                        if (edge != null && edge.passage() != null) {
                            closeActivePassage();
                        }
                        pathIndex++;
                        continue;
                    }
                    break;
                }
            }
        }

        positionX = x;
        positionY = y;
        return current.at(x, y, current.z(), normalizeAngle(angle));
    }

    /**
     * Returns the real distance to the next immediate route node while translating.
     *
     * @return remaining distance in world units, or 0 when planning, pivoting, climbing, turning, or idle
     */
    public float remaining() {
        if (mode != Mode.MOVING || path == null || pathIndex < 0 || pathIndex >= path.size()) {
            return 0f;
        }
        Route.Cell next = path.get(pathIndex);
        return distance(center(next.x()) - positionX, center(next.y()) - positionY);
    }

    /**
     * Returns the predicted distance through the current straight collinear run of walking nodes.
     * <p>
     * The prediction stops at turns, non-collinear segments, fence crossings, and unopened passages.
     *
     * @return predicted distance in world units, or 0 when not translating along a walking segment
     */
    public float predictionDistance() {
        if (mode != Mode.MOVING || path == null || edges == null
                || pathIndex < 0 || pathIndex >= path.size()) {
            return 0f;
        }
        if (pathIndex > 0) {
            Route.Edge entry = edges.get(pathIndex - 1);
            if (entry.climb() != null) {
                return 0f;
            }
            if (entry.passage() != null && activePassage != entry.passage()) {
                return 0f;
            }
        }
        Route.Cell first = path.get(pathIndex);
        float firstX = center(first.x());
        float firstY = center(first.y());
        float remaining = distance(firstX - positionX, firstY - positionY);
        if (remaining <= DISTANCE_EPSILON) {
            return 0f;
        }
        float dirX = (firstX - positionX) / remaining;
        float dirY = (firstY - positionY) / remaining;
        float total = remaining;
        float currentX = firstX;
        float currentY = firstY;
        for (int index = pathIndex; index + 1 < path.size() && index < edges.size(); index++) {
            if (edges.get(index).climb() != null || edges.get(index).passage() != null) {
                break;
            }
            Route.Cell next = path.get(index + 1);
            float nx = center(next.x());
            float ny = center(next.y());
            float segment = distance(nx - currentX, ny - currentY);
            if (segment <= DISTANCE_EPSILON) {
                currentX = nx;
                currentY = ny;
                continue;
            }
            float dot = ((nx - currentX) / segment) * dirX + ((ny - currentY) / segment) * dirY;
            float cross = Math.abs(((nx - currentX) / segment) * dirY - ((ny - currentY) / segment) * dirX);
            if (dot < 1f - 1e-4f || cross > 1e-4f) {
                break;
            }
            total += segment;
            currentX = nx;
            currentY = ny;
        }
        return total;
    }

    /**
     * Returns whether navigation has finished or been permanently blocked.
     *
     * @return true when no further changes will occur
     */
    public boolean done() {
        return mode == Mode.DONE || mode == Mode.BLOCKED;
    }

    /**
     * Returns whether navigation ended because no route could be found.
     *
     * @return true when navigation is finished due to a blocked or unreachable route
     */
    public boolean blocked() {
        return mode == Mode.BLOCKED;
    }

    /**
     * Returns a concise reason why navigation became blocked.
     * <p>
     * The reason includes the target tile coordinates and the failure cause. It is empty
     * unless navigation is blocked.
     *
     * @return blocked reason with target coordinates, or an empty string when not blocked
     */
    public String blockedReason() {
        return blockedReason;
    }

    private Citizen advanceTurn(Citizen current, float angle, float dt, IsoPlayer actor) {
        float delta = angleDelta(angle, faceTarget);
        if (Math.abs(delta) <= ANGLE_EPSILON) {
            if (!isFinalEdgeOpen()) {
                return stopForReplan(current, current.x(), current.y(), angle);
            }
            return finishApproach(current, current.x(), current.y(), faceTarget, actor);
        }
        if (dt <= 0f) {
            return current.at(current.x(), current.y(), current.z(), normalizeAngle(angle));
        }
        float maxTurn = TURN_SPEED * dt;
        if (Math.abs(delta) <= maxTurn) {
            if (!isFinalEdgeOpen()) {
                return stopForReplan(current, current.x(), current.y(), angle);
            }
            return finishApproach(current, current.x(), current.y(), faceTarget, actor);
        }
        float nextAngle = normalizeAngle(angle + Math.signum(delta) * maxTurn);
        return current.at(current.x(), current.y(), current.z(), nextAngle);
    }

    private Citizen stopForReplan(Citizen current, float x, float y, float angle) {
        return stopForReplan(current, x, y, angle, null);
    }

    private Citizen stopForReplan(Citizen current, float x, float y, float angle,
            Route.DirectedEdge excluded) {
        closeActivePassage();
        passageAborted = false;
        positionX = x;
        positionY = y;
        float stoppedAngle = normalizeAngle(angle);
        Citizen stopped = current.at(x, y, current.z(), stoppedAngle);
        activeClimb = null;
        climbLanded = false;
        climbElapsed = 0f;
        path = null;
        edges = null;
        pathIndex = 0;
        edgeTraversalStarted = false;
        if (replanned) {
            route = null;
            markBlocked("replan limit");
            return stopped;
        }
        replanned = true;
        if (excluded != null) {
            excludedPassage = excluded;
        }
        route = new Route(tile(x), tile(y), z, targetX, targetY, check, excludedPassage);
        mode = Mode.PLANNING;
        return stopped;
    }

    private void markBlocked(String reason) {
        mode = Mode.BLOCKED;
        blockedReason = "target=(" + targetX + ", " + targetY + "): " + reason;
    }

    private boolean openPassage(Passage passage, IsoPlayer actor) {
        if (passage == null || activePassage != null) {
            return false;
        }
        if (!passage.open(actor)) {
            return false;
        }
        activePassage = passage;
        passageActor = actor;
        return passage.clear();
    }

    private void closeActivePassage() {
        Passage passage = activePassage;
        IsoPlayer actor = passageActor;
        activePassage = null;
        passageActor = null;
        if (passage != null) {
            passage.close(actor);
        }
    }

    private boolean isActiveCrossingOpen() {
        if (activePassage != null) {
            return activePassage.clear();
        }
        return isClimbOpen(activeClimb);
    }

    private boolean isFinalEdgeOpen() {
        if (check == null || path == null || path.isEmpty()) {
            return true;
        }
        Route.Cell goal = finalCell();
        if (goal == null) {
            return true;
        }
        if (check.canApproach(goal.x(), goal.y(), targetX, targetY, z)) {
            return true;
        }
        return finalDoorPassage(goal) != null;
    }

    private Route.Cell finalCell() {
        if (path == null || path.isEmpty()) {
            return null;
        }
        return path.get(path.size() - 1);
    }

    private Passage finalDoorPassage(Route.Cell goal) {
        if (check == null || goal == null) {
            return null;
        }
        if (check.canApproach(goal.x(), goal.y(), targetX, targetY, z)) {
            return null;
        }
        if (isExcludedPassage(goal.x(), goal.y(), targetX, targetY)) {
            return null;
        }
        Passage passage = check.passage(goal.x(), goal.y(), targetX, targetY, z);
        return passage != null && !passage.window() ? passage : null;
    }

    private boolean isExcludedPassage(int x, int y, int nx, int ny) {
        return excludedPassage != null
                && excludedPassage.x() == x
                && excludedPassage.y() == y
                && excludedPassage.nx() == nx
                && excludedPassage.ny() == ny;
    }

    private Route.DirectedEdge activeEdgeExclusion() {
        if (path == null || pathIndex <= 0 || pathIndex >= path.size()) {
            return null;
        }
        Route.Cell from = path.get(pathIndex - 1);
        Route.Cell to = path.get(pathIndex);
        return new Route.DirectedEdge(from.x(), from.y(), to.x(), to.y());
    }

    private Citizen finishApproach(Citizen current, float x, float y, float angle, IsoPlayer actor) {
        if (!isFinalEdgeOpen()) {
            return stopForReplan(current, x, y, angle);
        }
        Route.Cell goal = finalCell();
        if (goal != null && check != null
                && !check.canApproach(goal.x(), goal.y(), targetX, targetY, z)) {
            Passage door = finalDoorPassage(goal);
            if (door == null) {
                return stopForReplan(current, x, y, angle);
            }
            if (!openFinalDoor(door, actor)) {
                return stopForReplan(current, x, y, angle,
                        new Route.DirectedEdge(goal.x(), goal.y(), targetX, targetY));
            }
        }
        positionX = x;
        positionY = y;
        mode = Mode.DONE;
        return current.at(x, y, current.z(), normalizeAngle(angle));
    }

    private boolean openFinalDoor(Passage door, IsoPlayer actor) {
        if (door == null || door.window() || activePassage != null) {
            return false;
        }
        if (!door.open(actor)) {
            return false;
        }
        if (!door.clear()) {
            door.close(actor);
            return false;
        }
        return true;
    }

    private void setPath(List<Route.Cell> rawPath, List<Route.Edge> rawEdges) {
        if (rawPath.isEmpty() || isAlreadyStraight(rawPath, rawEdges)) {
            path = rawPath;
            edges = rawEdges;
            return;
        }
        List<Route.Cell> smoothedCells = new ArrayList<>();
        List<Route.Edge> smoothedEdges = new ArrayList<>();
        smoothedCells.add(rawPath.get(0));
        int anchor = 0;
        while (anchor < rawPath.size() - 1) {
            int maxIndex = Math.min(rawPath.size() - 1, anchor + MAX_SMOOTH_STEPS);
            int walkEnd = anchor;
            while (walkEnd < maxIndex && rawEdges.get(walkEnd).climb() == null
                    && rawEdges.get(walkEnd).passage() == null) {
                walkEnd++;
            }
            int chosen = anchor + 1;
            for (int candidate = walkEnd; candidate > anchor + 1; candidate--) {
                if (lineOfSightWalk(rawPath.get(anchor), rawPath.get(candidate))) {
                    chosen = candidate;
                    break;
                }
            }
            Route.Cell from = rawPath.get(anchor);
            Route.Cell to = rawPath.get(chosen);
            Route.Edge edge;
            if (chosen == anchor + 1) {
                edge = rawEdges.get(anchor);
            } else {
                edge = new Route.Edge(to.x() - from.x(), to.y() - from.y(), null, true);
            }
            smoothedCells.add(to);
            smoothedEdges.add(edge);
            anchor = chosen;
        }
        path = List.copyOf(smoothedCells);
        edges = List.copyOf(smoothedEdges);
    }

    private static boolean isAlreadyStraight(List<Route.Cell> rawPath, List<Route.Edge> rawEdges) {
        if (rawPath.size() <= 2) {
            return true;
        }
        if (rawEdges.size() != rawPath.size() - 1) {
            return false;
        }
        Route.Edge first = rawEdges.get(0);
        if (first.climb() != null || first.passage() != null) {
            return false;
        }
        for (Route.Edge edge : rawEdges) {
            if (edge.climb() != null || edge.passage() != null
                    || edge.dx() != first.dx() || edge.dy() != first.dy()) {
                return false;
            }
        }
        return true;
    }

    private boolean isEdgeOpen(Route.Edge edge, Route.Cell from, Route.Cell to) {
        if (edge == null) {
            return false;
        }
        if (edge.passage() != null) {
            if (edge.diagonal()) {
                return false;
            }
            if (activePassage != null) {
                return activePassage == edge.passage() && activePassage.clear();
            }
            Passage current = check.passage(from.x(), from.y(), to.x(), to.y(), z);
            return current != null && edge.passage().sameOpening(current);
        }
        if (edge.climb() != null) {
            return isClimbOpen(edge.climb());
        }
        if (edge.smoothed()) {
            return lineOfSightWalk(from, to);
        }
        if (!check.canWalk(from.x(), from.y(), to.x(), to.y(), z)) {
            return false;
        }
        if (edge.diagonal()) {
            if (to.x() == targetX && from.y() == targetY) {
                return false;
            }
            if (from.x() == targetX && to.y() == targetY) {
                return false;
            }
        }
        return true;
    }

    private boolean isClimbOpen(Climb climb) {
        if (climb == null) {
            return false;
        }
        Climb current = check.climb(climb.x(), climb.y(), climb.nx(), climb.ny(), climb.z());
        return current != null
                && current.high() == climb.high()
                && current.window() == climb.window()
                && !check.canWalk(climb.x(), climb.y(), climb.nx(), climb.ny(), climb.z());
    }

    private boolean lineOfSightWalk(Route.Cell from, Route.Cell to) {
        int startX = from.x();
        int startY = from.y();
        int endX = to.x();
        int endY = to.y();
        if ((startX == targetX && startY == targetY) || (endX == targetX && endY == targetY)) {
            return false;
        }
        if (startX == endX && startY == endY) {
            return false;
        }
        if (check.penalty(startX, startY, z) > 0) {
            return false;
        }
        int dx = endX - startX;
        int dy = endY - startY;
        int stepX = Integer.compare(dx, 0);
        int stepY = Integer.compare(dy, 0);
        float tMaxX = dx == 0 ? Float.POSITIVE_INFINITY : 0.5f / Math.abs(dx);
        float tMaxY = dy == 0 ? Float.POSITIVE_INFINITY : 0.5f / Math.abs(dy);
        float tDeltaX = dx == 0 ? Float.POSITIVE_INFINITY : 1f / Math.abs(dx);
        float tDeltaY = dy == 0 ? Float.POSITIVE_INFINITY : 1f / Math.abs(dy);
        int cx = startX;
        int cy = startY;
        int guard = 0;
        while (cx != endX || cy != endY) {
            if (++guard > 64) {
                return false;
            }
            if (tMaxX < tMaxY - CORNER_TOLERANCE) {
                int nx = cx + stepX;
                if (!walkLineStep(cx, cy, nx, cy)) {
                    return false;
                }
                cx = nx;
                tMaxX += tDeltaX;
            } else if (tMaxY < tMaxX - CORNER_TOLERANCE) {
                int ny = cy + stepY;
                if (!walkLineStep(cx, cy, cx, ny)) {
                    return false;
                }
                cy = ny;
                tMaxY += tDeltaY;
            } else {
                int sideX = cx + stepX;
                int sideY = cy + stepY;
                int diagX = cx + stepX;
                int diagY = cy + stepY;
                if ((sideX == targetX && cy == targetY)
                        || (cx == targetX && sideY == targetY)
                        || (diagX == targetX && diagY == targetY)) {
                    return false;
                }
                if (!check.canWalk(cx, cy, diagX, diagY, z)) {
                    return false;
                }
                if (!isUnpenalized(sideX, cy) || !isUnpenalized(cx, sideY)
                        || !isUnpenalized(diagX, diagY)) {
                    return false;
                }
                cx = diagX;
                cy = diagY;
                tMaxX += tDeltaX;
                tMaxY += tDeltaY;
            }
        }
        return true;
    }

    private boolean walkLineStep(int x, int y, int nx, int ny) {
        if ((x == targetX && y == targetY) || (nx == targetX && ny == targetY)) {
            return false;
        }
        return check.canWalk(x, y, nx, ny, z) && isUnpenalized(nx, ny);
    }

    private boolean isUnpenalized(int x, int y) {
        return check.penalty(x, y, z) <= 0;
    }

    private static float clampSeconds(float seconds) {
        if (!(seconds > 0f)) {
            return 0f;
        }
        return Math.min(seconds, MAX_STEP_SECONDS);
    }

    private static float normalizeAngle(float angle) {
        return (float) Math.atan2(Math.sin(angle), Math.cos(angle));
    }

    private static float angleDelta(float from, float to) {
        return (float) Math.atan2(Math.sin(to - from), Math.cos(to - from));
    }

    private static int tile(float coordinate) {
        return (int) Math.floor(coordinate);
    }

    private static float center(int tile) {
        return tile + 0.5f;
    }

    private static float distance(float dx, float dy) {
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static final class ApproachCheck implements WorldGrid.StepCheck {
        private final WorldGrid.StepCheck base;
        private final int targetX;
        private final int targetY;
        private final boolean loadedTarget;
        private final boolean doors;

        private ApproachCheck(WorldGrid.StepCheck base, int targetX, int targetY,
                              boolean loadedTarget, boolean doors) {
            this.base = base;
            this.targetX = targetX;
            this.targetY = targetY;
            this.loadedTarget = loadedTarget;
            this.doors = doors;
        }

        /**
         * Permits only unlocked door crossings on door-enabled routes.
         *
         * @param x source tile x coordinate
         * @param y source tile y coordinate
         * @param nx destination tile x coordinate
         * @param ny destination tile y coordinate
         * @param z shared floor
         * @return usable door or null when the crossing is unavailable
         */
        @Override
        public Passage passage(int x, int y, int nx, int ny, int z) {
            Passage passage = doors ? base.passage(x, y, nx, ny, z) : null;
            return passage == null ? null : passage.autonomousDoor();
        }

        /**
         * Delegates cardinal step checks to the wrapped grid predicate.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when the underlying cardinal step is allowed
         */
        @Override
        public boolean canStep(int x, int y, int nx, int ny, int z) {
            return base.canStep(x, y, nx, ny, z);
        }

        /**
         * Delegates walking checks, including adjacent diagonals, to the wrapped predicate.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when the underlying walking check is allowed
         */
        @Override
        public boolean canWalk(int x, int y, int nx, int ny, int z) {
            return base.canWalk(x, y, nx, ny, z);
        }

        /**
         * Delegates traversal penalties to the wrapped grid predicate.
         *
         * @param x cell x coordinate
         * @param y cell y coordinate
         * @param z vertical level of the cell
         * @return extra traversal cost supplied by the wrapped predicate
         */
        @Override
        public int penalty(int x, int y, int z) {
            return base.penalty(x, y, z);
        }

        /**
         * Applies special target approach access while keeping other cells on walking rules.
         *
         * @param x source cell x coordinate
         * @param y source cell y coordinate
         * @param nx destination cell x coordinate
         * @param ny destination cell y coordinate
         * @param z vertical level shared by both cells
         * @return true when the target can be approached or the non-target cell is walkable
         */
        @Override
        public boolean canApproach(int x, int y, int nx, int ny, int z) {
            if (nx == targetX && ny == targetY) {
                if (doors && base.canWalk(x, y, nx, ny, z)) {
                    return true;
                }
                return loadedTarget ? WorldGrid.approachable(x, y, nx, ny, z)
                        : base.canApproach(x, y, nx, ny, z);
            }
            return base.canWalk(x, y, nx, ny, z);
        }
    }

    private enum Mode {
        /**
         * Route search is still expanding nodes incrementally.
         */
        PLANNING,
        /**
         * Route is known and the citizen is translating along walking segments.
         */
        MOVING,
        /**
         * Citizen is turning in place toward the next movement direction.
         */
        PIVOTING,
        /**
         * Citizen is crossing a fence between adjacent tile centers.
         */
        CLIMBING,
        /**
         * Citizen is turning in place toward the final facing angle.
         */
        TURNING,
        /**
         * Navigation has completed successfully.
         */
        DONE,
        /**
         * Navigation stopped because no route is available.
         */
        BLOCKED
    }
}
