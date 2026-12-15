package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.PreviewDiscovery.Band;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link WorldFog}.
 */
class WorldFogTest {
    @Test
    void captureSamplesBlockCentersAndKnownOnlyItemReadUpdatesSnapshot() {
        FakeWorld world = new FakeWorld(-1, -1, 0, 0);
        world.setVisited(-8, -8);
        world.setKnown(0, 0);
        WorldFog before = world.capture();

        assertTrue(world.centersOnly);
        assertTrue(before.known(new Point(-240.0, -240.0)));
        assertTrue(before.known(new Point(16.0, 16.0)));
        Point revealedPoint = new Point(-240.0, 16.0);
        assertFalse(before.known(revealedPoint));

        world.setKnown(-8, 0);
        WorldFog after = world.capture();

        assertTrue(after.known(revealedPoint));
        assertTrue(after.known(new Point(-240.0, -240.0)));
        assertFalse(before.known(revealedPoint));
        assertFalse(after.known(new Point(80.0, 16.0)));
        assertFalse(before.sameAs(after));
    }

    @Test
    void bandsMergeRunsByRowSkipVisitedAndDenyPointsOutsideRegion() {
        FakeWorld world = new FakeWorld(0, 0, 0, 0);
        for (int blockY = 1; blockY < 8; blockY++) {
            for (int blockX = 0; blockX < 8; blockX++) {
                world.setVisited(blockX, blockY);
            }
        }
        world.setKnown(2, 0);
        world.setKnown(3, 0);
        world.setVisited(4, 0);
        world.setKnown(4, 0);
        world.setKnown(5, 0);
        WorldFog fog = world.capture();

        assertEquals(0, fog.left());
        assertEquals(0, fog.top());
        assertEquals(256, fog.right());
        assertEquals(256, fog.bottom());
        List<Band> bands = fog.bands();
        assertEquals(List.of(
                new Band(0, 0, 64, 32, false),
                new Band(64, 0, 64, 32, true),
                new Band(160, 0, 32, 32, true),
                new Band(192, 0, 64, 32, false)
        ), bands);
        assertSame(bands, fog.bands());
        assertThrows(UnsupportedOperationException.class,
                () -> bands.add(new Band(0, 32, 32, 32, false)));
        assertTrue(fog.known(new Point(144.0, 16.0)));
        assertFalse(fog.known(new Point(-1.0, 16.0)));
        assertFalse(fog.known(new Point(256.0, 16.0)));
        assertFalse(fog.known(new Point(16.0, -1.0)));
        assertFalse(fog.known(new Point(16.0, 256.0)));
    }

    @Test
    void knownUsesFloorForNegativeCoordinatesAndExcludesBounds() {
        FakeWorld world = new FakeWorld(-1, -1, -1, -1);
        world.setKnown(-1, -1);
        world.setVisited(-8, -8);
        WorldFog fog = world.capture();

        assertEquals(-256, fog.left());
        assertEquals(-256, fog.top());
        assertEquals(0, fog.right());
        assertEquals(0, fog.bottom());
        assertTrue(world.centersOnly);
        assertTrue(fog.known(new Point(-1.0, -1.0)));
        assertTrue(fog.known(new Point(-32.0, -1.0)));
        assertFalse(fog.known(new Point(-33.0, -1.0)));
        assertFalse(fog.known(new Point(0.0, -1.0)));
        assertFalse(fog.known(new Point(-1.0, 0.0)));
        assertFalse(fog.known(new Point(-257.0, -16.0)));
        assertFalse(fog.known(new Point(-16.0, -257.0)));
        assertTrue(fog.known(new Point(-256.0, -256.0)));
        assertFalse(fog.known(new Point(Double.NaN, -16.0)));
    }

    @Test
    void laterCaptureReplacesSnapshotAndSameAsComparesBoundsAndStates() {
        FakeWorld world = new FakeWorld(0, 0, 0, 0);
        world.setVisited(0, 0);
        world.setKnown(1, 0);
        WorldFog first = world.capture();
        WorldFog duplicate = world.capture();

        assertTrue(first.sameAs(duplicate));
        assertFalse(first.sameAs(null));

        world.clearKnown();
        world.setKnown(7, 7);
        WorldFog reset = world.capture();

        assertTrue(first.known(new Point(48.0, 16.0)));
        assertFalse(reset.known(new Point(48.0, 16.0)));
        assertTrue(reset.known(new Point(240.0, 240.0)));
        assertTrue(reset.known(new Point(16.0, 16.0)));
        assertFalse(first.sameAs(reset));

        WorldFog leftRegion = WorldFog.capture(0, 0, 0, 0, (x, y) -> true, (x, y) -> false);
        WorldFog rightRegion = WorldFog.capture(1, 0, 1, 0, (x, y) -> true, (x, y) -> false);
        WorldFog rightRegionAgain = WorldFog.capture(1, 0, 1, 0, (x, y) -> true, (x, y) -> false);
        assertFalse(leftRegion.sameAs(rightRegion));
        assertTrue(rightRegion.sameAs(rightRegionAgain));
    }

