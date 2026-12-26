package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Person;
import io.github.brov3r.bettermap.map.MapScene.Place;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LiveRouteTest {
    @Test
    void projectsBothApproachesOntoTheSameSegmentAcrossABucketBoundary() {
        RoadRouter router = new RoadRouter(List.of(road(new Point(-30, 10), new Point(40, 10))));
        Point start = new Point(-5, 6);
        Point end = new Point(8, 15);
        List<Point> expected = List.of(start, new Point(-5, 10), new Point(8, 10), end);

        assertEquals(expected, router.connectedRoute(start, end, (a, b) -> true));
        assertEquals(expected.reversed(), router.connectedRoute(end, start, (a, b) -> true));
    }

    @Test
    void comparesBothDirectionsAndReusesSearchStateAcrossQueries() {
        Point left = new Point(0, 0);
        Point right = new Point(100, 0);
        Point upperRight = new Point(100, 30);
        Point upperLeft = new Point(0, 30);
        RoadRouter router = new RoadRouter(List.of(road(left, right, upperRight, upperLeft, left)));
        Point start = new Point(45, 0);
        Point end = new Point(90, 30);
        assertEquals(List.of(start, right, upperRight, end), router.connectedRoute(start, end, (a, b) -> true));
        Point other = new Point(10, 30);
        assertEquals(List.of(other, upperLeft, left, start), router.connectedRoute(other, start, (a, b) -> true));
    }

    @Test
    void ignoresDistantIslandsWhenOnlyOneNetworkIsAccessibleAtBothEnds() {
        Point start = new Point(0, 0);
        Point end = new Point(400, 0);
        List<Road> roads = new ArrayList<>();
        roads.add(road(start, new Point(10, 0)));
        roads.add(road(new Point(0, 20), new Point(200, 20), new Point(400, 20)));
        for (int i = 0; i < 1000; i++) {
            roads.add(road(new Point(0, 1000 + i), new Point(20, 1000 + i)));
        }
        AtomicInteger checks = new AtomicInteger();
        List<Point> route = new RoadRouter(roads).connectedRoute(start, end, (a, b) -> {
            checks.incrementAndGet();
            return true;
        });

        assertEquals(440, RoadRouter.distance(route), 1e-8);
        assertTrue(checks.get() <= 4);
    }

    @Test
    void avoidsApproachesThroughWaterAndUnrelatedBuildings() {
        Point start = new Point(20, 50);
        Point end = new Point(200, 50);
        for (Kind kind : List.of(Kind.WATER, Kind.HOUSE)) {
            Area barrier = new Area(kind, List.of(new Point(30, 0), new Point(40, 0),
                    new Point(40, 200), new Point(30, 200)));
            MapScene scene = new MapScene(List.of(barrier), List.of(road(new Point(50, 50), end)),
                    List.of(), List.of(new Person("Local", start, 0, true)));
            MapSession session = new MapSession(scene);
            session.updateWorld(scene, fog(256), start, false);
            assertFalse(session.navigate(end), kind.name());
        }
    }

    @Test
    void hiddenDestinationAndStopsFollowStreetsWithoutRevealingPlacesOrChangingSearch() {
        Point start = new Point(10, 20);
        Point bend = new Point(150, 20);
        Point stop = new Point(150, 105);
        Point end = new Point(200, 105);
        MapScene scene = new MapScene(List.of(), List.of(road(start, bend, stop, end)),
                List.of(new Place("Store", Kind.SHOP, stop)), List.of(new Person("Local", start, 0, true)));
        WorldFog partial = fog(32);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, partial, start, false);
        assertTrue(session.canNavigate(stop));
        assertTrue(session.navigate(stop));
        assertTrue(session.appendStop(end));
        assertTrue(session.routeThroughFog());
        assertTrue(session.route().contains(bend));
        assertFalse(session.known(stop));
        assertNull(session.find("Store"));
        assertFalse(session.canNavigate(new Point(256, 20)));

        session.updateWorld(scene, partial, new Point(25, 20), false);
        assertEquals(260, session.routeDistance(), 1e-8);
        assertEquals(List.of(stop, end), session.stops());
        session.updateWorld(scene, fog(64), stop, false);
        assertEquals(List.of(end), session.stops());
        assertEquals(end, session.route().getLast());
        session.clearRoute();
        assertFalse(session.routeThroughFog());
    }

    @Test
    void offRoadRouteIntoFogStillGoesAroundWater() {
        Point start = new Point(20, 60);
        Point end = new Point(100, 60);
        Area lake = new Area(Kind.WATER, List.of(new Point(40, 50), new Point(80, 50),
                new Point(80, 70), new Point(40, 70)));
        MapScene scene = new MapScene(List.of(lake), List.of(), List.of(),
                List.of(new Person("Local", start, 0, true)));
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, fog(32), start, false);

        assertTrue(session.navigate(end));
        assertTrue(session.route().stream().anyMatch(p -> p.y() < 50 || p.y() > 70));
        assertFalse(session.known(end));
    }

    @Test
    void arrivingAtFourTilesClearsEvenADeferredRouteAndDoesNotRestoreItOnZoomOut() {
        Point start = new Point(20, 40);
        Point end = new Point(256, 40);
        MapScene scene = new MapScene(List.of(), List.of(road(start, end)), List.of(),
                List.of(new Person("Local", start, 0, true)));
        WorldFog full = WorldFog.capture(0, 0, 1, 0, (x, y) -> false, (x, y) -> x < 128);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, full, start, true);
        assertTrue(session.navigate(end));
        WorldFog partial = fog(128);
        assertNull(session.updateWorld(scene, partial, new Point(251.9, 40), true));
        assertEquals(end, session.hudTarget(null));
        assertEquals(end, session.updateWorld(scene, partial, new Point(252, 40), true));
        assertNull(session.hudTarget(null));
        assertTrue(session.routeSnapshot().isEmpty());
        assertFalse(session.routeThroughFog());
        assertNull(session.updateWorld(scene, full, start, true));
        assertTrue(session.route().isEmpty());
    }

    private static Road road(Point... points) {
        return new Road("Road", false, List.of(points));
    }

    private static WorldFog fog(int knownUntil) {
        return WorldFog.capture(0, 0, 0, 0, (x, y) -> false, (x, y) -> x < knownUntil);
    }
}
