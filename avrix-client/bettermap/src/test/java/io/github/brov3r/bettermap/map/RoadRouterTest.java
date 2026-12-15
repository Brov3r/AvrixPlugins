package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadRouterTest {

    @Test
    void choosesShorterPathWithMoreEdges() {
        Road fewerEdges = new Road("fewer-edges", true,
                List.of(point(0, 0), point(5, 5), point(10, 0)));
        Road moreEdges = new Road("more-edges", false,
                List.of(point(0, 0), point(4, 0), point(6, 0), point(10, 0)));
        RoadRouter router = new RoadRouter(List.of(fewerEdges, moreEdges));

        List<Point> path = router.route(point(0, 0), point(10, 0));

        assertEquals(List.of(point(0, 0), point(4, 0), point(6, 0), point(10, 0)), path);
        assertEquals(10.0, RoadRouter.distance(path), 1e-9);
    }

    @Test
    void snapsEndpointsAndRoutesBothWaysAcrossReversedRoad() {
        Road first = new Road("first", true, List.of(point(0, 0), point(10, 0)));
        Road reversed = new Road("reversed", false, List.of(point(20, 0), point(10, 0)));
        RoadRouter router = new RoadRouter(List.of(first, reversed));
        Point start = point(1, 1);
        Point end = point(19, -1);

        List<Point> forward = router.route(start, end);

        List<Point> expected = List.of(start, point(0, 0), point(10, 0), point(20, 0), end);
        assertEquals(expected, forward);
        assertEquals(expected.reversed(), router.route(end, start));
    }

    @Test
    void doesNotCreateIntersectionAtCrossingSegments() {
        Road horizontal = new Road("horizontal", true, List.of(point(0, 0), point(10, 0)));
        Road vertical = new Road("vertical", true, List.of(point(5, -5), point(5, 5)));
        RoadRouter router = new RoadRouter(List.of(horizontal, vertical));

        assertTrue(router.route(point(0, 0), point(5, 5)).isEmpty());
    }

    @Test
    void returnsEmptyPathBetweenDisconnectedIslands() {
        Road left = new Road("left", true, List.of(point(0, 0), point(10, 0)));
        Road rightA = new Road("right-a", true, List.of(point(100, 0), point(110, 0)));
        Road rightB = new Road("right-b", false, List.of(point(110, 0), point(110, 10)));
        RoadRouter router = new RoadRouter(List.of(left, rightA, rightB));

        assertTrue(router.route(point(10, 0), point(110, 10)).isEmpty());
    }

    @Test
    void returnsEmptyPathForEmptyGraph() {
        RoadRouter router = new RoadRouter(List.of());

        assertTrue(router.route(point(0, 0), point(10, 10)).isEmpty());
    }

    @Test
    void skipsZeroLengthSegmentsAndDuplicateEdges() {
        Road repeated = new Road("repeated", true,
                List.of(point(0, 0), point(0, 0), point(10, 0), point(10, 0)));
        Road duplicate = new Road("duplicate", false, List.of(point(10, 0), point(0, 0)));
        Road degenerate = new Road("degenerate", true, List.of(point(5, 5), point(5, 5)));
        RoadRouter router = new RoadRouter(List.of(repeated, duplicate, degenerate));

        assertEquals(List.of(point(0, 0), point(10, 0)),
                router.route(point(0, 0), point(10, 0)));
        assertTrue(new RoadRouter(List.of(degenerate)).route(point(5, 5), point(5, 5)).isEmpty());
    }

    @Test
    void routesWhenBothEndpointsSnapToSameVertex() {
        Road road = new Road("road", true, List.of(point(0, 0), point(10, 0)));
        RoadRouter router = new RoadRouter(List.of(road));

        assertEquals(List.of(point(0, 0)), router.route(point(0, 0), point(0, 0)));

        Point start = point(0.2, 0.1);
        Point end = point(0.1, -0.2);
        assertEquals(List.of(start, point(0, 0), end), router.route(start, end));
    }

    @Test
    void returnsImmutableRouteAndEmptyResult() {
        RoadRouter router = new RoadRouter(List.of(
                new Road("road", true, List.of(point(0, 0), point(10, 0))),
                new Road("island", false, List.of(point(100, 100), point(120, 100)))));
        List<Point> path = router.route(point(0, 0), point(10, 0));
        List<Point> unreachable = router.route(point(0, 0), point(100, 100));

        assertTrue(unreachable.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> path.add(point(5, 5)));
        assertThrows(UnsupportedOperationException.class, () -> unreachable.add(point(0, 0)));
    }

    @Test
    void computesDistanceAsSumOfSegmentLengths() {
        List<Point> path = List.of(point(0, 0), point(3, 4), point(3, 8));

        assertEquals(9.0, RoadRouter.distance(path), 1e-9);
        assertEquals(0.0, RoadRouter.distance(List.of(point(1, 1))), 1e-9);
        assertEquals(0.0, RoadRouter.distance(List.of()), 1e-9);
    }

    private static Point point(double x, double y) {
        return new Point(x, y);
    }
}
