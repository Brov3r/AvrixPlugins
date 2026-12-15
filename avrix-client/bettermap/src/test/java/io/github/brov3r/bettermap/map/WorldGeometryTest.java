package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldGeometryTest {
    private static final double TOLERANCE = 1e-9;

    @Test
    void splitsLineCrossingSingleExclusionSquare() {
        List<List<Point>> parts = WorldGeometry.clipPolylineOutsideSquares(
                List.of(point(0, 100), point(500, 100)),
                List.of(point(100, 0)), 300.0);

        assertEquals(2, parts.size());
        assertPolyline(List.of(point(0, 100), point(100, 100)), parts.get(0));
        assertPolyline(List.of(point(400, 100), point(500, 100)), parts.get(1));
    }

    @Test
    void mergesAdjacentExclusionSquares() {
        List<List<Point>> parts = WorldGeometry.clipPolylineOutsideSquares(
                List.of(point(0, 50), point(800, 50)),
                List.of(point(100, 0), point(400, 0)), 300.0);

        assertEquals(2, parts.size());
        assertPolyline(List.of(point(0, 50), point(100, 50)), parts.get(0));
        assertPolyline(List.of(point(700, 50), point(800, 50)), parts.get(1));
    }

    @Test
    void splitsPolylineWhenIntermediateVertexLiesInsideExclusion() {
        List<List<Point>> parts = WorldGeometry.clipPolylineOutsideSquares(
                List.of(point(0, 50), point(200, 50), point(200, 350)),
                List.of(point(100, 0)), 300.0);

        assertEquals(2, parts.size());
        assertPolyline(List.of(point(0, 50), point(100, 50)), parts.get(0));
        assertPolyline(List.of(point(200, 300), point(200, 350)), parts.get(1));
    }

    @Test
    void splitsDiagonalLineCrossingExclusion() {
        List<List<Point>> parts = WorldGeometry.clipPolylineOutsideSquares(
                List.of(point(0, 0), point(500, 500)),
                List.of(point(100, 100)), 300.0);

        assertEquals(2, parts.size());
        assertPolyline(List.of(point(0, 0), point(100, 100)), parts.get(0));
        assertPolyline(List.of(point(400, 400), point(500, 500)), parts.get(1));
    }

    @Test
    void removesLineFullyInsideExclusion() {
        List<List<Point>> parts = WorldGeometry.clipPolylineOutsideSquares(
                List.of(point(150, 150), point(250, 250)),
                List.of(point(100, 100)), 300.0);

        assertTrue(parts.isEmpty());
    }

    @Test
    void keepsLineOutsideAndAlongExclusionBoundary() {
        List<List<Point>> parts = WorldGeometry.clipPolylineOutsideSquares(
                List.of(point(100, 0), point(400, 0)),
                List.of(point(100, 0)), 300.0);

        assertEquals(1, parts.size());
        assertPolyline(List.of(point(100, 0), point(400, 0)), parts.get(0));
    }

    private static void assertPolyline(List<Point> expected, List<Point> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i).x(), actual.get(i).x(), TOLERANCE);
            assertEquals(expected.get(i).y(), actual.get(i).y(), TOLERANCE);
        }
    }

    private static Point point(double x, double y) {
        return new Point(x, y);
    }
}
