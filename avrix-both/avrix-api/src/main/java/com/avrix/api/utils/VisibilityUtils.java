package com.avrix.api.utils;

import zombie.core.math.PZMath;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;

import java.util.Optional;

/**
 * Tests sight along the game's tile-center ray through loaded squares.
 * <p>
 * The game's adjacent-square results for obstructions and closed doors block sight.
 * A clear transition through a window or an open door does not block sight.
 */
public final class VisibilityUtils {

    private static final int MAX_RAY_STEPS = 10_000;
    private static final SightTrace CLEAR = new SightTrace(true, null);
    private static final SightTrace UNRESOLVED = new SightTrace(false, null);

    private VisibilityUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Checks whether there is a clear line of sight between two world objects.
     *
     * @param from source object
     * @param to   target object
     * @return {@code true} if the entire ray is known to be clear
     */
    public static boolean hasLineOfSight(IsoObject from, IsoObject to) {
        if (from == null || to == null) {
            return false;
        }

        IsoCell cell = resolveCell(from);
        return cell != null && hasLineOfSight(
                cell, from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ());
    }

    /**
     * Checks whether there is a clear line of sight between two points.
     *
     * @param fromX source X
     * @param fromY source Y
     * @param fromZ source Z
     * @param toX   target X
     * @param toY   target Y
     * @param toZ   target Z
     * @return {@code true} if the entire ray is known to be clear
     */
    public static boolean hasLineOfSight(
            float fromX, float fromY, float fromZ, float toX, float toY, float toZ
    ) {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        return cell != null && hasLineOfSight(cell, fromX, fromY, fromZ, toX, toY, toZ);
    }

    /**
     * Checks whether there is a clear line of sight between two points in a cell.
     * The ray is limited to 10,000 steps along its longest axis.
     *
     * @param cell  world cell
     * @param fromX source X
     * @param fromY source Y
     * @param fromZ source Z
     * @param toX   target X
     * @param toY   target Y
     * @param toZ   target Z
     * @return {@code true} for a clear, fully loaded ray; {@code false} for an obstruction or an unresolved ray
     */
    public static boolean hasLineOfSight(
            IsoCell cell, float fromX, float fromY, float fromZ, float toX, float toY, float toZ
    ) {
        return trace(cell, fromX, fromY, fromZ, toX, toY, toZ).clear();
    }

    /**
     * Casts a ray between two world objects and returns the first blocking square.
     *
     * @param from source object
     * @param to   target object
     * @return first confirmed hit, or empty if the ray is clear or unresolved
     */
    public static Optional<RaycastHit> raycast(IsoObject from, IsoObject to) {
        if (from == null || to == null) {
            return Optional.empty();
        }

        IsoCell cell = resolveCell(from);
        return cell == null
                ? Optional.empty()
                : raycast(cell, from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ());
    }

    /**
     * Casts a ray between two points and returns the first blocking square.
     *
     * @param fromX source X
     * @param fromY source Y
     * @param fromZ source Z
     * @param toX   target X
     * @param toY   target Y
     * @param toZ   target Z
     * @return first confirmed hit, or empty if the ray is clear or unresolved
     */
    public static Optional<RaycastHit> raycast(
            float fromX, float fromY, float fromZ, float toX, float toY, float toZ
    ) {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        return cell == null
                ? Optional.empty()
                : raycast(cell, fromX, fromY, fromZ, toX, toY, toZ);
    }

    /**
     * Casts a ray between two points in a cell and returns the first confirmed hit.
     * Invalid coordinates, rays longer than 10,000 steps and unloaded tiles can leave a ray unresolved.
     * Use {@link #hasLineOfSight(IsoCell, float, float, float, float, float, float)} to confirm a clear path.
     *
     * @param cell  world cell
     * @param fromX source X
     * @param fromY source Y
     * @param fromZ source Z
     * @param toX   target X
     * @param toY   target Y
     * @param toZ   target Z
     * @return first confirmed hit, or empty if the ray is clear or unresolved
     */
    public static Optional<RaycastHit> raycast(
            IsoCell cell, float fromX, float fromY, float fromZ, float toX, float toY, float toZ
    ) {
        return Optional.ofNullable(trace(cell, fromX, fromY, fromZ, toX, toY, toZ).hit());
    }

