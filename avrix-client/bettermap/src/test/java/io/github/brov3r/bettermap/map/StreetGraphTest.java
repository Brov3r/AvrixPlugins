package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link StreetGraph}.
 */
class StreetGraphTest {

    @Test
    void connectsActualHalfSquareEndpointGapAndRoutesViaRoadRouter() {
        Road bridge = new Road("Salt River Bridge", false,
                List.of(point(12200.0, 6689.0), point(12316.0, 6689.0)));
        Road highway = new Road("Dixie Highway", true,
                List.of(point(12316.0, 6688.5), point(12400.0, 6688.5)));
        MapScene scene = scene(
                List.of(rectangle(Kind.HIGHWAY, 12180.0, 6675.0, 12420.0, 6700.0)),
                List.of(bridge, highway));

        List<Road> connected = StreetGraph.connect(scene);

        assertEquals(2, connected.size());
        assertEquals("Salt River Bridge", connected.get(0).name());
        assertEquals("Dixie Highway", connected.get(1).name());
        assertEquals(bridge.major(), connected.get(0).major());
        assertEquals(highway.major(), connected.get(1).major());
        assertOriginalPointsPreserved(bridge, connected.get(0));
        assertOriginalPointsPreserved(highway, connected.get(1));
        assertThrows(UnsupportedOperationException.class, () -> connected.add(bridge));

        RoadRouter router = new RoadRouter(connected);
        List<Point> path = router.route(point(12200.0, 6689.0), point(12400.0, 6688.5));

        assertTrue(path.contains(point(12316.0, 6689.0)));
        assertTrue(path.contains(point(12316.0, 6688.5)));
    }

    @Test
    void rejectsCloseEndpointsWhenMidpointLiesInWater() {
        Road left = new Road("Left St", false,
                List.of(point(0.0, 0.0), point(10.0, 0.0)));
        Road right = new Road("Right St", false,
                List.of(point(10.5, 0.0), point(20.0, 0.0)));
        MapScene scene = scene(
                List.of(rectangle(Kind.ROAD, -5.0, -5.0, 25.0, 5.0),
                        rectangle(Kind.WATER, 10.2, -1.0, 10.3, 1.0)),
                List.of(left, right));

        List<Road> connected = StreetGraph.connect(scene);

        assertTrue(new RoadRouter(connected).route(point(0.0, 0.0), point(20.0, 0.0)).isEmpty());
        assertEquals(left, connected.get(0));
        assertEquals(right, connected.get(1));
    }

    @Test
    void rejectsCloseEndpointsWithoutRoadSurface() {
        Road left = new Road("Left St", false,
                List.of(point(0.0, 0.0), point(10.0, 0.0)));
        Road right = new Road("Right St", false,
                List.of(point(10.5, 0.0), point(20.0, 0.0)));
        MapScene scene = scene(
                List.of(rectangle(Kind.PARK, -5.0, -5.0, 25.0, 5.0)),
                List.of(left, right));

        List<Road> connected = StreetGraph.connect(scene);

        assertTrue(new RoadRouter(connected).route(point(0.0, 0.0), point(20.0, 0.0)).isEmpty());
    }

    @Test
    void connectsExactTFunctionWithoutRoadSurface() {
        Road through = new Road("Through St", false,
                List.of(point(0.0, 0.0), point(10.0, 0.0)));
        Road branch = new Road("Branch St", false,
                List.of(point(5.0, -5.0), point(5.0, 0.0)));
        MapScene scene = scene(List.of(), List.of(through, branch));

        List<Road> connected = StreetGraph.connect(scene);

        assertEquals(List.of(point(0.0, 0.0), point(5.0, 0.0), point(10.0, 0.0)),
                connected.get(0).points());
        assertEquals(branch, connected.get(1));
        List<Point> path = new RoadRouter(connected).route(point(5.0, -5.0), point(10.0, 0.0));
        assertEquals(List.of(point(5.0, -5.0), point(5.0, 0.0), point(10.0, 0.0)), path);
    }

    @Test
    void joinsInteriorStreetsAtAPavedCrossingButNotOverWater() {
        Road east = new Road("East", true, List.of(point(10, 100), point(510, 100)));
        Road north = new Road("North", true, List.of(point(300, 10), point(300, 340)));
        Area pavement = rectangle(Kind.ROAD, 290, 90, 310, 110);
        List<Road> streets = List.of(east, north);
        RoadRouter router = new RoadRouter(StreetGraph.connect(scene(List.of(pavement), streets)));
        assertTrue(router.route(point(10, 100), point(300, 340)).contains(point(300, 100)));

        Area river = rectangle(Kind.WATER, 295, 95, 305, 105);
        RoadRouter bridge = new RoadRouter(StreetGraph.connect(scene(List.of(pavement, river), streets)));
        assertTrue(bridge.route(point(10, 100), point(300, 340)).isEmpty());
    }

    @Test
    void keepsUnsupportedInteriorCrossingDisconnected() {
        Road horizontal = new Road("Horizontal Rd", true,
                List.of(point(0.0, 0.0), point(48.0, 0.0)));
        Road vertical = new Road("Vertical Rd", true,
                List.of(point(24.0, -24.0), point(24.0, 24.0)));
        MapScene scene = scene(List.of(), List.of(horizontal, vertical));

        List<Road> connected = StreetGraph.connect(scene);

        assertTrue(new RoadRouter(connected).route(point(0.0, 0.0), point(24.0, 24.0)).isEmpty());
        assertOriginalPointsPreserved(horizontal, connected.get(0));
        assertOriginalPointsPreserved(vertical, connected.get(1));
    }

    @Test
    void subdividesLongStraightSegmentWithinMaximumSpacing() {
        Road straight = new Road("Long Rd", false,
                List.of(point(0.0, 0.0), point(50.0, 0.0)));
        MapScene scene = scene(List.of(), List.of(straight));

        List<Road> connected = StreetGraph.connect(scene);

        Road result = connected.get(0);
        assertEquals("Long Rd", result.name());
        assertOriginalPointsPreserved(straight, result);
        assertTrue(result.points().size() > 2);
        for (int index = 1; index < result.points().size(); index++) {
            Point previous = result.points().get(index - 1);
            Point current = result.points().get(index);
            assertEquals(0.0, current.y(), 1e-9);
            assertTrue(current.x() > previous.x());
            assertTrue(Math.hypot(current.x() - previous.x(), current.y() - previous.y()) <= 24.0);
        }
    }

    private static MapScene scene(List<Area> areas, List<Road> roads) {
        return new MapScene(areas, roads, List.of(), List.of());
    }

    private static Area rectangle(Kind kind, double minX, double minY, double maxX, double maxY) {
        return new Area(kind, List.of(
                point(minX, minY),
                point(maxX, minY),
                point(maxX, maxY),
                point(minX, maxY)));
    }

    private static void assertOriginalPointsPreserved(Road original, Road connected) {
        int cursor = 0;
        for (Point point : original.points()) {
            while (cursor < connected.points().size() && !connected.points().get(cursor).equals(point)) {
                cursor++;
            }
            assertTrue(cursor < connected.points().size(), "Missing original point " + point);
            cursor++;
        }
    }

    private static Point point(double x, double y) {
        return new Point(x, y);
    }
}
