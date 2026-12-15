package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapWindow}.
 */
class MapWindowTest {
    private static final int CELL = 256;
    private static final int SPAN_LIMIT = 12 * CELL;

    @Test
    void regularWindowUsesMiniAndFullRadiusAndWidensMiniAfterThreshold() {
        double centerX = 10 * CELL + 128.0;
        double centerY = 20 * CELL + 128.0;

        MapWindow mini = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                centerX, centerY, 4 * CELL, true);
        assertFalse(mini.overview());
        assertEquals(2, mini.radiusCells());
        assertEquals(8, mini.minCellX());
        assertEquals(12, mini.maxCellX());
        assertEquals(18, mini.minCellY());
        assertEquals(22, mini.maxCellY());

        MapWindow wideMini = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                centerX, centerY, 4 * CELL + 1.0, true);
        assertFalse(wideMini.overview());
        assertEquals(6, wideMini.radiusCells());
        assertEquals(4, wideMini.minCellX());
        assertEquals(16, wideMini.maxCellX());

        MapWindow full = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                centerX, centerY, SPAN_LIMIT, false);
        assertFalse(full.overview());
        assertEquals(6, full.radiusCells());
        assertEquals(4, full.minCellX());
        assertEquals(16, full.maxCellX());
        assertEquals(14, full.minCellY());
        assertEquals(26, full.maxCellY());

        MapWindow fullOverview = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                centerX, centerY, SPAN_LIMIT + 1.0, false);
        assertTrue(fullOverview.overview());
        assertEquals(0, fullOverview.radiusCells());

        MapWindow miniOverview = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                centerX, centerY, SPAN_LIMIT + 1.0, true);
        assertTrue(miniOverview.overview());
    }

    @Test
    void overviewUsesStableNonProceduralBoundsWhenCenterIsInside() {
        MapWindow first = MapWindow.compute(0, 0, 500, 500, 10, 20, 87, 82,
                50 * CELL, 30 * CELL, 4000.0, false);
        MapWindow second = MapWindow.compute(0, 0, 500, 500, 10, 20, 87, 82,
                80 * CELL, 80 * CELL, 4000.0, true);

        assertTrue(first.overview());
        assertEquals(10, first.minCellX());
        assertEquals(87, first.maxCellX());
        assertEquals(20, first.minCellY());
        assertEquals(82, first.maxCellY());
        assertEquals(first, second);
    }

    @Test
    void overviewFallsBackToClampedFullWindowOutsideValidNonProceduralArea() {
        MapWindow outside = MapWindow.compute(0, 0, 500, 500, 10, 20, 87, 82,
                300 * CELL, 300 * CELL, 4000.0, false);
        assertTrue(outside.overview());
        assertEquals(237, outside.minCellX());
        assertEquals(364, outside.maxCellX());
        assertEquals(237, outside.minCellY());
        assertEquals(364, outside.maxCellY());

        MapWindow invalid = MapWindow.compute(0, 0, 500, 500, 90, 20, 10, 82,
                10 * CELL, 10 * CELL, 4000.0, false);
        assertTrue(invalid.overview());
        assertEquals(0, invalid.minCellX());
        assertEquals(127, invalid.maxCellX());
        assertEquals(0, invalid.minCellY());
        assertEquals(127, invalid.maxCellY());
    }

    @Test
    void handlesSmallWorldNegativeCellsAndExtremeCenters() {
        MapWindow normal = MapWindow.compute(2, -5, 4, -4, 2, -5, 4, -4,
                -10000.0, 10000.0, 0.0, false);
        assertFalse(normal.overview());
        assertEquals(2, normal.minCellX());
        assertEquals(4, normal.maxCellX());
        assertEquals(-5, normal.minCellY());
        assertEquals(-4, normal.maxCellY());

        MapWindow smallOverview = MapWindow.compute(2, -5, 4, -4, 2, -5, 4, -4,
                3 * CELL, -4 * CELL, 4000.0, true);
        assertTrue(smallOverview.overview());
        assertEquals(2, smallOverview.minCellX());
        assertEquals(4, smallOverview.maxCellX());
        assertEquals(-5, smallOverview.minCellY());
        assertEquals(-4, smallOverview.maxCellY());

        MapWindow negativeCenter = MapWindow.compute(-10, -10, 10, 10, -10, -10, 10, 10,
                -1.0, -257.0, 0.0, true);
        assertFalse(negativeCenter.overview());
        assertEquals(-3, negativeCenter.minCellX());
        assertEquals(1, negativeCenter.maxCellX());
        assertEquals(-4, negativeCenter.minCellY());
        assertEquals(0, negativeCenter.maxCellY());

        MapWindow positiveExtreme = MapWindow.compute(-200, -200, 200, 200, -200, -200, 200, 200,
                Double.MAX_VALUE, Double.MAX_VALUE, 4000.0, false);
        assertTrue(positiveExtreme.overview());
        assertEquals(73, positiveExtreme.minCellX());
        assertEquals(200, positiveExtreme.maxCellX());
        assertEquals(73, positiveExtreme.minCellY());
        assertEquals(200, positiveExtreme.maxCellY());

        MapWindow negativeExtreme = MapWindow.compute(-200, -200, 200, 200, -200, -200, 200, 200,
                -Double.MAX_VALUE, -Double.MAX_VALUE, 4000.0, false);
        assertTrue(negativeExtreme.overview());
        assertEquals(-200, negativeExtreme.minCellX());
        assertEquals(-73, negativeExtreme.maxCellX());
        assertEquals(-200, negativeExtreme.minCellY());
        assertEquals(-73, negativeExtreme.maxCellY());

        MapWindow nanCenter = MapWindow.compute(-10, -10, 10, 10, -10, -10, 10, 10,
                Double.NaN, Double.NaN, 0.0, false);
        assertFalse(nanCenter.overview());
        assertEquals(-6, nanCenter.minCellX());
        assertEquals(6, nanCenter.maxCellX());
    }

    @Test
    void overviewUsesNegativeNonProceduralBoundsAndRejectsEmptyWorldBounds() {
        MapWindow negative = MapWindow.compute(-200, -200, 100, 100, -50, -40, -20, -10,
                -30 * CELL, -25 * CELL, 4000.0, false);
        assertTrue(negative.overview());
        assertEquals(-50, negative.minCellX());
        assertEquals(-20, negative.maxCellX());
        assertEquals(-40, negative.minCellY());
        assertEquals(-10, negative.maxCellY());

        assertThrows(IllegalArgumentException.class,
                () -> MapWindow.compute(5, 0, 4, 10, 0, 0, 0, 0, 0.0, 0.0, 0.0, false));
        assertThrows(IllegalArgumentException.class,
                () -> MapWindow.compute(0, 5, 10, 4, 0, 0, 0, 0, 0.0, 0.0, 0.0, false));
    }

    @Test
    void regularFullPanReusesPreviousWindowAcrossCellBoundaryJitter() {
        MapWindow previous = MapWindow.compute(-200, -200, 200, 200, -200, -200, 200, 200,
                -10 * CELL - 100.0, -20 * CELL - 100.0, 800.0, false);
        for (double centerX : new double[] {-13 * CELL - 1.0, -13 * CELL, -12 * CELL}) {
            MapWindow candidate = MapWindow.compute(-200, -200, 200, 200, -200, -200, 200, 200,
                    centerX, -21 * CELL - 50.0, 800.0, false);
            assertFalse(candidate.equals(previous));
            assertSame(previous, MapWindow.select(candidate, previous, true,
                    -200, -200, 200, 200, centerX, -21 * CELL - 50.0, 800.0));
        }
    }

    @Test
    void fullWindowReuseRequiresProtectiveMarginAndRejectsLargeShift() {
        MapWindow previous = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                10 * CELL + 128.0, 20 * CELL + 128.0, 512.0, false);
        double insideX = 10 * CELL + 128.0;
        double insideY = 20 * CELL + 128.0;
        double[][] edges = {
                {1536.0, insideY}, {3840.0, insideY}, {insideX, 4096.0}, {insideX, 6400.0},
                {1535.99, insideY}, {3840.01, insideY}, {insideX, 4095.99}, {insideX, 6400.01}
        };
        for (int i = 0; i < edges.length; i++) {
            MapWindow candidate = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                    edges[i][0], edges[i][1], 512.0, false);
            assertSame(i < 4 ? previous : candidate,
                    select(candidate, previous, true, edges[i][0], edges[i][1], 512.0));
        }
        double shiftedX = 40 * CELL + 128.0;
        MapWindow shifted = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                shiftedX, insideY, 512.0, false);
        assertSame(shifted, select(shifted, previous, true, shiftedX, insideY, 512.0));
    }

    @Test
    void fullWindowReuseHandlesZoomOverviewModesAndRadius() {
        MapWindow previous = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                10 * CELL + 128.0, 20 * CELL + 128.0, 500.0, false);
        double x = 11 * CELL + 1.0;
        double y = 20 * CELL + 128.0;
        MapWindow zoomedIn = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100, x, y, 500.0, false);
        MapWindow zoomedOut = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100, x, y, 3000.0, false);
        MapWindow overview = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                x, y, SPAN_LIMIT + 1.0, false);
        MapWindow overviewPrevious = MapWindow.compute(0, 0, 100, 100, 0, 0, 100, 100,
                10 * CELL + 128.0, 20 * CELL + 128.0, SPAN_LIMIT + 1.0, false);
        MapWindow wrongRadius = new MapWindow(previous.minCellX(), previous.minCellY(),
                previous.maxCellX(), previous.maxCellY(), false, 2);
        assertSame(previous, select(zoomedIn, previous, true, x, y, 500.0));
        assertSame(zoomedOut, select(zoomedOut, previous, true, x, y, 3000.0));
        assertSame(overview, select(overview, previous, true, x, y, 500.0));
        assertSame(zoomedIn, select(zoomedIn, overviewPrevious, true, x, y, 500.0));
        assertSame(zoomedIn, select(zoomedIn, previous, false, x, y, 500.0));
        assertSame(zoomedIn, select(zoomedIn, wrongRadius, true, x, y, 500.0));
        assertSame(zoomedIn, select(zoomedIn, previous, true, x, y, Double.NaN));
    }

    private static MapWindow select(MapWindow candidate, MapWindow previous, boolean full,
            double centerX, double centerY, double span) {
        return MapWindow.select(candidate, previous, full, 0, 0, 100, 100, centerX, centerY, span);
    }
}