    @Test
    void captureRejectsEmptyOrOversizedCellBounds() {
        WorldFog.Probe neverVisited = (x, y) -> false;
        WorldFog.Probe neverKnown = (x, y) -> false;

        assertThrows(IllegalArgumentException.class,
                () -> WorldFog.capture(0, 0, 32, 0, neverVisited, neverKnown));
        assertThrows(IllegalArgumentException.class,
                () -> WorldFog.capture(0, 0, 0, 32, neverVisited, neverKnown));
        assertThrows(IllegalArgumentException.class,
                () -> WorldFog.capture(1, 0, 0, 0, neverVisited, neverKnown));
        WorldFog max = WorldFog.capture(0, 0, 31, 31, neverVisited, neverKnown);
        assertEquals(8192, max.right());
        assertEquals(8192, max.bottom());
    }

    @Test
    void intersectsKnownUsesClippedInclusiveBoundsAndSummedAreaTable() {
        FakeWorld world = new FakeWorld(0, 0, 0, 0);
        world.setKnown(4, 4);
        world.setVisited(2, 2);
        WorldFog fog = world.capture();

        assertTrue(fog.intersectsKnown(0.0, 0.0, 256.0, 256.0));
        assertTrue(fog.intersectsKnown(-500.0, -500.0, 1000.0, 1000.0));
        assertFalse(fog.intersectsKnown(-100.0, -100.0, 50.0, 50.0));
        assertTrue(fog.intersectsKnown(128.0, 128.0, 128.0, 128.0));
        assertTrue(fog.intersectsKnown(64.0, 64.0, 64.0, 64.0));
        assertFalse(fog.intersectsKnown(16.0, 16.0, 16.0, 16.0));
        assertFalse(fog.intersectsKnown(240.0, 16.0, 240.0, 16.0));
        assertFalse(fog.intersectsKnown(16.0, 240.0, 16.0, 240.0));
        assertFalse(fog.intersectsKnown(240.0, 240.0, 240.0, 240.0));
        assertTrue(fog.intersectsKnown(16.0, 16.0, 240.0, 240.0));
        assertFalse(fog.intersectsKnown(-100.0, -100.0, -1.0, -1.0));
        assertFalse(fog.intersectsKnown(256.0, 128.0, 256.0, 128.0));
        assertFalse(fog.intersectsKnown(128.0, 256.0, 128.0, 256.0));
        assertFalse(fog.intersectsKnown(159.0, 128.0, 128.0, 160.0));
        assertFalse(fog.intersectsKnown(128.0, 159.0, 160.0, 128.0));
        assertFalse(fog.intersectsKnown(Double.NaN, 0.0, 256.0, 256.0));
        assertFalse(fog.intersectsKnown(0.0, Double.NaN, 256.0, 256.0));
        assertFalse(fog.intersectsKnown(0.0, 0.0, Double.NaN, 256.0));
        assertFalse(fog.intersectsKnown(0.0, 0.0, 256.0, Double.NaN));
    }

    @Test
    void intersectsKnownHandlesNegativeBoundsAndWholeNegativeSnapshot() {
        FakeWorld world = new FakeWorld(-1, -1, -1, -1);
        world.setKnown(-1, -1);
        world.setVisited(-8, -8);
        WorldFog fog = world.capture();

        assertTrue(fog.intersectsKnown(-256.0, -256.0, 0.0, 0.0));
        assertTrue(fog.intersectsKnown(-240.0, -240.0, -240.0, -240.0));
        assertTrue(fog.intersectsKnown(-32.0, -32.0, -32.0, -32.0));
        assertFalse(fog.intersectsKnown(-33.0, -33.0, -33.0, -33.0));
        assertFalse(fog.intersectsKnown(-64.0, -64.0, -33.0, -33.0));
        assertFalse(fog.intersectsKnown(-300.0, -300.0, -257.0, -257.0));
        assertFalse(fog.intersectsKnown(0.0, -16.0, 0.0, -16.0));
        assertFalse(fog.intersectsKnown(-16.0, 0.0, -16.0, 0.0));
        assertFalse(fog.intersectsKnown(0.0, -100.0, 100.0, 100.0));
    }

