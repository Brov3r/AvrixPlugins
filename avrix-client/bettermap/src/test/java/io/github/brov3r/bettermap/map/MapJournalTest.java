package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapJournalTest {
    @Test
    void stateCachesUntilRealChangeAndIsDeeplyImmutable() {
        MapJournal journal = new MapJournal();
        MapJournal.State initial = journal.state();
        assertSame(initial, journal.state());
        assertTrue(initial.strokes().isEmpty());
        assertTrue(initial.trail().isEmpty());
        assertEquals(0.0, initial.distance(), 0.0);
        assertFalse(initial.heat());
        assertTrue(initial.tracking());

        journal.begin(new Point(Double.NaN, 1.0));
        journal.extend(new Point(0.0, 0.0), 1.0);
        journal.measure(new Point(0.0, 0.0));
        journal.clearTrail();
        assertSame(initial, journal.state());

        List<Point> sourceStroke = new ArrayList<>(List.of(new Point(1.0, 2.0)));
        List<List<Point>> sourceStrokes = new ArrayList<>();
        sourceStrokes.add(sourceStroke);
        List<Point> sourceTrail = new ArrayList<>(List.of(new Point(3.0, 4.0)));
        MapJournal.State built = new MapJournal.State(sourceStrokes, sourceTrail, 5.0, true, false);
        sourceStroke.add(new Point(9.0, 9.0));
        sourceStrokes.clear();
        sourceTrail.add(new Point(9.0, 9.0));
        assertEquals(1, built.strokes().size());
        assertEquals(1, built.strokes().get(0).size());
        assertEquals(1, built.trail().size());
        assertThrows(UnsupportedOperationException.class, () -> built.strokes().add(List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> built.strokes().get(0).add(new Point(0.0, 0.0)));
        assertThrows(UnsupportedOperationException.class,
                () -> built.trail().add(new Point(0.0, 0.0)));
    }

    @Test
    void freehandStrokesFilterPointsIncludeActiveStrokeAndEndOnToolSwitch() {
        MapJournal journal = new MapJournal();
        assertEquals(MapJournal.Tool.PAN, journal.tool());
        journal.tool(MapJournal.Tool.DRAW);
        assertEquals(MapJournal.Tool.DRAW, journal.tool());

        journal.begin(new Point(0.0, 0.0));
        journal.extend(new Point(0.0, 0.0), 1.0);
        journal.extend(new Point(Double.NaN, 1.0), 0.0);
        journal.extend(new Point(0.5, 0.0), 1.0);
        journal.extend(new Point(1.0, 0.0), 1.0);
        assertEquals(1, journal.strokes().size());
        assertEquals(2, journal.strokes().get(0).size());
        assertThrows(UnsupportedOperationException.class, () -> journal.strokes().add(List.of()));

        journal.extend(new Point(2.0, 0.0), 0.5);
        journal.end();
        journal.extend(new Point(3.0, 0.0), 0.5);
        assertEquals(3, journal.strokes().get(0).size());

        journal.begin(new Point(10.0, 10.0));
        assertEquals(2, journal.strokes().size());
        assertEquals(1, journal.strokes().get(1).size());
        journal.tool(MapJournal.Tool.PAN);
        journal.extend(new Point(11.0, 10.0), 0.5);
        assertEquals(1, journal.strokes().get(1).size());

        int count = journal.strokes().size();
        journal.begin(null);
        journal.begin(new Point(Double.POSITIVE_INFINITY, 0.0));
        assertEquals(count, journal.strokes().size());
    }

    @Test
    void clearingInkEndsTheActiveStrokeAndKeepsMeasurementsAndTravelHistory() {
        MapJournal journal = new MapJournal();
        Point start = new Point(0.0, 0.0);
        Point end = new Point(3.0, 4.0);
        journal.sample(start);
        journal.sample(end);
        journal.measure(start);
        journal.measure(end);
        journal.tool(MapJournal.Tool.DRAW);
        journal.begin(start);
        journal.extend(end, 1.0);
        journal.end();
        journal.begin(end);
        MapJournal.State before = journal.state();

        journal.clearStrokes();
        journal.extend(new Point(8.0, 4.0), 1.0);
        assertTrue(journal.strokes().isEmpty());
        assertEquals(2, before.strokes().size());
        assertEquals(List.of(start, end), journal.ruler());
        assertEquals(before.trail(), journal.trail());
        assertEquals(5.0, journal.distance(), 1e-9);

        MapJournal.State cleared = journal.state();
        journal.clearStrokes();
        assertSame(cleared, journal.state());
        journal.begin(start);
        assertEquals(List.of(List.of(start)), journal.strokes());
    }

    @Test
    void strokesAndStrokePointsAreBoundedOnOverflow() {
        MapJournal journal = new MapJournal();
        for (int i = 0; i < 130; i++) {
            journal.begin(new Point(i, 0.0));
            journal.end();
        }
        assertEquals(128, journal.strokes().size());
        assertEquals(new Point(2.0, 0.0), journal.strokes().get(0).get(0));
        assertEquals(new Point(129.0, 0.0), journal.strokes().get(127).get(0));

        journal.begin(new Point(1000.0, 0.0));
        for (int i = 1; i <= 300; i++) {
            journal.extend(new Point(1000.0 + i, 0.0), 0.5);
        }
        List<Point> longest = journal.strokes().get(journal.strokes().size() - 1);
        assertEquals(256, longest.size());
        assertEquals(new Point(1000.0, 0.0), longest.get(0));
        assertEquals(new Point(1255.0, 0.0), longest.get(255));
    }

    @Test
    void rulerMeasuresDistancesAndUndoFollowsCurrentTool() {
        MapJournal journal = new MapJournal();
        assertTrue(journal.ruler().isEmpty());
        assertEquals(0.0, journal.measured(), 0.0);
        MapJournal.State beforeRuler = journal.state();
        journal.measure(new Point(0.0, 0.0));
        journal.measure(new Point(0.0, 0.0));
        journal.measure(new Point(Double.NaN, 0.0));
        journal.measure(new Point(3.0, 4.0));
        assertEquals(2, journal.ruler().size());
        assertEquals(5.0, journal.measured(), 1e-9);
        assertSame(beforeRuler, journal.state());
        journal.measure(new Point(3.0, 8.0));
        assertEquals(9.0, journal.measured(), 1e-9);
        assertThrows(UnsupportedOperationException.class,
                () -> journal.ruler().add(new Point(0.0, 0.0)));

        journal.tool(MapJournal.Tool.DRAW);
        journal.begin(new Point(50.0, 0.0));
        journal.extend(new Point(55.0, 0.0), 1.0);
        journal.end();
        journal.begin(new Point(60.0, 0.0));
        journal.end();
        assertEquals(2, journal.strokes().size());

        journal.tool(MapJournal.Tool.RULER);
        journal.undo();
        assertEquals(2, journal.ruler().size());
        assertEquals(2, journal.strokes().size());

        journal.tool(MapJournal.Tool.DRAW);
        journal.undo();
        assertEquals(1, journal.strokes().size());
        assertEquals(2, journal.strokes().get(0).size());
        journal.undo();
        assertTrue(journal.strokes().isEmpty());
        journal.undo();
        assertTrue(journal.strokes().isEmpty());

        journal.begin(new Point(70.0, 0.0));
        journal.extend(new Point(75.0, 0.0), 1.0);
        journal.undo();
        assertTrue(journal.strokes().isEmpty());
        journal.extend(new Point(80.0, 0.0), 1.0);
        assertTrue(journal.strokes().isEmpty());

        journal.clearRuler();
        assertTrue(journal.ruler().isEmpty());
        assertEquals(0.0, journal.measured(), 0.0);
        for (int i = 0; i < 40; i++) {
            journal.measure(new Point(i * 10.0, 0.0));
        }
        assertEquals(32, journal.ruler().size());
        assertEquals(310.0, journal.measured(), 1e-9);
    }

    @Test
    void samplingFiltersTeleportsRestoresAndClearsHistory() {
        MapJournal journal = new MapJournal();
        assertTrue(journal.tracking());
        journal.sample(new Point(0.0, 0.0));
        journal.sample(new Point(2.0, 0.0));
        journal.sample(new Point(Double.NaN, 0.0));
        assertEquals(1, journal.trail().size());
        assertEquals(0.0, journal.distance(), 0.0);
        journal.sample(new Point(3.0, 0.0));
        assertEquals(2, journal.trail().size());
        assertEquals(3.0, journal.distance(), 1e-9);
        journal.sample(new Point(100.0, 0.0));
        assertEquals(3, journal.trail().size());
        assertEquals(3.0, journal.distance(), 1e-9);
        journal.sample(new Point(104.0, 0.0));
        assertEquals(4, journal.trail().size());
        assertEquals(7.0, journal.distance(), 1e-9);

        journal.toggleTracking();
        assertFalse(journal.tracking());
        journal.sample(new Point(110.0, 0.0));
        assertEquals(4, journal.trail().size());
        assertEquals(7.0, journal.distance(), 1e-9);
        journal.toggleTracking();
        assertTrue(journal.tracking());

        MapJournal.State saved = journal.state();
        journal.sample(new Point(108.0, 0.0));
        assertEquals(5, journal.trail().size());
        assertEquals(7.0, journal.distance(), 1e-9);
        journal.sample(new Point(112.0, 0.0));
        assertEquals(11.0, journal.distance(), 1e-9);
        journal.restore(saved);
        assertEquals(7.0, journal.distance(), 1e-9);
        assertEquals(saved, journal.state());
        assertEquals(4, journal.trail().size());
        journal.sample(new Point(108.0, 0.0));
        assertEquals(5, journal.trail().size());
        assertEquals(7.0, journal.distance(), 1e-9);
        journal.sample(new Point(112.0, 0.0));
        assertEquals(11.0, journal.distance(), 1e-9);

        journal.clearTrail();
        assertTrue(journal.trail().isEmpty());
        assertEquals(0.0, journal.distance(), 0.0);
        journal.sample(new Point(0.0, 0.0));
        assertEquals(1, journal.trail().size());
        assertEquals(0.0, journal.distance(), 0.0);
        journal.sample(new Point(5.0, 0.0));
        assertEquals(5.0, journal.distance(), 1e-9);
    }

    @Test
    void trailKeepsNewestPointsInFifoOrder() {
        MapJournal journal = new MapJournal();
        for (int i = 0; i < 2048; i++) {
            journal.sample(new Point(i * 3.0, 0.0));
        }
        assertEquals(2048, journal.trail().size());
        assertEquals(new Point(0.0, 0.0), journal.trail().get(0));
        assertEquals(2047 * 3.0, journal.distance(), 1e-6);

        journal.sample(new Point(2048 * 3.0, 0.0));
        assertEquals(2048, journal.trail().size());
        assertEquals(new Point(3.0, 0.0), journal.trail().get(0));
        assertEquals(new Point(2048 * 3.0, 0.0), journal.trail().get(2047));
        assertEquals(2048 * 3.0, journal.distance(), 1e-6);
    }

    @Test
    void heatmapAggregatesBlocksCentersAndCachesUntilTrailChange() {
        MapJournal journal = new MapJournal();
        assertFalse(journal.heat());
        Map<Point, Integer> empty = journal.heatmap();
        assertTrue(empty.isEmpty());
        assertSame(empty, journal.heatmap());
        journal.toggleHeat();
        assertTrue(journal.heat());
        assertSame(empty, journal.heatmap());

        journal.sample(new Point(0.0, 0.0));
        journal.sample(new Point(31.0, 31.0));
        journal.sample(new Point(-1.0, -1.0));
        journal.sample(new Point(-32.0, -32.0));
        journal.sample(new Point(-36.0, -36.0));
        Map<Point, Integer> map = journal.heatmap();
        assertEquals(2, map.get(new Point(16.0, 16.0)).intValue());
        assertEquals(2, map.get(new Point(-16.0, -16.0)).intValue());
        assertEquals(1, map.get(new Point(-48.0, -48.0)).intValue());
        assertEquals(3, map.size());
        assertSame(map, journal.heatmap());
        assertThrows(UnsupportedOperationException.class,
                () -> map.put(new Point(0.0, 0.0), 1));
        journal.sample(new Point(-36.0, -35.0));
        assertSame(map, journal.heatmap());
        journal.clearTrail();
        assertTrue(journal.heatmap().isEmpty());
    }

    @Test
    void restoreRecoversFlagsStrokesAndHistoryWithoutSharingState() {
        MapJournal journal = new MapJournal();
        journal.tool(MapJournal.Tool.DRAW);
        journal.begin(new Point(0.0, 0.0));
        journal.extend(new Point(2.0, 0.0), 1.0);
        journal.end();
        journal.sample(new Point(10.0, 10.0));
        journal.sample(new Point(20.0, 10.0));
        journal.toggleHeat();
        journal.toggleTracking();
        assertTrue(journal.heat());
        assertFalse(journal.tracking());
        MapJournal.State snapshot = journal.state();
        assertEquals(1, snapshot.strokes().size());
        assertEquals(2, snapshot.trail().size());
        assertEquals(10.0, snapshot.distance(), 1e-9);
        assertTrue(snapshot.heat());
        assertFalse(snapshot.tracking());

        journal.begin(new Point(100.0, 100.0));
        journal.end();
        journal.toggleTracking();
        journal.sample(new Point(30.0, 10.0));
        journal.toggleHeat();
        assertFalse(journal.heat());
        assertEquals(2, journal.strokes().size());
        assertEquals(3, journal.trail().size());

        journal.restore(snapshot);
        assertEquals(snapshot, journal.state());
        assertTrue(journal.heat());
        assertFalse(journal.tracking());
        assertEquals(1, journal.strokes().size());
        assertEquals(2, journal.trail().size());
        assertEquals(10.0, journal.distance(), 1e-9);
        journal.extend(new Point(4.0, 0.0), 1.0);
        assertEquals(2, journal.strokes().get(0).size());
        journal.toggleHeat();
        assertTrue(snapshot.heat());
        assertThrows(IllegalArgumentException.class, () -> journal.restore(null));
    }
}