    private static SightTrace trace(
            IsoCell cell, float fromX, float fromY, float fromZ, float toX, float toY, float toZ
    ) {
        if (cell == null || !validPosition(fromX, fromY, fromZ) || !validPosition(toX, toY, toZ)) {
            return UNRESOLVED;
        }

        int x = PZMath.fastfloor(fromX);
        int y = PZMath.fastfloor(fromY);
        int z = PZMath.fastfloor(fromZ);
        int endX = PZMath.fastfloor(toX);
        int endY = PZMath.fastfloor(toY);
        int endZ = PZMath.fastfloor(toZ);
        long lengthX = Math.abs((long) endX - x);
        long lengthY = Math.abs((long) endY - y);
        if (Math.max(lengthX, lengthY) > MAX_RAY_STEPS) {
            return UNRESOLVED;
        }

        IsoGridSquare previous = cell.getGridSquare(x, y, z);
        IsoGridSquare target = cell.getGridSquare(endX, endY, endZ);
        if (previous == null || target == null) {
            return UNRESOLVED;
        }

        // Match LosUtil's elevated-floor adjustment and dominant-axis tie order (Z, Y, X).
        if (endZ == z - 1 && target.HasElevatedFloor()) {
            endZ = z;
            target = cell.getGridSquare(endX, endY, endZ);
            if (target == null) {
                return UNRESOLVED;
            }
        }
        int deltaX = endX - x;
        int deltaY = endY - y;
        int deltaZ = endZ - z;
        int steps = Math.max(Math.max(Math.abs(deltaX), Math.abs(deltaY)), Math.abs(deltaZ));
        if (steps == 0) {
            return CLEAR;
        }

        boolean stepZ = Math.abs(deltaZ) == steps;
        boolean stepY = !stepZ && Math.abs(deltaY) == steps;
        boolean stepX = !stepZ && !stepY;
        float sampleX = x + 0.5f;
        float sampleY = y + 0.5f;
        float sampleZ = z + 0.5f;
        float slopeX = (float) deltaX / steps;
        float slopeY = (float) deltaY / steps;
        float slopeZ = (float) deltaZ / steps;
        for (int step = 0; step < steps; step++) {
            sampleX += slopeX;
            sampleY += slopeY;
            sampleZ += slopeZ;
            x = stepX ? x + Integer.signum(deltaX) : PZMath.fastfloor(sampleX);
            y = stepY ? y + Integer.signum(deltaY) : PZMath.fastfloor(sampleY);
            z = stepZ ? z + Integer.signum(deltaZ) : PZMath.fastfloor(sampleZ);

            IsoGridSquare next = cell.getGridSquare(x, y, z);
            if (next == null) {
                return UNRESOLVED;
            }
            int offsetX = previous.getX() - x;
            int offsetY = previous.getY() - y;
            int offsetZ = previous.getZ() - z;
            if (offsetX != 0 && offsetY != 0 && !hasLoadedCorners(cell, previous, next)) {
                return UNRESOLVED;
            }
            LosUtil.TestResults result = next.testVisionAdjacent(offsetX, offsetY, offsetZ, true, false);
            if (result == LosUtil.TestResults.Blocked || result == LosUtil.TestResults.ClearThroughClosedDoor) {
                return new SightTrace(false, new RaycastHit(
                        next, x + 0.5f + offsetX * 0.5f, y + 0.5f + offsetY * 0.5f,
                        z + 0.5f + offsetZ * 0.5f, result));
            }
            previous = next;
        }
        return previous == target ? CLEAR : UNRESOLVED;
    }

    private static boolean hasLoadedCorners(IsoCell cell, IsoGridSquare from, IsoGridSquare to) {
        int fromX = from.getX();
        int fromY = from.getY();
        int toX = to.getX();
        int toY = to.getY();
        int fromZ = from.getZ();
        int toZ = to.getZ();
        return cell.getGridSquare(fromX, toY, fromZ) != null && cell.getGridSquare(toX, fromY, fromZ) != null
                && (fromZ == toZ || (cell.getGridSquare(fromX, toY, toZ) != null
                && cell.getGridSquare(toX, fromY, toZ) != null));
    }

    private static boolean validPosition(float x, float y, float z) {
        return x >= Integer.MIN_VALUE && x < 0x1.0p31f && y >= Integer.MIN_VALUE && y < 0x1.0p31f
                && z >= -32 && z < 32;
    }

    /**
     * Resolves the cell owning an object.
     *
     * @param object source object
     * @return owning cell, or {@code null}
     */
    private static IsoCell resolveCell(IsoObject object) {
        return IsoWorld.instance == null ? null : object.getCell();
    }

    /**
     * An obstructed transition on the game's tile-center ray.
     *
     * @param square     square entered at the first obstructed transition
     * @param x          X of the midpoint between the two tile centers
     * @param y          Y of the midpoint between the two tile centers
     * @param z          Z of the midpoint between the two tile centers
     * @param testResult vanilla result for the obstructed transition
     */
    public record RaycastHit(
            IsoGridSquare square,
            float x,
            float y,
            float z,
            LosUtil.TestResults testResult
    ) {
    }

    private record SightTrace(boolean clear, RaycastHit hit) {
    }
}
