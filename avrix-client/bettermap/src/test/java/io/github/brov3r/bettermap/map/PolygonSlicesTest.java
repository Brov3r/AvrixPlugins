package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Point;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link PolygonSlices}.
 */
class PolygonSlicesTest {
    @Test
    void simpleRingInsideCellIsPreservedAsSingleArea() {
        List<Point> ring = List.of(
                new Point(40.0, 40.0),
                new Point(200.0, 40.0),
                new Point(200.0, 200.0),
                new Point(40.0, 200.0));
        List<Area> output = new ArrayList<>();

        PolygonSlices.add(output, Kind.WATER, List.of(ring), 0, 0, List.of());

        assertEquals(1, output.size());
        assertEquals(new Area(Kind.WATER, ring), output.get(0));
        assertEquals(25600.0, totalArea(output), 1e-6);
    }

    @Test
    void courtyardKeepsAreaForBothRingOrientations() {
        List<Point> outer = List.of(
                new Point(40.0, 40.0),
                new Point(200.0, 40.0),
                new Point(200.0, 200.0),
                new Point(40.0, 200.0));
        List<Point> innerSame = List.of(
                new Point(90.0, 90.0),
                new Point(150.0, 90.0),
                new Point(150.0, 150.0),
                new Point(90.0, 150.0));
        List<Point> innerOpposite = List.of(
                new Point(90.0, 90.0),
                new Point(90.0, 150.0),
                new Point(150.0, 150.0),
                new Point(150.0, 90.0));

        for (List<Point> inner : List.of(innerSame, innerOpposite)) {
            List<Area> output = new ArrayList<>();

            PolygonSlices.add(output, Kind.FOREST, List.of(outer, inner), 0, 0, List.of());

            assertSlicesValid(output, Kind.FOREST);
            assertTrue(output.size() > 1);
            assertEquals(22000.0, totalArea(output), 1e-6);
        }
    }

    @Test
    void polygonCrossingCellEdgesIsClippedInNegativeCell() {
        List<Point> ring = List.of(
                new Point(-300.0, -300.0),
                new Point(60.0, -300.0),
                new Point(60.0, -60.0),
                new Point(-300.0, -60.0));
        List<Area> output = new ArrayList<>();

        PolygonSlices.add(output, Kind.WATER, List.of(ring), -1, -1, List.of());

        assertSlicesValid(output, Kind.WATER);
        assertEquals(50176.0, totalArea(output), 1e-6);
        for (Area area : output) {
            for (Point point : area.points()) {
                assertTrue(point.x() >= -256.0 && point.x() <= 0.0);
                assertTrue(point.y() >= -256.0 && point.y() <= 0.0);
            }
        }
    }

    @Test
    void nonAxisSlopeTriangleConservesAreaWhenClipped() {
        List<Point> ring = List.of(
                new Point(0.0, 0.0),
                new Point(300.0, 0.0),
                new Point(0.0, 150.0));
        List<Area> output = new ArrayList<>();

        PolygonSlices.add(output, Kind.PARK, List.of(ring), 0, 0, List.of());

        assertSlicesValid(output, Kind.PARK);
        assertTrue(output.size() > 1);
        assertEquals(22016.0, totalArea(output), 1e-6);
    }

    @Test
    void disjointRingsProduceDisjointAreas() {
        List<Point> first = List.of(
                new Point(20.0, 40.0),
                new Point(90.0, 40.0),
                new Point(90.0, 100.0),
                new Point(20.0, 100.0));
        List<Point> second = List.of(
                new Point(140.0, 150.0),
                new Point(220.0, 150.0),
                new Point(220.0, 230.0),
                new Point(140.0, 230.0));
        List<Area> output = new ArrayList<>();

        PolygonSlices.add(output, Kind.WATER, List.of(first, second), 0, 0, List.of());

        assertSlicesValid(output, Kind.WATER);
        assertEquals(2, output.size());
        assertEquals(10600.0, totalArea(output), 1e-6);
        assertAreasDisjoint(output);
    }

    @Test
    void exclusionSubtractsFullThreeHundredSquareAndKeepsInputsUnchanged() {
        List<Point> ring = new ArrayList<>(List.of(
                new Point(0.0, 0.0),
                new Point(256.0, 0.0),
                new Point(256.0, 256.0),
                new Point(0.0, 256.0)));
        List<List<Point>> rings = new ArrayList<>();
        rings.add(ring);
        List<Point> exclusions = new ArrayList<>();
        exclusions.add(new Point(-50.0, -50.0));
        List<Point> ringSnapshot = List.copyOf(ring);
        List<Point> exclusionSnapshot = List.copyOf(exclusions);
        List<Area> output = new ArrayList<>();

        PolygonSlices.add(output, Kind.HOUSE, rings, 0, 0, exclusions);

        assertSlicesValid(output, Kind.HOUSE);
        assertEquals(3036.0, totalArea(output), 1e-6);
        assertEquals(1, rings.size());
        assertEquals(ringSnapshot, ring);
        assertEquals(exclusionSnapshot, exclusions);
    }

    private static double totalArea(List<Area> areas) {
        double total = 0.0;
        for (Area area : areas) {
            List<Point> points = area.points();
            double twiceArea = 0.0;
            for (int i = 0; i < points.size(); i++) {
                Point current = points.get(i);
                Point next = points.get((i + 1) % points.size());
                twiceArea += current.x() * next.y() - next.x() * current.y();
            }
            total += Math.abs(twiceArea) / 2.0;
        }
        return total;
    }

    private static void assertSlicesValid(List<Area> output, Kind kind) {
        assertFalse(output.isEmpty());
        for (Area area : output) {
            assertEquals(kind, area.kind());
            List<Point> points = area.points();
            assertTrue(points.size() == 3 || points.size() == 4);
            for (int i = 0; i < points.size(); i++) {
                for (int j = i + 1; j < points.size(); j++) {
                    assertFalse(samePoint(points.get(i), points.get(j)));
                }
            }
        }
    }

    private static void assertAreasDisjoint(List<Area> areas) {
        for (int i = 0; i < areas.size(); i++) {
            for (int j = i + 1; j < areas.size(); j++) {
                double[] first = bounds(areas.get(i).points());
                double[] second = bounds(areas.get(j).points());
                boolean separated = first[2] <= second[0] || second[2] <= first[0]
                        || first[3] <= second[1] || second[3] <= first[1];
                assertTrue(separated);
            }
        }
    }

    private static double[] bounds(List<Point> points) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Point point : points) {
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
        }
        return new double[] {minX, minY, maxX, maxY};
    }

    private static boolean samePoint(Point first, Point second) {
        return first.x() == second.x() && first.y() == second.y();
    }
}
