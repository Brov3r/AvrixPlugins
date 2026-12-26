package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Person;
import io.github.brov3r.bettermap.map.MapScene.Place;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;
import io.github.brov3r.bettermap.map.MapSession.Category;
import io.github.brov3r.bettermap.map.MapSession.Layer;
import io.github.brov3r.bettermap.map.MapSession.Pin;
import io.github.brov3r.bettermap.map.MapSession.Theme;
import io.github.brov3r.bettermap.map.PreviewDiscovery.Band;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapSession}.
 */
class MapSessionTest {
    @Test
    void camerasStartOnPlayerAndRecenterIndependently() {
        MapSession session = createSession();
        MapCamera main = session.camera(false);
        MapCamera mini = session.camera(true);

        assertNotSame(main, mini);
        assertEquals(0.0, main.x(), 1e-9);
        assertEquals(0.0, main.y(), 1e-9);
        assertEquals(1.15, main.scale(), 1e-9);
        assertEquals(0.0, main.angle(), 1e-9);
        assertEquals(0.0, mini.x(), 1e-9);
        assertEquals(0.0, mini.y(), 1e-9);
        assertEquals(0.62, mini.scale(), 1e-9);
        assertEquals(0.0, mini.angle(), 1e-9);

        main.center(40.0, 50.0);
        main.setAngle(1.25);
        main.setScale(2.0);
        mini.center(-10.0, -20.0);
        mini.setAngle(-0.5);

        session.recenter(false);

        assertEquals(0.0, main.x(), 1e-9);
        assertEquals(0.0, main.y(), 1e-9);
        assertEquals(0.0, main.angle(), 1e-9);
        assertEquals(2.0, main.scale(), 1e-9);
        assertEquals(-10.0, mini.x(), 1e-9);
        assertEquals(-20.0, mini.y(), 1e-9);
        assertEquals(-0.5, mini.angle(), 1e-9);
    }

    @Test
    void knownUsesFogPolygons() {
        MapSession session = createSession();

        assertFalse(session.known(new Point(20.0, 20.0)));
        assertFalse(session.known(new Point(20.0, 40.0)));
        assertTrue(session.known(new Point(40.0, 40.0)));
        assertTrue(session.known(new Point(5.0, 5.0)));
    }

    @Test
    void routesAndPinsAreSharedWhileCamerasMoveIndependently() {
        MapSession session = createSession();
        MapCamera main = session.camera(false);
        MapCamera mini = session.camera(true);
        Point target = new Point(10.0, 0.0);

        assertTrue(session.navigate(target));
        assertFalse(session.route().isEmpty());
        assertEquals(target, session.route().get(session.route().size() - 1));
        assertThrows(UnsupportedOperationException.class, () -> session.route().clear());

        Pin pin = session.addPin("Base", new Point(4.0, 4.0));
        main.center(100.0, 200.0);
        main.setAngle(0.75);
        main.setScale(2.5);
        mini.center(-50.0, -60.0);

        assertEquals(new Point(4.0, 4.0), session.find("base"));
        assertTrue(session.pins().contains(pin));
        assertFalse(session.route().isEmpty());

        session.clearRoute();
        assertTrue(session.route().isEmpty());
    }

    @Test
    void navigateReturnsFalseForUnreachableTarget() {
        MapScene scene = new MapScene(
                List.of(),
                List.of(),
                List.of(),
                List.of(new Person("Local", new Point(0.0, 0.0), 0.0, true)));
        MapSession session = new MapSession(scene);

        assertFalse(session.navigate(new Point(5.0, 5.0)));
        assertTrue(session.route().isEmpty());
    }

    @Test
    void failedNavigationIntoFogClearsPreviousRoute() {
        MapSession session = createSession();

        assertTrue(session.navigate(new Point(10.0, 0.0)));
        assertFalse(session.route().isEmpty());
        assertFalse(session.known(new Point(20.0, 20.0)));

        assertFalse(session.navigate(new Point(20.0, 20.0)));
        assertTrue(session.route().isEmpty());
    }

    @Test
    void fogHidesPlacesAndRoadsFromSearch() {
        MapSession session = createSession();
        session.addPin("Hidden Cache", new Point(20.0, 20.0));

        assertNull(session.find("Market"));
        assertNull(session.find("mark"));
        assertNull(session.find("Central Bank"));
        assertNull(session.find("central"));
        assertNull(session.find("Fog Lane"));
        assertNull(session.find("fog"));

        assertEquals(new Point(8.0, 8.0), session.find("oak avenue cafe"));
        assertEquals(new Point(20.0, 20.0), session.find("Hidden Cache"));
        assertEquals(new Point(20.0, 20.0), session.find("hidden"));
        assertEquals(new Point(20.0, 20.0), session.find("20,20"));
    }

    @Test
    void addPinGeneratesUniqueAutomaticNamesAndRemovesPins() {
        MapSession session = createSession();
        Pin manual = session.addPin("Pin 1", new Point(1.0, 1.0));
        Pin firstAuto = session.addPin("   ", new Point(2.0, 2.0));
        Pin secondAuto = session.addPin(null, new Point(3.0, 3.0));

        assertEquals("Pin 1", manual.name());
        assertEquals("Pin 2", firstAuto.name());
        assertEquals("Pin 3", secondAuto.name());
        assertThrows(UnsupportedOperationException.class, () -> session.pins().add(manual));

        session.removePin(new Pin("Pin 1", new Point(1.0, 1.0)));
        assertFalse(session.pins().contains(manual));
        assertTrue(session.pins().contains(firstAuto));
        assertTrue(session.pins().contains(secondAuto));

        MapSession fresh = createSession();
        Pin first = fresh.addPin("", new Point(5.0, 5.0));
        assertEquals("Pin 1", first.name());
    }

    @Test
    void restartRestoresSmallMovedMinimapAndManualViewAndLayerChoices() {
        MapSession session = createSession();
        MiniLayout layout = new MiniLayout(false);
        layout.resize(96f, 1280, 720);
        layout.move(165f, 215f, 1280, 720);
        layout.manualZoom(1.7);
        layout.manualRotation(-0.2);
        layout.toggleRound();
        layout.toggleFollow();
        session.camera(false).setScale(3.2);
        session.camera(false).setAngle(0.35);
        session.shiftFloor(2);
        session.pinFilter(Category.HOME);
        session.toggle(Layer.TRAIL);
        session.toggle(Layer.ANIMALS);
        session.toggle(Layer.ZOMBIES);
        MapProfile saved = MapProfile.decode(session.profile(layout.state()).encode());
        MiniLayout restored = new MiniLayout(false);
        restored.restore(saved.layout());
        MapSession next = createSession();
        next.restore(saved);
        assertEquals(layout.bounds(1280, 720), restored.bounds(1280, 720));
        assertEquals(96f, restored.bounds(1280, 720).size());
        assertEquals(layout.state(), restored.state());
        assertEquals(3.2, next.camera(false).scale());
        assertEquals(0.35, next.camera(false).angle(), 1e-8);
        assertEquals(session.floor(), next.floor());
        assertFalse(next.automaticFloor());
        assertEquals(Category.HOME, next.pinFilter());
        assertTrue(next.visible(Layer.TRAIL));
        assertTrue(next.visible(Layer.ANIMALS));
        assertTrue(next.visible(Layer.ZOMBIES));
    }

