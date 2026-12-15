package io.github.brov3r.bettermap.map;

/**
 * Immutable cell window selected for a world map snapshot.
 *
 * @param minCellX first inclusive cell column of the window
 * @param minCellY first inclusive cell row of the window
 * @param maxCellX last inclusive cell column of the window
 * @param maxCellY last inclusive cell row of the window
 * @param overview whether the window represents an overview scene
 * @param radiusCells nominal center radius for a regular window, or zero for an overview window
 */
record MapWindow(int minCellX, int minCellY, int maxCellX, int maxCellY, boolean overview, int radiusCells) {
    private static final int CELL_SIZE = 256;
    private static final int MINI_RADIUS = 2;
    private static final int DEFAULT_RADIUS = 6;
    private static final int MINI_WIDE_SPAN = 4 * CELL_SIZE;
    private static final int OVERVIEW_SPAN = 12 * CELL_SIZE;
    private static final int MAX_OVERVIEW_CELLS = 128;

    /**
     * Computes the cell window for a map viewport span and center.
     *
     * @param worldMinX first inclusive cell column of the full world
     * @param worldMinY first inclusive cell row of the full world
     * @param worldMaxX last inclusive cell column of the full world
     * @param worldMaxY last inclusive cell row of the full world
     * @param nonProceduralMinX first inclusive non-procedural cell column
     * @param nonProceduralMinY first inclusive non-procedural cell row
     * @param nonProceduralMaxX last inclusive non-procedural cell column
     * @param nonProceduralMaxY last inclusive non-procedural cell row
     * @param centerX world center X coordinate
     * @param centerY world center Y coordinate
     * @param span viewport diagonal span in world tiles
     * @param mini whether the source viewport is the minimap
     * @return immutable cell window for the requested view
     * @throws IllegalArgumentException when the full world cell bounds are empty
     */
    static MapWindow compute(int worldMinX, int worldMinY, int worldMaxX, int worldMaxY,
            int nonProceduralMinX, int nonProceduralMinY, int nonProceduralMaxX, int nonProceduralMaxY,
            double centerX, double centerY, double span, boolean mini) {
        if (worldMinX > worldMaxX || worldMinY > worldMaxY) {
            throw new IllegalArgumentException("World cell bounds must not be empty.");
        }
        if (span > OVERVIEW_SPAN) {
            return overview(worldMinX, worldMinY, worldMaxX, worldMaxY,
                    nonProceduralMinX, nonProceduralMinY, nonProceduralMaxX, nonProceduralMaxY,
                    centerX, centerY);
        }
        int radius = mini && !(span > MINI_WIDE_SPAN) ? MINI_RADIUS : DEFAULT_RADIUS;
        int centerCellX = clampCell(centerX, worldMinX, worldMaxX);
        int centerCellY = clampCell(centerY, worldMinY, worldMaxY);
        int minCellX = (int) Math.max((long) worldMinX, (long) centerCellX - radius);
        int maxCellX = (int) Math.min((long) worldMaxX, (long) centerCellX + radius);
        int minCellY = (int) Math.max((long) worldMinY, (long) centerCellY - radius);
        int maxCellY = (int) Math.min((long) worldMaxY, (long) centerCellY + radius);
        return new MapWindow(minCellX, minCellY, maxCellX, maxCellY, false, radius);
    }

    /**
     * Selects the window to load for a view, preferring the previously loaded regular full-screen window
     * when it still contains the padded viewport and otherwise returning the candidate window.
     * <p>
     * Reuse is allowed only for a regular full-screen view, never for overview, minimap or closed views.
     * The candidate and previous windows must have the same radius, the span must be finite and positive,
     * the center must be finite, the previous bounds must lie inside the current world, and the viewport
     * square centered at {@code centerX, centerY} with radius {@code span / 2 + 256} tiles must fit
     * entirely inside the previous window on both axes.
     *
     * @param candidate freshly computed window for the current view
     * @param previous previously loaded regular full-screen window, or null when none exists
     * @param full whether the active view is the regular full-screen map
     * @param worldMinX first inclusive cell column of the full world
     * @param worldMinY first inclusive cell row of the full world
     * @param worldMaxX last inclusive cell column of the full world
     * @param worldMaxY last inclusive cell row of the full world
     * @param centerX world center X coordinate of the viewport
     * @param centerY world center Y coordinate of the viewport
     * @param span viewport diagonal span in world tiles
     * @return the previous window when it is safe to reuse, otherwise the candidate window
     */
    static MapWindow select(MapWindow candidate, MapWindow previous, boolean full,
            int worldMinX, int worldMinY, int worldMaxX, int worldMaxY,
            double centerX, double centerY, double span) {
        if (!full || candidate.overview() || previous == null
                || previous.overview() || previous.radiusCells() != candidate.radiusCells()) {
            return candidate;
        }
        if (!Double.isFinite(centerX) || !Double.isFinite(centerY)
                || !Double.isFinite(span) || span <= 0.0) {
            return candidate;
        }
        if (worldMinX > worldMaxX || worldMinY > worldMaxY
                || previous.minCellX() < worldMinX || previous.maxCellX() > worldMaxX
                || previous.minCellY() < worldMinY || previous.maxCellY() > worldMaxY
                || previous.minCellX() > previous.maxCellX()
                || previous.minCellY() > previous.maxCellY()) {
            return candidate;
        }
        double radius = span / 2.0 + CELL_SIZE;
        double left = centerX - radius;
        double right = centerX + radius;
        double top = centerY - radius;
        double bottom = centerY + radius;
        double previousLeft = previous.minCellX() * (double) CELL_SIZE;
        double previousRight = (previous.maxCellX() + 1.0) * CELL_SIZE;
        double previousTop = previous.minCellY() * (double) CELL_SIZE;
        double previousBottom = (previous.maxCellY() + 1.0) * CELL_SIZE;
        boolean containsViewport = left >= previousLeft && right <= previousRight
                && top >= previousTop && bottom <= previousBottom;
        return containsViewport ? previous : candidate;
    }