    @Test
    void recaptureReusesUnchangedSnapshotAndDetectsKnownToVisitedChange() {
        FakeWorld world = new FakeWorld(0, 0, 0, 0);
        for (int blockY = 0; blockY < 8; blockY++) {
            for (int blockX = 0; blockX < 8; blockX++) {
                world.setKnown(blockX, blockY);
            }
        }
        WorldFog first = world.capture();

        assertEquals(List.of(new Band(0, 0, 256, 256, true)), first.bands());
        assertSame(first, world.capture(first));

        world.setVisited(3, 4);
        WorldFog changed = world.capture(first);

        assertNotSame(first, changed);
        assertFalse(first.sameAs(changed));
        assertTrue(changed.known(new Point(3 * 32 + 16.0, 4 * 32 + 16.0)));
        assertFalse(changed.bands().contains(new Band(0, 128, 256, 32, true)));
        assertEquals(List.of(new Band(0, 0, 256, 256, true)), first.bands());
        assertSame(changed, world.capture(changed));

        WorldFog visitedOnly = WorldFog.capture(0, 0, 0, 0, (x, y) -> true, (x, y) -> false);
        assertTrue(visitedOnly.bands().isEmpty());
        assertSame(visitedOnly,
                WorldFog.capture(0, 0, 0, 0, (x, y) -> true, (x, y) -> false, visitedOnly));
    }

    @Test
    void overviewCaptureSupportsNegativeBoundsFarSpotReuseAndMergedBands() {
        FakeWorld world = new FakeWorld(-128, -128, -1, -1);
        world.setVisited(-1024, -1024);
        world.setKnown(-1, -1);
        WorldFog fog = world.captureOverview(null);

        assertEquals(-32768, fog.left());
        assertEquals(-32768, fog.top());
        assertEquals(0, fog.right());
        assertEquals(0, fog.bottom());
        assertTrue(fog.contains(new Point(-32768.0, -32768.0)));
        assertTrue(fog.contains(new Point(-1.0, -1.0)));
        assertTrue(fog.known(new Point(-32752.0, -32752.0)));
        assertTrue(fog.known(new Point(-16.0, -16.0)));
        assertFalse(fog.known(new Point(-32752.0, -16.0)));
        assertFalse(fog.known(new Point(-16.0, -32752.0)));
        assertEquals(List.of(
                new Band(-32736, -32768, 32736, 32, false),
                new Band(-32768, -32736, 32768, 32704, false),
                new Band(-32768, -32, 32736, 32, false),
                new Band(-32, -32, 32, 32, true)
        ), fog.bands());
        assertSame(fog, world.captureOverview(fog));

        world.setKnown(-1024, -1023);
        WorldFog changed = world.captureOverview(fog);

        assertNotSame(fog, changed);
        assertFalse(fog.sameAs(changed));
        assertFalse(fog.known(new Point(-32752.0, -32720.0)));
        assertTrue(changed.known(new Point(-32752.0, -32720.0)));
        assertSame(changed, world.captureOverview(changed));
        assertThrows(IllegalArgumentException.class,
                () -> WorldFog.captureOverview(-129, -128, -1, -1,
                        (x, y) -> false, (x, y) -> false, null));
    }

    @Test
    void preciseCaptureKeepsRowsSeparateForFull32By32Region() {
        FakeWorld world = new FakeWorld(0, 0, 31, 31);
        world.setKnown(100, 100);
        world.setKnown(100, 101);
        world.setKnown(5, 200);
        WorldFog fog = world.capture();

        List<Band> bands = fog.bands();
        assertEquals(262, bands.size());
        assertTrue(bands.stream().allMatch(band -> band.height() == 32));
        assertTrue(bands.contains(new Band(3200, 3200, 32, 32, true)));
        assertTrue(bands.contains(new Band(3200, 3232, 32, 32, true)));
        assertTrue(bands.contains(new Band(160, 6400, 32, 32, true)));
        assertTrue(fog.known(new Point(3216.0, 3216.0)));
        assertTrue(fog.known(new Point(3216.0, 3248.0)));
        assertFalse(fog.known(new Point(3216.0, 3280.0)));
        assertTrue(fog.known(new Point(176.0, 6416.0)));
        assertFalse(fog.known(new Point(176.0, 6448.0)));
        assertFalse(fog.known(new Point(208.0, 6416.0)));
    }