    @Test
    void defaultsThemeCycleAndLayerToggles() {
        MapSession session = createSession();
        assertEquals(Theme.CLASSIC, session.theme());
        for (Layer layer : Layer.values()) {
            assertEquals(layer != Layer.TRAIL && layer != Layer.ANIMALS && layer != Layer.ZOMBIES,
                    session.visible(layer));
        }

        session.toggle(Layer.ROADS);
        assertFalse(session.visible(Layer.ROADS));
        assertTrue(session.visible(Layer.BUILDINGS));
        session.toggle(Layer.ROADS);
        assertTrue(session.visible(Layer.ROADS));

        session.cycleTheme();
        assertEquals(Theme.MODERN, session.theme());
        session.cycleTheme();
        assertEquals(Theme.DARK, session.theme());
        session.cycleTheme();
        assertEquals(Theme.MILITARY, session.theme());
        session.cycleTheme();
        assertEquals(Theme.CLASSIC, session.theme());
    }

    @Test
    void findResolvesCoordinatesAndPrefersExactNames() {
        MapSession session = createSearchSession();
        session.addPin("Safe House", new Point(6.0, 7.0));

        assertEquals(new Point(12.5, -3.0), session.find(" 12.5 , -3 "));
        assertEquals(new Point(4.0, 8.0), session.find("4 8"));
        assertNull(session.find("NaN 5"));
        assertNull(session.find("Infinity, 2"));
        assertNull(session.find("9e999 1"));
        assertNull(session.find("1e300,1"));
        assertNull(session.find("2147483648 0"));
        assertNull(session.find("-2147483649 0"));

        assertEquals(new Point(25.0, 35.0), session.find("  CENTRAL bank "));
        assertEquals(new Point(15.0, 25.0), session.find("market"));
        assertEquals(new Point(45.0, 12.0), session.find("main m"));
        assertEquals(new Point(6.0, 7.0), session.find("safe"));
        assertEquals(new Point(0.0, 5.0), session.find("oak avenue"));
        assertEquals(new Point(-10.0, -5.0), session.find("pine"));

        assertNull(session.find("missing"));
        assertNull(session.find("   "));
        assertNull(session.find(null));
    }

    @Test
    void previewDiscoveryHidesPlacesAndRoutesUntilRead() {
        MapSession session = new MapSession(PreviewScene.create(), new PreviewDiscovery());

        assertTrue(session.known(session.player()));
        assertFalse(session.known(new Point(10924.0, 9830.0)));
        assertFalse(session.known(new Point(10837.5, 9830.5)));
        assertFalse(session.known(new Point(10352.0, 10264.0)));
        assertTrue(session.known(new Point(10832.0, 9776.0)));

        assertNull(session.find("Gas Station"));
        assertNull(session.find("gas"));
        assertNull(session.find("School"));
        assertNull(session.find("Warehouse"));
        assertNull(session.find("ware"));
        assertEquals(new Point(10742.5, 9834.0), session.find("Clinic"));

        assertFalse(session.navigate(new Point(10924.0, 9830.0)));
        assertTrue(session.route().isEmpty());
        assertFalse(session.navigate(new Point(10352.0, 10264.0)));
        assertTrue(session.route().isEmpty());
    }

    @Test
    void readingTownRevealsOnlyTownAndCentersCamerasWithoutZoomLoss() {
        MapSession session = new MapSession(PreviewScene.create(), new PreviewDiscovery());
        MapCamera main = session.camera(false);
        MapCamera mini = session.camera(true);
        main.setScale(2.4);
        mini.setScale(0.35);
        main.setAngle(0.4);
        mini.setAngle(-0.3);
        main.center(10000.0, 9000.0);
        mini.center(12000.0, 10000.0);

        assertFalse(session.mapRead(false));
        assertFalse(session.mapRead(true));

        session.readMap(false);

        assertTrue(session.mapRead(false));
        assertFalse(session.mapRead(true));
        assertTrue(session.known(new Point(10924.0, 9830.0)));
        assertTrue(session.known(new Point(10837.5, 9830.5)));
        assertTrue(session.known(new Point(10832.0, 9776.0)));
        assertFalse(session.known(new Point(10352.0, 10264.0)));
        assertEquals(new Point(10924.0, 9830.0), session.find("Gas Station"));
        assertEquals(new Point(10924.0, 9830.0), session.find("gas"));
        assertEquals(new Point(10837.5, 9830.5), session.find("School"));
        assertNull(session.find("Warehouse"));
        assertNull(session.find("ware"));

        assertTrue(session.navigate(new Point(10924.0, 9830.0)));
        assertFalse(session.route().isEmpty());
        assertEquals(new Point(10924.0, 9830.0),
                session.route().get(session.route().size() - 1));

        assertEquals(10912.0, main.x(), 1e-9);
        assertEquals(9840.0, main.y(), 1e-9);
        assertEquals(10912.0, mini.x(), 1e-9);
        assertEquals(9840.0, mini.y(), 1e-9);
        assertEquals(2.4, main.scale(), 1e-9);
        assertEquals(0.35, mini.scale(), 1e-9);
        assertEquals(0.4, main.angle(), 1e-9);
        assertEquals(-0.3, mini.angle(), 1e-9);
    }

    @Test
    void readingStashRevealsOnlyStashAndCentersBothCameras() {
        MapSession session = new MapSession(PreviewScene.create(), new PreviewDiscovery());
        MapCamera main = session.camera(false);
        MapCamera mini = session.camera(true);
        main.setScale(3.1);
        mini.setScale(0.45);

        assertFalse(session.mapRead(true));
        session.readMap(true);

        assertTrue(session.mapRead(true));
        assertFalse(session.mapRead(false));
        assertTrue(session.known(new Point(10352.0, 10264.0)));
        assertEquals(new Point(10352.0, 10264.0), session.find("Warehouse"));
        assertEquals(new Point(10352.0, 10264.0), session.find("ware"));
        assertFalse(session.known(new Point(10924.0, 9830.0)));
        assertNull(session.find("Gas Station"));
        assertNull(session.find("School"));

        assertTrue(session.navigate(new Point(10352.0, 10264.0)));
        assertFalse(session.route().isEmpty());

        assertEquals(10368.0, main.x(), 1e-9);
        assertEquals(10256.0, main.y(), 1e-9);
        assertEquals(10368.0, mini.x(), 1e-9);
        assertEquals(10256.0, mini.y(), 1e-9);
        assertEquals(3.1, main.scale(), 1e-9);
        assertEquals(0.45, mini.scale(), 1e-9);
    }

    @Test
    void bandsTrackDiscoveryAndOmitVisitedCorner() {
        MapSession session = new MapSession(PreviewScene.create(), new PreviewDiscovery());
        List<Band> initial = session.bands();

        assertSame(initial, session.bands());
        assertThrows(UnsupportedOperationException.class, () -> initial.add(initial.get(0)));
        assertFalse(initial.isEmpty());
        for (Band band : initial) {
            assertFalse(band.known());
        }
        assertNull(bandContaining(initial, 10832.0, 9776.0));
        assertBandState(initial, 10924.0, 9830.0, false);
        assertBandState(initial, 10837.5, 9830.5, false);
        assertBandState(initial, 10352.0, 10264.0, false);

        session.readMap(false);
        List<Band> townRead = session.bands();

        assertNotSame(initial, townRead);
        assertSame(townRead, session.bands());
        assertNull(bandContaining(townRead, 10832.0, 9776.0));
        assertBandState(townRead, 10924.0, 9830.0, true);
        assertBandState(townRead, 10837.5, 9830.5, true);
        assertBandState(townRead, 10352.0, 10264.0, false);

        session.readMap(false);
        assertSame(townRead, session.bands());

        session.readMap(true);
        List<Band> bothRead = session.bands();

        assertNotSame(townRead, bothRead);
        assertSame(bothRead, session.bands());
        assertNull(bandContaining(bothRead, 10832.0, 9776.0));
        assertBandState(bothRead, 10924.0, 9830.0, true);
        assertBandState(bothRead, 10837.5, 9830.5, true);
        assertBandState(bothRead, 10352.0, 10264.0, true);
    }

