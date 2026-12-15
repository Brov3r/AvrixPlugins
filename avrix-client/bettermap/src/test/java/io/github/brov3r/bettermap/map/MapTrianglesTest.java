package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapScene.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapTriangles}.
 */
class MapTrianglesTest {
    @Test
    void concaveRingIsTriangulatedInsideForBothOrientations() {
        List<Point> ring = List.of(
                new Point(0.0, 0.0),
                new Point(4.0, 0.0),
                new Point(4.0, 1.0),
                new Point(1.0, 1.0),
                new Point(1.0, 4.0),
                new Point(0.0, 4.0));
        List<Point> reversed = new ArrayList<>(ring);
        Collections.reverse(reversed);

        for (List<Point> oriented : List.of(ring, reversed)) {
            int[] indices = MapTriangles.triangulate(oriented);

            assertTrianglesInside(oriented, indices, 7.0);
        }
    }

    @Test
    void selfIntersectingRingFallsBackToEmptyResult() {
        List<Point> ring = List.of(
                new Point(0.0, 0.0),
                new Point(4.0, 0.0),
                new Point(4.0, 4.0),
                new Point(2.0, -1.0));

        assertTrue(WorldGeometry.isValidPolygon(ring));
        assertEquals(0, MapTriangles.triangulate(ring).length);
    }

    @Test
    void degenerateRingsFallBackToEmptyResult() {
        List<Point> collinear = List.of(
                new Point(0.0, 0.0),
                new Point(1.0, 0.0),
                new Point(2.0, 0.0));
        List<Point> nonFinite = List.of(
                new Point(0.0, 0.0),
                new Point(Double.NaN, 0.0),
                new Point(0.0, 4.0));

        assertEquals(0, MapTriangles.triangulate(null).length);
        assertEquals(0, MapTriangles.triangulate(List.of()).length);
        assertEquals(0, MapTriangles.triangulate(collinear).length);
        assertEquals(0, MapTriangles.triangulate(nonFinite).length);
    }

    @Test
    void largeConcaveRingWithFarOffsetKeepsAreaAndTrianglesInside() {
        int vertexCount = 64;
        double outerRadius = 2000.0;
        double innerRadius = 1000.0;
        double offsetX = 1_000_000.0;
        double offsetY = -2_000_000.0;
        double angleStep = 2.0 * Math.PI / vertexCount;
        List<Point> ring = new ArrayList<>(vertexCount);
        for (int i = 0; i < vertexCount; i++) {
            double radius = i % 2 == 0 ? outerRadius : innerRadius;
            double angle = angleStep * i;
            ring.add(new Point(offsetX + Math.cos(angle) * radius,
                    offsetY + Math.sin(angle) * radius));
        }
        double expectedArea = 0.5 * vertexCount * outerRadius * innerRadius * Math.sin(angleStep);

        int[] indices = MapTriangles.triangulate(ring);

        assertTrianglesInside(ring, indices, expectedArea);
    }

    private static void assertTrianglesInside(List<Point> ring, int[] indices, double expectedArea) {
        assertTrue(indices.length > 0);
        assertEquals(0, indices.length % 3);
        double area = 0.0;
        for (int i = 0; i < indices.length; i += 3) {
            int first = indices[i];
            int second = indices[i + 1];
            int third = indices[i + 2];
            assertTrue(first >= 0 && first < ring.size());
            assertTrue(second >= 0 && second < ring.size());
            assertTrue(third >= 0 && third < ring.size());
            Point a = ring.get(first);
            Point b = ring.get(second);
            Point c = ring.get(third);
            double triangleArea = triangleArea(a, b, c);
            assertTrue(triangleArea > 0.0);
            area += triangleArea;
            double centroidX = (a.x() + b.x() + c.x()) / 3.0;
            double centroidY = (a.y() + b.y() + c.y()) / 3.0;
            assertTrue(contains(ring, centroidX, centroidY));
        }
        double tolerance = Math.max(1e-6, expectedArea * 1e-9);
        assertEquals(expectedArea, area, tolerance);
    }

    private static double triangleArea(Point a, Point b, Point c) {
        return Math.abs((b.x() - a.x()) * (c.y() - a.y()) - (c.x() - a.x()) * (b.y() - a.y())) * 0.5;
    }

    private static boolean contains(List<Point> ring, double x, double y) {
        boolean inside = false;
        int count = ring.size();
        for (int i = 0, j = count - 1; i < count; j = i++) {
            Point first = ring.get(j);
            Point second = ring.get(i);
            if (onSegment(first, second, x, y)) {
                return true;
            }
            boolean crosses = (first.y() > y) != (second.y() > y);
            if (crosses) {
                double intersectionX = first.x()
                        + (second.x() - first.x()) * (y - first.y()) / (second.y() - first.y());
                if (x < intersectionX) {
                    inside = !inside;
                }
            }
        }
        return inside;
    }

    private static boolean onSegment(Point first, Point second, double x, double y) {
        double cross = (second.x() - first.x()) * (y - first.y())
                - (second.y() - first.y()) * (x - first.x());
        if (Math.abs(cross) > 1e-9) {
            return false;
        }
        return x >= Math.min(first.x(), second.x()) - 1e-9
                && x <= Math.max(first.x(), second.x()) + 1e-9
                && y >= Math.min(first.y(), second.y()) - 1e-9
                && y <= Math.max(first.y(), second.y()) + 1e-9;
    }
}