    @Test
    void sameKnowledgeIgnoresKnownToVisitedButDetectsAvailabilityChange() {
        FakeWorld world = new FakeWorld(0, 0, 0, 0);
        world.setKnown(2, 2);
        WorldFog known = world.capture();

        assertTrue(known.sameKnowledge(known));
        assertFalse(known.sameKnowledge(null));

        world.setVisited(2, 2);
        WorldFog visited = world.capture();

        assertFalse(known.sameAs(visited));
        assertTrue(known.sameKnowledge(visited));
        assertTrue(visited.sameKnowledge(known));

        world.setKnown(3, 3);
        WorldFog extended = world.capture();

        assertFalse(known.sameKnowledge(extended));
    }

    @Test
    void sameKnowledgeDetectsShiftedBoundsAndSameTotalAtDifferentPositions() {
        FakeWorld firstWorld = new FakeWorld(0, 0, 0, 0);
        firstWorld.setKnown(2, 2);
        WorldFog first = firstWorld.capture();

        FakeWorld secondWorld = new FakeWorld(0, 0, 0, 0);
        secondWorld.setKnown(5, 5);
        WorldFog second = secondWorld.capture();

        assertFalse(first.sameKnowledge(second));

        WorldFog origin = WorldFog.capture(0, 0, 0, 0,
                (x, y) -> false, (x, y) -> true);
        WorldFog shiftedX = WorldFog.capture(1, 0, 1, 0,
                (x, y) -> false, (x, y) -> true);
        WorldFog shiftedY = WorldFog.capture(0, 1, 0, 1,
                (x, y) -> false, (x, y) -> true);

        assertFalse(origin.sameKnowledge(shiftedX));
        assertFalse(origin.sameKnowledge(shiftedY));
    }

    private static final class FakeWorld {
        private final int minCellX;
        private final int minCellY;
        private final int maxCellX;
        private final int maxCellY;
        private final int minBlockX;
        private final int minBlockY;
        private final int columns;
        private final int rows;
        private final boolean[] visited;
        private final boolean[] known;
        private boolean centersOnly = true;

        private FakeWorld(int minCellX, int minCellY, int maxCellX, int maxCellY) {
            this.minCellX = minCellX;
            this.minCellY = minCellY;
            this.maxCellX = maxCellX;
            this.maxCellY = maxCellY;
            this.minBlockX = minCellX * 8;
            this.minBlockY = minCellY * 8;
            this.columns = (maxCellX - minCellX + 1) * 8;
            this.rows = (maxCellY - minCellY + 1) * 8;
            this.visited = new boolean[columns * rows];
            this.known = new boolean[columns * rows];
        }

        private void setVisited(int blockX, int blockY) {
            visited[index(blockX, blockY)] = true;
        }

        private void setKnown(int blockX, int blockY) {
            known[index(blockX, blockY)] = true;
        }

        private void clearKnown() {
            Arrays.fill(known, false);
        }

        private WorldFog capture() {
            return WorldFog.capture(minCellX, minCellY, maxCellX, maxCellY,
                    this::isVisited, this::isKnown);
        }

        private WorldFog capture(WorldFog previous) {
            return WorldFog.capture(minCellX, minCellY, maxCellX, maxCellY,
                    this::isVisited, this::isKnown, previous);
        }

        private WorldFog captureOverview(WorldFog previous) {
            return WorldFog.captureOverview(minCellX, minCellY, maxCellX, maxCellY,
                    this::isVisited, this::isKnown, previous);
        }

        private boolean isVisited(int x, int y) {
            checkSample(x, y);
            return visited[index(Math.floorDiv(x, 32), Math.floorDiv(y, 32))];
        }

        private boolean isKnown(int x, int y) {
            checkSample(x, y);
            return known[index(Math.floorDiv(x, 32), Math.floorDiv(y, 32))];
        }

        private void checkSample(int x, int y) {
            if (Math.floorMod(x, 32) != 16 || Math.floorMod(y, 32) != 16) {
                centersOnly = false;
            }
        }

        private int index(int blockX, int blockY) {
            return (blockY - minBlockY) * columns + (blockX - minBlockX);
        }
    }
}