    @Test
    void newPreviewSessionStartsUnread() {
        MapSession first = new MapSession(PreviewScene.create(), new PreviewDiscovery());
        first.readMap(false);
        first.readMap(true);
        assertTrue(first.mapRead(false));
        assertTrue(first.mapRead(true));

        MapSession fresh = new MapSession(PreviewScene.create(), new PreviewDiscovery());

        assertFalse(fresh.mapRead(false));
        assertFalse(fresh.mapRead(true));
        for (Band band : fresh.bands()) {
            assertFalse(band.known());
        }
        assertFalse(fresh.known(new Point(10924.0, 9830.0)));
        assertFalse(fresh.known(new Point(10352.0, 10264.0)));
        assertNull(fresh.find("Gas Station"));
        assertNull(fresh.find("Warehouse"));
        assertEquals(10600.0, fresh.camera(false).x(), 1e-9);
        assertEquals(9800.0, fresh.camera(false).y(), 1e-9);
        assertEquals(10600.0, fresh.camera(true).x(), 1e-9);
        assertEquals(9800.0, fresh.camera(true).y(), 1e-9);
    }

    @Test
    void sessionWithoutDiscoveryHasNoBandsAndIgnoresPreviewReads() {
        MapSession session = new MapSession(PreviewScene.create());

        assertTrue(session.bands().isEmpty());
        assertFalse(session.mapRead(false));
        assertFalse(session.mapRead(true));
        assertTrue(session.known(new Point(10924.0, 9830.0)));

        session.readMap(false);

        assertTrue(session.bands().isEmpty());
        assertEquals(10600.0, session.camera(false).x(), 1e-9);
        assertEquals(9800.0, session.camera(false).y(), 1e-9);
    }