    private static MapWindow overview(int worldMinX, int worldMinY, int worldMaxX, int worldMaxY,
            int nonProceduralMinX, int nonProceduralMinY, int nonProceduralMaxX, int nonProceduralMaxY,
            double centerX, double centerY) {
        long rawCellX = rawCell(centerX);
        long rawCellY = rawCell(centerY);
        boolean nonProceduralValid = nonProceduralMinX <= nonProceduralMaxX
                && nonProceduralMinY <= nonProceduralMaxY
                && nonProceduralMinX >= worldMinX && nonProceduralMaxX <= worldMaxX
                && nonProceduralMinY >= worldMinY && nonProceduralMaxY <= worldMaxY;
        boolean insideNonProcedural = nonProceduralValid
                && rawCellX >= nonProceduralMinX && rawCellX <= nonProceduralMaxX
                && rawCellY >= nonProceduralMinY && rawCellY <= nonProceduralMaxY;
        int baseMinX;
        int baseMinY;
        int baseMaxX;
        int baseMaxY;
        int centerCellX;
        int centerCellY;
        if (insideNonProcedural) {
            baseMinX = nonProceduralMinX;
            baseMinY = nonProceduralMinY;
            baseMaxX = nonProceduralMaxX;
            baseMaxY = nonProceduralMaxY;
            centerCellX = (int) rawCellX;
            centerCellY = (int) rawCellY;
        } else {
            baseMinX = worldMinX;
            baseMinY = worldMinY;
            baseMaxX = worldMaxX;
            baseMaxY = worldMaxY;
            centerCellX = clampCell(centerX, worldMinX, worldMaxX);
            centerCellY = clampCell(centerY, worldMinY, worldMaxY);
        }
        int width = (int) Math.min((long) baseMaxX - baseMinX + 1L, MAX_OVERVIEW_CELLS);
        int height = (int) Math.min((long) baseMaxY - baseMinY + 1L, MAX_OVERVIEW_CELLS);
        int startX = windowStart(baseMinX, baseMaxX, centerCellX, width);
        int startY = windowStart(baseMinY, baseMaxY, centerCellY, height);
        int maxCellX = (int) ((long) startX + width - 1L);
        int maxCellY = (int) ((long) startY + height - 1L);
        return new MapWindow(startX, startY, maxCellX, maxCellY, true, 0);
    }

    private static int windowStart(int minCell, int maxCell, int centerCell, int windowSize) {
        long worldSize = (long) maxCell - minCell + 1L;
        if (windowSize >= worldSize) {
            return minCell;
        }
        long start = (long) centerCell - ((long) windowSize - 1L) / 2L;
        long maxStart = (long) maxCell - windowSize + 1L;
        if (start < minCell) {
            start = minCell;
        }
        if (start > maxStart) {
            start = maxStart;
        }
        return (int) start;
    }

    private static int clampCell(double coordinate, int minCell, int maxCell) {
        double cell = Math.floor(coordinate / CELL_SIZE);
        if (Double.isNaN(cell)) {
            cell = 0.0;
        }
        if (cell <= minCell) {
            return minCell;
        }
        if (cell >= maxCell) {
            return maxCell;
        }
        return (int) cell;
    }

    private static long rawCell(double coordinate) {
        double cell = Math.floor(coordinate / CELL_SIZE);
        if (Double.isNaN(cell)) {
            return 0L;
        }
        if (cell <= Long.MIN_VALUE) {
            return Long.MIN_VALUE;
        }
        if (cell >= Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        return (long) cell;
    }
}
