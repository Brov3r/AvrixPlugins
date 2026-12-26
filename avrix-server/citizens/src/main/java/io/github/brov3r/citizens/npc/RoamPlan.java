package io.github.brov3r.citizens.npc;

/**
 * Keeps a group's outdoor bearing across local waypoints without querying distant terrain.
 */
final class RoamPlan {
    private static final int LEG_MILLIS = 20_000;
    private static final int HOME_RADIUS = 40;
    private static final int ARRIVAL_RADIUS = 4;

    private final int homeX;
    private final int homeY;
    private final int floor;
    private double goalX;
    private double goalY;
    private long started;
    private boolean directed;
    private boolean continuing;

    RoamPlan(int x, int y, int z) {
        homeX = x;
        homeY = y;
        floor = z;
    }

    boolean onFloor(int z) {
        return floor == z;
    }

    void prepare(int x, int y, long now, long seed) {
        if (Math.hypot(homeX - x, homeY - y) > HOME_RADIUS) {
            aim(x, y, Math.atan2(homeY - y, homeX - x), now, seed);
        } else if (directed && !inProgress(x, y, now)) {
            double turn = Math.toRadians(Math.floorMod(seed, 91) - 45);
            aim(x, y, Math.atan2(goalY - y, goalX - x) + turn, now, seed);
        }
    }

    private void aim(int x, int y, double heading, long now, long seed) {
        int length = 24 + Math.floorMod(seed >>> 8, 9);
        goalX = x + Math.cos(heading) * length;
        goalY = y + Math.sin(heading) * length;
        started = now;
        directed = true;
    }

    void select(int x, int y, int nextX, int nextY, long now, long seed) {
        continuing = directed;
        // A dead end may leave only sideways or backward exits. Commit to the detour.
        if (!directed || (nextX - x) * (goalX - x) + (nextY - y) * (goalY - y) <= 0) {
            aim(x, y, Math.atan2(nextY - y, nextX - x), now, seed);
        }
    }

    void interrupt() {
        directed = false;
        continuing = false;
    }

    boolean continuing() {
        return continuing;
    }

    double cost(int fromX, int fromY, int x, int y) {
        if (!directed) {
            return -Math.hypot(x - fromX, y - fromY);
        }
        double dx = goalX - fromX;
        double dy = goalY - fromY;
        double lateral = Math.abs(dx * (y - fromY) - dy * (x - fromX)) / Math.max(1.0, Math.hypot(dx, dy));
        return Math.hypot(goalX - x, goalY - y) + lateral * 0.5;
    }

    private boolean inProgress(int x, int y, long now) {
        return now >= started && now - started < LEG_MILLIS
                && Math.hypot(goalX - x, goalY - y) > ARRIVAL_RADIUS;
    }

    /**
     * Extends an unobstructed walk between full planning scans. Stops at the first unsafe
     * edge and leaves detours to the next scan.
     *
     * @param world loaded terrain on the current floor
     * @param x current tile along the x axis
     * @param y current tile along the y axis
     * @param now decision time in milliseconds
     * @param radius maximum number of tiles to probe along the major axis
     * @param safe destination filter for danger, failed tiles and activation range
     * @return the furthest safe waypoint, or null if no advance is possible
     */
    Routines.Target extend(GoalWorld world, int x, int y, long now, int radius, LocalRoutes safe) {
        if (!directed || !inProgress(x, y, now)) {
            return null;
        }
        double dx = goalX - x;
        double dy = goalY - y;
        double length = Math.max(Math.abs(dx), Math.abs(dy));
        int lastX = x;
        int lastY = y;
        for (int step = 1; step <= Math.min(radius, length); step++) {
            int nx = x + (int) Math.round(dx * step / length);
            int ny = y + (int) Math.round(dy * step / length);
            if (!open(world, safe, nx, ny)) {
                break;
            }
            if (nx != lastX && ny != lastY) {
                if (!open(world, safe, nx, lastY)
                        || !world.routeAccessible(lastX, lastY, nx, lastY, floor)
                        || !world.routeAccessible(nx, lastY, nx, ny, floor)) {
                    break;
                }
            } else if (!world.routeAccessible(lastX, lastY, nx, ny, floor)) {
                break;
            }
            lastX = nx;
            lastY = ny;
        }
        if (Math.max(Math.abs(lastX - x), Math.abs(lastY - y)) < 2) {
            return null;
        }
        continuing = true;
        return new Routines.Target(lastX, lastY, false);
    }

    private boolean open(GoalWorld world, LocalRoutes safe, int x, int y) {
        return safe.contains(x, y) && world.walkable(x, y, floor) && !world.interior(x, y, floor);
    }
}