    @Test
    void liveSearchAndRouteReactToFogChanges() {
        Point start = new Point(0.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Main", true, List.of(
                        new Point(0.0, 50.0), new Point(100.0, 50.0),
                        new Point(200.0, 50.0), new Point(300.0, 50.0)))),
                List.of(
                        new Place("Alpha", Kind.SHOP, new Point(100.0, 50.0)),
                        new Place("Beta", Kind.CIVIC, new Point(200.0, 50.0))),
                start);
        WorldFog fogWithBetaHidden = liveFog(6, 1);
        WorldFog fogAllKnown = liveFog();
        MapSession session = new MapSession(scene);

        session.updateWorld(scene, fogWithBetaHidden, start, false);

        assertSame(fogWithBetaHidden, session.worldFog());
        assertSame(fogWithBetaHidden.bands(), session.bands());
        assertEquals(new Point(100.0, 50.0), session.find("Alpha"));
        assertNull(session.find("Beta"));
        assertNull(session.find("bet"));
        assertTrue(session.navigate(new Point(100.0, 50.0)));
        assertFalse(session.route().isEmpty());

        Point moved = new Point(20.0, 50.0);
        session.updateWorld(scene, fogAllKnown, moved, false);

        assertSame(fogAllKnown, session.worldFog());
        assertSame(fogAllKnown.bands(), session.bands());
        assertTrue(session.bands().stream().allMatch(Band::known));
        assertEquals(moved, session.player());
        assertEquals(moved, session.route().get(0));
        assertEquals(new Point(200.0, 50.0), session.find("Beta"));
        assertEquals(new Point(200.0, 50.0), session.find("bet"));
        assertTrue(session.navigate(new Point(200.0, 50.0)));
        assertFalse(session.route().isEmpty());

        session.updateWorld(scene, fogWithBetaHidden, moved, false);

        assertNull(session.find("Beta"));
        assertNull(session.find("bet"));
        assertTrue(session.route().isEmpty());
        assertEquals(new Point(100.0, 50.0), session.find("Alpha"));
    }

    @Test
    void routeFromGrassUsesThePavedLinkEvenWhenTheStreetLinesAreMissing() {
        Point start = new Point(10592, 10276);
        Point target = new Point(10624, 10253);
        MapScene scene = new MapScene(List.of(
                pavement(10606, 10245, 10612, 10290),
                pavement(10612, 10266, 10624, 10269),
                pavement(10622, 10245, 10626, 10290),
                new Area(Kind.HOUSE, pavement(10614, 10249, 10621, 10260).points())),
                List.of(), List.of(), List.of(new Person("Local", start, 0, true)));
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, liveFogRegion(40, 39, 42, 41), start, false);
        assertTrue(session.navigate(target));
        assertEquals(start, session.route().getFirst());
        assertEquals(target, session.route().getLast());
        assertTrue(session.route().stream().anyMatch(p -> p.x() >= 10622 && p.y() >= 10266 && p.y() < 10269));
    }

    @Test
    void terrainRouteCanCrossExploredForestAndPrefersAFasterPavedDetour() {
        Point start = new Point(15, 50);
        Point target = new Point(175, 50);
        Area forest = new Area(Kind.FOREST, pavement(-100, -100, 300, 300).points());
        MapScene woods = new MapScene(List.of(forest), List.of(), List.of(),
                List.of(new Person("Local", start, 0, true)));
        MapSession session = new MapSession(woods);
        session.updateWorld(woods, liveFog(), start, false);
        assertTrue(session.navigate(target));
        assertEquals(List.of(start, target), session.route());
        MapScene detour = new MapScene(List.of(forest, pavement(12, 65, 180, 71)),
                List.of(), List.of(), woods.people());
        session.updateWorld(detour, liveFog(), start, false);
        assertTrue(session.route().stream().anyMatch(point -> point.y() >= 65 && point.y() < 71));
        assertEquals(target, session.route().getLast());
    }

    @Test
    void longForestRouteKeepsTheExactDestinationAcrossExplorationBlocks() {
        Point start = new Point(10.3, 54.2);
        Point end = new Point(1241.8, 77.3);
        Area forest = new Area(Kind.FOREST, pavement(0, 0, 1300, 130).points());
        MapScene woods = new MapScene(List.of(forest), List.of(), List.of(), List.of());
        List<Point> route = LocalRoute.find(woods, liveFogRegion(0, 0, 5, 1), start, end);
        assertEquals(start, route.getFirst());
        assertEquals(end, route.getLast());
        WorldFog strip = WorldFog.capture(0, 0, 5, 1, (x, y) -> false, (x, y) -> x != 656);
        assertTrue(LocalRoute.find(woods, strip, start, end).isEmpty());
    }

    @Test
    void localRoutingCannotCutAcrossAnUnexploredStripOrWater() {
        Point start = new Point(10, 50);
        Point end = new Point(110, 50);
        Area ground = pavement(0, 40, 120, 60);
        MapScene land = new MapScene(List.of(ground), List.of(), List.of(), List.of());
        WorldFog strip = WorldFog.capture(0, 0, 0, 0, (x, y) -> false, (x, y) -> x != 48);
        assertTrue(LocalRoute.find(land, strip, start, end).isEmpty());
        Area river = new Area(Kind.WATER, pavement(40, 0, 50, 150).points());
        MapScene flooded = new MapScene(List.of(ground, river), List.of(), List.of(), List.of());
        assertTrue(LocalRoute.find(flooded, liveFog(), start, end).isEmpty());
    }

    private static Area pavement(double left, double top, double right, double bottom) {
        return new Area(Kind.ROAD, List.of(new Point(left, top), new Point(right, top),
                new Point(right, bottom), new Point(left, bottom)));
    }

    @Test
    void liveRouteCanLeaveAnIsolatedDrivewayForAConnectedStreet() {
        Point start = new Point(50, 50);
        Point target = new Point(650, 50);
        Point junction = new Point(50, 70);
        MapScene scene = liveScene(List.of(
                new Road("Driveway", false, List.of(start, new Point(60, 50))),
                new Road("Through road", true, List.of(junction, new Point(650, 70), target))),
                List.of(), start);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, liveFogRegion(0, 0, 3, 1), start, false);
        assertTrue(session.navigate(target));
        assertEquals(junction, session.route().get(1));
        assertEquals(target, session.route().getLast());

        session.updateWorld(scene, liveFogRegion(0, 0, 3, 1, 10, 2), start, false);
        assertTrue(session.route().isEmpty());
    }

    @Test
    void liveRouteCannotCrossHiddenIntermediateRoadBlock() {
        Point start = new Point(50.0, 50.0);
        Point target = new Point(250.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Cross", true, List.of(
                        new Point(50.0, 50.0), new Point(100.0, 50.0),
                        new Point(150.0, 50.0), new Point(200.0, 50.0),
                        new Point(250.0, 50.0)))),
                List.of(),
                start);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, liveFog(4, 1), start, false);

        assertTrue(session.known(target));
        assertFalse(session.known(new Point(150.0, 50.0)));
        assertFalse(session.navigate(target));
        assertTrue(session.route().isEmpty());

        session.updateWorld(scene, liveFog(), start, false);

        assertTrue(session.navigate(target));
        assertFalse(session.route().isEmpty());
    }

    @Test
    void liveRoutesRejectLongOrFoggyConnectors() {
        WorldFog allKnown = liveFog();
        MapScene farScene = liveScene(
                List.of(new Road("Far", true, List.of(
                        new Point(200.0, 50.0), new Point(300.0, 50.0)))),
                List.of(),
                new Point(50.0, 50.0));
        MapSession farSession = new MapSession(farScene);
        farSession.updateWorld(farScene, allKnown, new Point(50.0, 50.0), false);

        assertFalse(farSession.navigate(new Point(250.0, 50.0)));
        assertTrue(farSession.route().isEmpty());

        farSession.updateWorld(farScene, allKnown, new Point(250.0, 50.0), false);

        assertFalse(farSession.navigate(new Point(50.0, 50.0)));
        assertTrue(farSession.route().isEmpty());

        Point start = new Point(40.0, 50.0);
        MapScene nearScene = liveScene(
                List.of(new Road("Near", true, List.of(
                        new Point(120.0, 50.0), new Point(200.0, 50.0)))),
                List.of(),
                start);
        MapSession nearSession = new MapSession(nearScene);
        nearSession.updateWorld(nearScene, liveFog(2, 1), start, false);

        assertTrue(nearSession.known(start));
        assertTrue(nearSession.known(new Point(120.0, 50.0)));
        assertFalse(nearSession.known(new Point(80.0, 50.0)));
        assertFalse(nearSession.navigate(new Point(200.0, 50.0)));
        assertTrue(nearSession.route().isEmpty());
    }

    @Test
    void liveWorldPreservesSettingsPinsAndFollowsOnlyMiniCamera() {
        Point start = new Point(0.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Main", true, List.of(
                        new Point(0.0, 50.0), new Point(100.0, 50.0)))),
                List.of(),
                start);
        WorldFog fog = liveFog();
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, fog, start, false);
        session.cycleTheme();
        session.toggle(Layer.ROADS);
        Pin pin = session.addPin("Camp", new Point(60.0, 60.0));
        assertTrue(session.navigate(new Point(100.0, 50.0)));

        MapCamera main = session.camera(false);
        MapCamera mini = session.camera(true);
        main.center(10.0, 20.0);
        main.setAngle(0.4);
        main.setScale(2.2);
        mini.center(30.0, 40.0);
        mini.setAngle(-0.3);
        mini.setScale(0.8);

        Point moved = new Point(20.0, 50.0);
        session.updateWorld(scene, fog, moved, true);

        assertSame(scene, session.scene());
        assertSame(fog, session.worldFog());
        assertEquals(moved, session.player());
        assertEquals(Theme.MODERN, session.theme());
        assertFalse(session.visible(Layer.ROADS));
        assertTrue(session.pins().contains(pin));
        assertEquals(new Point(60.0, 60.0), session.find("camp"));
        assertEquals(10.0, main.x(), 1e-9);
        assertEquals(20.0, main.y(), 1e-9);
        assertEquals(0.4, main.angle(), 1e-9);
        assertEquals(2.2, main.scale(), 1e-9);
        assertEquals(20.0, mini.x(), 1e-9);
        assertEquals(50.0, mini.y(), 1e-9);
        assertEquals(-0.3, mini.angle(), 1e-9);
        assertEquals(0.8, mini.scale(), 1e-9);
        assertEquals(moved, session.route().get(0));

        session.updateWorld(scene, fog, new Point(30.0, 50.0), false);
        assertEquals(20.0, mini.x(), 1e-9);
        assertEquals(50.0, mini.y(), 1e-9);

        MapScene replacement = liveScene(List.of(), List.of(), new Point(30.0, 50.0));
        WorldFog replacementFog = liveFog();
        session.updateWorld(replacement, replacementFog, new Point(30.0, 50.0), false);

        assertSame(replacement, session.scene());
        assertSame(replacementFog, session.worldFog());
        assertEquals(Theme.MODERN, session.theme());
        assertTrue(session.pins().contains(pin));
        assertTrue(session.route().isEmpty());
    }

    @Test
    void liveRouteSurvivesSnapshotResizeWhenEndpointOutside() {
        Point start = new Point(300.0, 300.0);
        Point target = new Point(2800.0, 300.0);
        MapScene scene = liveScene(
                List.of(new Road("Long Road", true, List.of(start, target))),
                List.of(),
                start);
        WorldFog full = liveFogRegion(0, 0, 12, 12);
        WorldFog mini = liveFogRegion(0, 0, 4, 4);
        WorldFog aroundTarget = liveFogRegion(6, 0, 12, 4);
        MapSession session = new MapSession(scene);

        session.updateWorld(scene, full, start, false);
        assertTrue(session.navigate(target));
        List<Point> calculated = List.copyOf(session.route());
        assertFalse(calculated.isEmpty());

        session.updateWorld(scene, mini, start, false);
        assertEquals(calculated, session.route());

        session.updateWorld(scene, full, start, false);
        List<Point> returned = List.copyOf(session.route());
        assertFalse(returned.isEmpty());

        session.updateWorld(scene, aroundTarget, start, false);
        assertEquals(returned, session.route());
    }

    @Test
    void liveRouteHidesWhenSnapshotBlockBecomesUnknown() {
        Point start = new Point(300.0, 300.0);
        Point target = new Point(2800.0, 300.0);
        MapScene scene = liveScene(
                List.of(new Road("Long Road", true, List.of(start, target))),
                List.of(),
                start);
        WorldFog full = liveFogRegion(0, 0, 12, 12);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, full, start, false);
        assertTrue(session.navigate(target));
        assertFalse(session.route().isEmpty());

        session.updateWorld(scene, liveFogRegion(1, 0, 9, 4, 40, 9), start, false);
        assertTrue(session.route().isEmpty());

        session.updateWorld(scene, liveFogRegion(0, 0, 4, 4), start, false);
        assertTrue(session.route().isEmpty());

        session.updateWorld(scene, full, start, false);
        assertFalse(session.route().isEmpty());
        assertEquals(target, session.route().get(session.route().size() - 1));
    }

    @Test
    void liveRouteRecalculatesWhenPlayerEntersCurrentSnapshot() {
        Point start = new Point(1530.0, 300.0);
        Point target = new Point(2800.0, 300.0);
        MapScene scene = liveScene(
                List.of(new Road("Edge Road", true, List.of(start, target))),
                List.of(),
                start);
        WorldFog full = liveFogRegion(0, 0, 12, 12);
        WorldFog cut = liveFogRegion(6, 0, 12, 4);
        MapSession session = new MapSession(scene);

        session.updateWorld(scene, full, start, false);
        assertTrue(session.navigate(target));
        assertFalse(session.route().isEmpty());

        session.updateWorld(scene, cut, start, false);
        assertFalse(session.route().isEmpty());
        assertEquals(start, session.route().get(0));

        Point entered = new Point(1538.0, 300.0);
        session.updateWorld(scene, cut, entered, false);

        assertFalse(session.route().isEmpty());
        assertEquals(entered, session.route().get(0));
    }

    @Test
    void liveClearRouteCancelsDeferredRoute() {
        Point start = new Point(300.0, 300.0);
        Point target = new Point(2800.0, 300.0);
        MapScene scene = liveScene(
                List.of(new Road("Long Road", true, List.of(start, target))),
                List.of(),
                start);
        WorldFog full = liveFogRegion(0, 0, 12, 12);
        WorldFog mini = liveFogRegion(0, 0, 4, 4);
        MapSession session = new MapSession(scene);

        session.updateWorld(scene, full, start, false);
        assertTrue(session.navigate(target));
        session.updateWorld(scene, mini, start, false);
        assertFalse(session.route().isEmpty());

        session.clearRoute();
        assertTrue(session.route().isEmpty());

        session.updateWorld(scene, full, start, false);
        assertTrue(session.route().isEmpty());
        session.updateWorld(scene, full, new Point(320.0, 300.0), true);
        assertTrue(session.route().isEmpty());
    }

    @Test
    void liveSegmentDetectsNarrowHiddenCorner() {
        Point from = new Point(29.0, 34.0);
        Point to = new Point(34.0, 31.0);
        MapScene scene = liveScene(
                List.of(new Road("Corner", false, List.of(from, to))),
                List.of(),
                from);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, liveFog(1, 1), from, false);

        assertTrue(session.known(from));
        assertTrue(session.known(to));
        assertFalse(session.known(new Point(48.0, 48.0)));
        assertFalse(session.navigate(to));
        assertTrue(session.route().isEmpty());
    }

    @Test
    void liveRoadSearchFindsVisibleFragmentOfHiddenMiddleStreet() {
        Point start = new Point(0.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Long Street", true, List.of(
                        new Point(0.0, 50.0), new Point(100.0, 50.0),
                        new Point(200.0, 50.0), new Point(300.0, 50.0)))),
                List.of(),
                start);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, liveFog(6, 1), start, false);

        Point found = session.find("Long Street");
        assertNotNull(found);
        assertTrue(session.known(found));
        assertFalse(new Point(200.0, 50.0).equals(found));
        assertEquals(found, session.find("long"));
    }

    @Test
    void profileRoundTripCachesAndRestoresSessionState() {
        MapScene scene = PreviewScene.create();
        MapSession session = new MapSession(scene);
        MapContext context = MapContext.preview(scene.people());
        session.updateContext(context);
        session.shiftFloor(3);
        session.cycleTheme();
        session.toggle(Layer.ROADS);

        Pin manual = session.addPin("Base", new Point(100.0, 200.0), Category.HOME);
        assertNotNull(manual);
        assertEquals(Category.HOME, manual.category());
        assertEquals(Category.GENERAL, new Pin("Legacy", new Point(1.0, 1.0)).category());
        session.cycleCategory(manual);
        assertEquals(Category.SUPPLIES, session.pins().get(0).category());
        session.cycleCategory(session.pins().get(0));
        session.cycleCategory(session.pins().get(0));
        session.cycleCategory(session.pins().get(0));
        assertEquals(Category.HOME, session.pins().get(0).category());

        session.automatic(Category.DEATH, new Point(300.0, 400.0));
        Pin death = session.pins().stream()
                .filter(pin -> pin.category() == Category.DEATH)
                .findFirst().orElseThrow();
        session.cycleCategory(death);
        assertEquals(Category.DEATH, session.pins().stream()
                .filter(pin -> pin.category() == Category.DEATH)
                .findFirst().orElseThrow().category());
        session.automatic(Category.DEATH, new Point(500.0, 600.0));
        session.automatic(Category.PARKING, new Point(700.0, 800.0));
        List<Pin> pinned = List.copyOf(session.pins());
        assertEquals(3, pinned.size());
        long deathCount = pinned.stream().filter(pin -> pin.category() == Category.DEATH).count();
        assertEquals(1L, deathCount);
        assertEquals("Last death", pinned.stream()
                .filter(pin -> pin.category() == Category.DEATH)
                .findFirst().orElseThrow().name());

        session.journal().sample(new Point(10.0, 10.0));
        session.journal().sample(new Point(50.0, 10.0));
        MiniLayout.State layout = new MiniLayout(false).state();
        MapProfile profile = session.profile(layout);
        assertSame(profile, session.profile(layout));
        assertSame(layout, profile.layout());
        assertEquals(Theme.MODERN, profile.theme());
        assertFalse(profile.layers().contains(Layer.ROADS));
        assertEquals(pinned, profile.pins());
        assertEquals(session.journal().state(), profile.journal());

        session.cycleTheme();
        session.toggle(Layer.ROADS);
        session.addPin("Extra", new Point(1.0, 1.0), Category.DANGER);
        session.journal().clearTrail();
        assertNotSame(profile, session.profile(layout));

        int floorBeforeRestore = session.floor();
        session.restore(profile);
        assertEquals(Theme.MODERN, session.theme());
        assertFalse(session.visible(Layer.ROADS));
        assertEquals(pinned, session.pins());
        assertEquals(profile.journal(), session.journal().state());
        assertFalse(session.automaticFloor());
        assertEquals(floorBeforeRestore, session.floor());
        assertSame(context, session.detailsContext());
        assertEquals(profile, session.profile(layout));
    }

    @Test
    void pinLimitsKeepProfileValid() {
        MapScene scene = new MapScene(
                List.of(),
                List.of(),
                List.of(),
                List.of(new Person("Local", new Point(0.0, 0.0), 0.0, true)));
        MapSession session = new MapSession(scene);
        List<Pin> manual = new ArrayList<>();
        for (int index = 0; index < 4094; index++) {
            manual.add(new Pin("P" + index, new Point(index, 0.0), Category.GENERAL));
        }
        session.restorePins(manual);
        session.automatic(Category.DEATH, new Point(1.0, 1.0));
        session.automatic(Category.PARKING, new Point(2.0, 2.0));
        assertEquals(4096, session.pins().size());

        assertNull(session.addPin("Overflow", new Point(3.0, 3.0)));
        assertEquals(4096, session.pins().size());

        session.automatic(Category.DEATH, new Point(4.0, 4.0));
        assertEquals(4096, session.pins().size());
        assertEquals(new Point(4.0, 4.0), session.pins().stream()
                .filter(pin -> pin.category() == Category.DEATH)
                .findFirst().orElseThrow().point());
        MapProfile profile = session.profile(new MiniLayout(false).state());
        assertEquals(4096, profile.pins().size());
    }

    @Test
    void addingAPinRevealsSavedPinsAndPersistsTheNewLayerState() {
        MapSession session = new MapSession(PreviewScene.create());
        MiniLayout.State layout = new MiniLayout(false).state();
        session.addPin("Home", session.player());
        session.toggle(MapSession.Layer.PINS);
        MapSession reopened = new MapSession(PreviewScene.create());
        reopened.restore(MapProfile.decode(session.profile(layout).encode()));
        assertFalse(reopened.visible(MapSession.Layer.PINS));
        reopened.addPin("Supplies", new Point(10535, 9730));
        MapProfile saved = MapProfile.decode(reopened.profile(layout).encode());
        assertTrue(saved.layers().contains(MapSession.Layer.PINS));
        assertEquals(2, saved.pins().size());
        assertEquals("Home", saved.pins().getFirst().name());
        assertEquals("Supplies", saved.pins().getLast().name());
    }

    @Test
    void clearingDrawingsPersistsAcrossProfileReloadsAndKeepsPins() {
        MapSession session = createSession();
        MiniLayout.State layout = new MiniLayout(false).state();
        Point origin = new Point(10.0, 10.0);
        session.addPin("Home", origin);
        session.selectTool(MapJournal.Tool.DRAW);
        session.journal().begin(origin);
        session.journal().extend(new Point(12.0, 10.0), 1.0);
        session.selectTool(MapJournal.Tool.PAN);
        MapSession reopened = createSession();
        reopened.restore(MapProfile.decode(session.profile(layout).encode()));
        assertEquals(1, reopened.profile(layout).journal().strokes().size());

        reopened.journal().clearStrokes();
        MapSession next = createSession();
        next.restore(MapProfile.decode(reopened.profile(layout).encode()));
        assertTrue(next.journal().strokes().isEmpty());
        assertEquals(session.pins(), next.pins());
        assertEquals(MapJournal.Tool.PAN, next.journal().tool());
    }

    @Test
    void drawingToolsRevealHiddenInkAndHidingTheLayerStopsDrawing() {
        MapSession session = new MapSession(PreviewScene.create());
        session.toggle(MapSession.Layer.DRAWINGS);
        session.selectTool(MapJournal.Tool.DRAW);
        assertTrue(session.visible(MapSession.Layer.DRAWINGS));
        MapJournal journal = session.journal();
        journal.begin(new Point(10, 10));
        journal.extend(new Point(20, 10), 1);
        session.toggle(MapSession.Layer.DRAWINGS);
        assertEquals(MapJournal.Tool.PAN, journal.tool());
        journal.extend(new Point(30, 10), 1);
        session.selectTool(MapJournal.Tool.RULER);
        assertTrue(session.visible(MapSession.Layer.DRAWINGS));
        assertEquals(2, journal.strokes().getFirst().size());
    }

    @Test
    void hudKeepsTheSameWorldTargetAcrossRecalculationsUntilTheStopIsReached() {
        Point start = new Point(0, 50);
        Point next = new Point(100, 50);
        Point end = new Point(200, 50);
        MapScene scene = liveScene(List.of(new Road("Main", true, List.of(start, next, end))),
                List.of(), start);
        WorldFog fog = liveFog();
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, fog, start, false);
        assertTrue(session.navigate(next));
        assertTrue(session.appendStop(end));
        for (int x = 0; x <= 80; x += 10) {
            session.updateWorld(scene, fog, new Point(x, 50), false);
            assertEquals(next, session.hudTarget(null));
            assertEquals(end, session.hudTarget(end));
        }
        session.updateWorld(scene, fog, next, false);
        assertEquals(end, session.hudTarget(null));
        session.clearRoute();
        assertNull(session.hudTarget(null));
    }

    @Test
    void orderedStopsAppendAdvanceAndGuide() {
        Point start = new Point(0.0, 50.0);
        Point a = new Point(100.0, 50.0);
        Point b = new Point(200.0, 50.0);
        Point c = new Point(300.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Main", true, List.of(
                        start, a, b, c, new Point(400.0, 50.0)))),
                List.of(),
                start);
        WorldFog fog = liveFog();
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, fog, start, false);

        assertTrue(session.appendStop(a));
        assertEquals(List.of(a), session.stops());
        session.clearRoute();
        assertTrue(session.navigate(a));
        assertTrue(session.appendStop(b));
        assertEquals(List.of(a, b), session.stops());
        assertEquals(b, session.route().get(session.route().size() - 1));
        assertEquals(200.0, session.remaining(), 1e-6);
        Point guide = session.guidance();
        assertNotNull(guide);
        assertEquals(8.0, guide.x(), 1e-6);
        assertEquals(50.0, guide.y(), 1e-6);

        List<Point> stopsBefore = List.copyOf(session.stops());
        List<Point> routeBefore = List.copyOf(session.route());
        assertFalse(session.appendStop(null));
        assertFalse(session.appendStop(new Point(1000.0, 50.0)));
        assertEquals(stopsBefore, session.stops());
        assertEquals(routeBefore, session.route());

        MapSession advancing = new MapSession(scene);
        advancing.updateWorld(scene, fog, start, false);
        assertTrue(advancing.navigate(a));
        assertTrue(advancing.appendStop(b));
        assertTrue(advancing.appendStop(c));
        assertEquals(List.of(a, b, c), advancing.stops());

        advancing.updateWorld(scene, fog, new Point(98.0, 51.0), false);
        assertEquals(List.of(b, c), advancing.stops());
        assertFalse(advancing.route().isEmpty());
        assertEquals(c, advancing.route().get(advancing.route().size() - 1));

        advancing.updateWorld(scene, fog, new Point(199.0, 50.5), false);
        assertEquals(List.of(c), advancing.stops());
        assertFalse(advancing.route().isEmpty());

        assertEquals(c, advancing.updateWorld(scene, fog, new Point(299.0, 50.5), false));
        assertTrue(advancing.stops().isEmpty());
        assertTrue(advancing.route().isEmpty());
        assertNull(advancing.guidance());
        assertEquals(0.0, advancing.remaining(), 1e-9);

        session.clearRoute();
        assertTrue(session.navigate(a));
        for (int index = 1; index < 16; index++) {
            assertTrue(session.appendStop(new Point(210.0 + index * 10.0, 50.0)));
        }
        assertEquals(16, session.stops().size());
        List<Point> fullStops = List.copyOf(session.stops());
        assertFalse(session.appendStop(new Point(380.0, 50.0)));
        assertEquals(fullStops, session.stops());
    }

    @Test
    void orderedStopsSurvivePartialSnapshotAndDda() {
        Point start = new Point(300.0, 300.0);
        Point first = new Point(1000.0, 300.0);
        Point second = new Point(2000.0, 300.0);
        Point last = new Point(2800.0, 300.0);
        MapScene scene = liveScene(
                List.of(new Road("Long Road", true, List.of(start, last))),
                List.of(),
                start);
        WorldFog full = liveFogRegion(0, 0, 12, 12);
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, full, start, false);
        assertTrue(session.navigate(first));
        assertTrue(session.appendStop(second));
        assertTrue(session.appendStop(last));
        List<Point> stops = List.copyOf(session.stops());
        assertEquals(List.of(first, second, last), stops);
        assertFalse(session.route().isEmpty());

        Point moved = new Point(1600.0, 300.0);
        session.updateWorld(scene, liveFogRegion(6, 0, 12, 4), moved, false);
        assertEquals(stops, session.stops());
        assertFalse(session.route().isEmpty());
        Point guide = session.guidance();
        assertNotNull(guide);
        assertTrue(guide.x() > 1500.0);
        assertTrue(session.remaining() > 0.0);

        session.updateWorld(scene, liveFogRegion(1, 0, 9, 4, 40, 9), moved, false);
        assertEquals(stops, session.stops());
        assertTrue(session.route().isEmpty());

        session.updateWorld(scene, full, moved, false);
        assertEquals(stops, session.stops());
        assertFalse(session.route().isEmpty());
        assertEquals(last, session.route().get(session.route().size() - 1));
    }

    @Test
    void contextFloorNotesAndPreviewSimulationWork() {
        MapScene scene = PreviewScene.create();
        MapSession session = new MapSession(scene, new PreviewDiscovery());
        assertEquals(MapContext.empty(), session.detailsContext());
        assertTrue(session.automaticFloor());

        MapContext preview = MapContext.preview(scene.people());
        session.updateContext(preview);
        assertSame(preview, session.detailsContext());
        int playerFloor = preview.details().floor();
        assertEquals(playerFloor, session.floor());
        session.shiftFloor(2);
        assertEquals(playerFloor + 2, session.floor());
        assertFalse(session.automaticFloor());
        session.shiftFloor(100);
        assertEquals(31, session.floor());
        session.shiftFloor(-100);
        assertEquals(-32, session.floor());
        session.followFloor();
        assertTrue(session.automaticFloor());
        assertEquals(playerFloor, session.floor());

        assertEquals(new Point(10410.0, 9885.0), session.find("Demo town"));
        assertEquals(new Point(10700.0, 9750.0), session.find("Demo shared"));
        MapContext withHidden = new MapContext(preview.details(),
                List.of(
                        new MapNote("Hidden City", new Point(10924.0, 9830.0), true, false),
                        new MapNote("Visible City", new Point(10600.0, 9800.0), true, false)),
                preview.pings(), preview.permissions(), preview.factionPing(), preview.housePing(),
                preview.factionNotes(), preview.houseNotes(), preview.people());
        session.updateContext(withHidden);
        assertNull(session.find("Hidden City"));
        assertNull(session.find("Hidden"));
        assertEquals(new Point(10600.0, 9800.0), session.find("Visible"));

        long before = System.nanoTime();
        session.simulate(new MapContext.Request(
                MapContext.Action.PING_FACTION, new Point(10600.0, 9800.0), ""));
        long after = System.nanoTime();
        List<MapPing> pings = session.detailsContext().pings();
        assertEquals(1, pings.size());
        assertEquals("You", pings.get(0).author());
        assertEquals(new Point(10600.0, 9800.0), pings.get(0).point());
        assertTrue(pings.get(0).expiresAt() >= before + 15_000_000_000L);
        assertTrue(pings.get(0).expiresAt() <= after + 15_000_000_000L);

        MapContext current = session.detailsContext();
        MapContext expired = new MapContext(current.details(), current.notes(),
                List.of(new MapPing("Old", new Point(1.0, 1.0), System.nanoTime() - 1L)),
                current.permissions(), current.factionPing(), current.housePing(),
                current.factionNotes(), current.houseNotes(), current.people());
        session.updateContext(expired);
        session.simulate(new MapContext.Request(
                MapContext.Action.PING_HOUSE, new Point(10610.0, 9800.0), ""));
        assertEquals(1, session.detailsContext().pings().size());
        assertEquals("You", session.detailsContext().pings().get(0).author());

        for (int index = 0; index < 10; index++) {
            session.simulate(new MapContext.Request(
                    MapContext.Action.PING_FACTION, new Point(10600.0 + index, 9800.0), ""));
        }
        assertEquals(8, session.detailsContext().pings().size());
        assertEquals(new Point(10609.0, 9800.0), session.detailsContext().pings().get(7).point());

        String shared = "Shared cache";
        session.simulate(new MapContext.Request(
                MapContext.Action.SHARE_FACTION, new Point(10605.0, 9805.0), shared));
        assertTrue(session.detailsContext().notes().stream().anyMatch(note ->
                shared.equals(note.name())
                        && new Point(10605.0, 9805.0).equals(note.point())
                        && !note.town() && note.shared()));
        assertEquals(new Point(10605.0, 9805.0), session.find(shared));

        MapContext noOpBefore = session.detailsContext();
        session.simulate(new MapContext.Request(
                MapContext.Action.TELEPORT, new Point(1.0, 1.0), ""));
        assertSame(noOpBefore, session.detailsContext());
    }

    @Test
    void sameKnowledgeFogRefreshesSnapshotWithoutDroppingRoute() {
        Point start = new Point(0.0, 50.0);
        Point target = new Point(100.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Main", true, List.of(start, target))),
                List.of(),
                start);
        WorldFog known = WorldFog.capture(0, 0, 1, 1, (x, y) -> false, (x, y) -> true);
        WorldFog visited = WorldFog.capture(0, 0, 1, 1, (x, y) -> true, (x, y) -> false);
        assertTrue(known.sameKnowledge(visited));
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, known, start, false);
        assertTrue(session.navigate(target));
        List<Point> route = List.copyOf(session.route());
        assertFalse(route.isEmpty());
        assertFalse(session.bands().isEmpty());

        session.updateWorld(scene, visited, start, false);

        assertSame(visited, session.worldFog());
        assertTrue(session.bands().isEmpty());
        assertEquals(route, session.route());
        assertEquals(List.of(target), session.stops());
    }

    @Test
    void routeCachesUpdateAndPreserveOldSnapshot() {
        Point start = new Point(0.0, 50.0);
        Point first = new Point(100.0, 50.0);
        Point second = new Point(200.0, 50.0);
        MapScene scene = liveScene(
                List.of(new Road("Main", true, List.of(
                        start, first, second, new Point(300.0, 50.0)))),
                List.of(),
                start);
        WorldFog fog = liveFog();
        MapSession session = new MapSession(scene);
        session.updateWorld(scene, fog, start, false);
        assertTrue(session.navigate(first));
        List<Point> liveRoute = session.route();
        List<Point> firstSnapshot = session.routeSnapshot();
        assertSame(firstSnapshot, session.routeSnapshot());
        assertThrows(UnsupportedOperationException.class, () -> firstSnapshot.clear());
        assertEquals(100.0, session.routeDistance(), 1e-6);
        assertEquals(100.0, session.remaining(), 1e-6);
        Point firstGuide = session.guidance();
        assertNotNull(firstGuide);
        assertEquals(8.0, firstGuide.x(), 1e-6);

        Point moved = new Point(5.0, 50.0);
        session.updateWorld(scene, fog, moved, false);
        assertSame(firstSnapshot, session.routeSnapshot());
        assertEquals(100.0, session.routeDistance(), 1e-6);
        assertEquals(95.0, session.remaining(), 1e-6);
        Point movedGuide = session.guidance();
        assertNotNull(movedGuide);
        assertEquals(13.0, movedGuide.x(), 1e-6);

        assertTrue(session.appendStop(second));
        assertSame(liveRoute, session.route());
        assertEquals(second, liveRoute.getLast());
        assertNotSame(firstSnapshot, session.routeSnapshot());
        assertEquals(first, firstSnapshot.getLast());
        assertEquals(second, session.routeSnapshot().getLast());
        assertEquals(200.0, session.routeDistance(), 1e-6);
        List<Point> secondSnapshot = session.routeSnapshot();

        session.clearRoute();
        assertTrue(session.route().isEmpty());
        assertTrue(session.routeSnapshot().isEmpty());
        assertEquals(0.0, session.routeDistance(), 1e-9);
        assertNull(session.guidance());
        assertEquals(0.0, session.remaining(), 1e-9);
        assertEquals(second, secondSnapshot.getLast());
    }

    @Test
    void searchAcceptsBothCoordinateLabelsDisplayedByTheMap() {
        MapSession session = new MapSession(PreviewScene.create());
        Point location = new Point(-12.0, 340.0);
        assertEquals(location, session.find("X -12   Y 340"));
        assertEquals(location, session.find("X -12, Y 340"));
        assertNull(session.find("X -12, Y NaN"));
    }

    @Test
    void appendingTheCurrentDestinationDoesNotAddAnOffRoadRoundTrip() {
        Point start = new Point(0.0, 50.0);
        Point end = new Point(100.0, 50.0);
        Point target = new Point(100.0, 60.0);
        MapSession session = new MapSession(liveScene(
                List.of(new Road("Main", true, List.of(start, end))), List.of(), start));
        assertTrue(session.navigate(target));
        assertFalse(session.appendStop(target));
        assertEquals(List.of(target), session.stops());
        assertEquals(110.0, session.routeDistance(), 1e-6);
    }

    @Test
    void movingOnADetourKeepsGuidanceWhenTheMinimapOnlyLoadsItsEnds() {
        Point start = new Point(100.0, 700.0);
        Point target = new Point(900.0, 700.0);
        MapScene full = liveScene(List.of(new Road("Bypass", true, List.of(
                start, new Point(100.0, 350.0), new Point(900.0, 350.0), target))), List.of(), start);
        MapScene mini = liveScene(List.of(
                new Road("West", false, List.of(start, new Point(100.0, 512.0))),
                new Road("East", false, List.of(target, new Point(900.0, 512.0)))), List.of(), start);
        MapSession session = new MapSession(full);
        session.updateWorld(full, liveFogRegion(0, 0, 3, 3), start, true);
        assertTrue(session.navigate(target));
        WorldFog partial = liveFogRegion(0, 2, 3, 3);
        session.updateWorld(mini, partial, start, true);
        Point moved = new Point(100.0, 680.0);
        session.updateWorld(mini, partial, moved, true);
        assertEquals(List.of(target), session.stops());
        assertEquals(1480.0, session.remaining(), 1e-6);
        assertEquals(672.0, session.guidance().y(), 1e-6);

        session.updateWorld(mini, liveFogRegion(0, 2, 3, 3, 3, 18), moved, true);
        assertTrue(session.route().isEmpty());
    }

    @Test
    void panningPreservesPShapedRouteUntilFogHidesIt() {
        Point start = new Point(100.0, 700.0);
        Point target = new Point(900.0, 700.0);
        MapScene fullScene = liveScene(
                List.of(
                        new Road("West", false, List.of(start, new Point(100.0, 350.0))),
                        new Road("Top", false, List.of(
                                new Point(100.0, 350.0), new Point(900.0, 350.0))),
                        new Road("East", false, List.of(new Point(900.0, 350.0), target))),
                List.of(),
                start);
        MapScene narrowScene = liveScene(
                List.of(
                        new Road("West Cut", false, List.of(start, new Point(100.0, 512.0))),
                        new Road("East Cut", false, List.of(target, new Point(900.0, 512.0)))),
                List.of(),
                start);
        WorldFog full = liveFogRegion(0, 0, 3, 3);
        WorldFog narrow = liveFogRegion(0, 2, 3, 3);
        MapSession session = new MapSession(fullScene);
        session.updateWorld(fullScene, full, start, false);
        assertTrue(session.navigate(target));
        List<Point> route = List.copyOf(session.route());
        assertFalse(route.isEmpty());
        assertEquals(List.of(target), session.stops());
        double distance = session.routeDistance();
        assertEquals(1500.0, distance, 1e-6);

        session.updateWorld(narrowScene, narrow, start, false);
        assertEquals(route, session.route());
        assertEquals(List.of(target), session.stops());
        assertEquals(distance, session.routeDistance(), 1e-6);

        session.updateWorld(narrowScene, liveFogRegion(0, 1, 3, 3, 3, 18), start, false);
        assertTrue(session.route().isEmpty());

        MapSession navigator = new MapSession(fullScene);
        navigator.updateWorld(fullScene, full, start, false);
        assertTrue(navigator.navigate(target));
        navigator.updateWorld(narrowScene, narrow, start, false);
        assertFalse(navigator.navigate(target));
        assertTrue(navigator.route().isEmpty());
    }

    private static MapScene liveScene(List<Road> roads, List<Place> places, Point player) {
        return new MapScene(
                List.of(),
                roads,
                places,
                List.of(new Person("Local", player, 0.0, true)));
    }

    private static WorldFog liveFogRegion(int minCellX, int minCellY, int maxCellX, int maxCellY,
            int... hiddenBlocks) {
        return WorldFog.capture(minCellX, minCellY, maxCellX, maxCellY, (x, y) -> false, (x, y) -> {
            for (int index = 0; index < hiddenBlocks.length; index += 2) {
                int sampleX = hiddenBlocks[index] * 32 + 16;
                int sampleY = hiddenBlocks[index + 1] * 32 + 16;
                if (x == sampleX && y == sampleY) {
                    return false;
                }
            }
            return true;
        });
    }

    private static WorldFog liveFog(int... hiddenBlocks) {
        return WorldFog.capture(0, 0, 1, 1, (x, y) -> false, (x, y) -> {
            for (int index = 0; index < hiddenBlocks.length; index += 2) {
                int sampleX = hiddenBlocks[index] * 32 + 16;
                int sampleY = hiddenBlocks[index + 1] * 32 + 16;
                if (x == sampleX && y == sampleY) {
                    return false;
                }
            }
            return true;
        });
    }

    private static Band bandContaining(List<Band> bands, double x, double y) {
        for (Band band : bands) {
            if (x >= band.x() && x < band.x() + band.width()
                    && y >= band.y() && y < band.y() + band.height()) {
                return band;
            }
        }
        return null;
    }

    private static void assertBandState(List<Band> bands, double x, double y, boolean known) {
        Band band = bandContaining(bands, x, y);
        assertNotNull(band);
        assertEquals(known, band.known());
    }

    private static MapSession createSession() {
        return createSession(true);
    }

    private static MapSession createSearchSession() {
        return createSession(false);
    }

    private static MapSession createSession(boolean includeFog) {
        List<Area> areas = new ArrayList<>();
        areas.add(new Area(Kind.WATER, List.of(
                new Point(-30.0, -30.0),
                new Point(-20.0, -30.0),
                new Point(-20.0, -20.0))));
        if (includeFog) {
            areas.add(new Area(Kind.FOG, List.of(
                    new Point(10.0, 10.0),
                    new Point(50.0, 10.0),
                    new Point(50.0, 30.0),
                    new Point(30.0, 30.0),
                    new Point(30.0, 50.0),
                    new Point(10.0, 50.0))));
        }
        List<Road> roads = new ArrayList<>();
        roads.add(new Road("Route Road", true, List.of(
                new Point(0.0, 0.0), new Point(10.0, 0.0))));
        roads.add(new Road("Oak Avenue", true, List.of(
                new Point(0.0, 0.0), new Point(0.0, 5.0), new Point(0.0, 10.0))));
        roads.add(new Road("Pine Road", false, List.of(
                new Point(-10.0, -10.0), new Point(-10.0, -5.0), new Point(-10.0, 0.0))));
        if (includeFog) {
            roads.add(new Road("Fog Lane", false, List.of(
                    new Point(15.0, 15.0), new Point(20.0, 15.0), new Point(25.0, 15.0))));
        }
        List<Place> places = List.of(
                new Place("Main Market", Kind.SHOP, new Point(45.0, 12.0)),
                new Place("Market", Kind.SHOP, new Point(15.0, 25.0)),
                new Place("Central Bank", Kind.CIVIC, new Point(25.0, 35.0)),
                new Place("Oak Avenue Cafe", Kind.SHOP, new Point(8.0, 8.0)));
        List<Person> people = List.of(
                new Person("Other Survivor", new Point(100.0, 100.0), 0.0, false),
                new Person("Local Player", new Point(0.0, 0.0), 0.0, true));
        return new MapSession(new MapScene(areas, roads, places, people));
    }
}
