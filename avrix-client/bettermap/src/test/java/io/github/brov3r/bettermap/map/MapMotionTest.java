package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Person;
import io.github.brov3r.bettermap.map.MapScene.Point;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapMotionTest {
    @Test
    void motionTakesShortTurnAndConvergesAtTheSameRateAcrossFrameRates() {
        Person start = new Person("Me", new Point(10, 10), Math.PI - 0.1, true);
        Person end = new Person("Me", new Point(20, 10), -Math.PI + 0.1, true, 50);
        Person frame = MiniLayout.smooth(start, end, 1.0 / 60);
        assertTrue(frame.point().x() > 10 && frame.point().x() < 20);
        assertTrue(frame.heading() > start.heading() && frame.heading() < Math.PI + 0.1);
        Person twice = MiniLayout.smooth(frame, end, 1.0 / 60);
        Person once = MiniLayout.smooth(start, end, 1.0 / 30);
        assertEquals(once.point().x(), twice.point().x(), 1e-8);
        assertEquals(once.speedKph(), twice.speedKph(), 1e-8);
        Person far = new Person("Me", new Point(1100, 1000), 0, true);
        assertSame(far, MiniLayout.smooth(end, far, 1.0 / 60));
    }

    @Test
    void maskSoftensOnlyInsideExploredLandAndFadesOnlyTheNewlyRevealedArea() {
        WorldFog previous = WorldFog.capture(0, 0, 0, 0, (x, y) -> x < 96, (x, y) -> false);
        WorldFog current = WorldFog.capture(0, 0, 0, 0, (x, y) -> x < 128, (x, y) -> false);
        FogMask before = previous.mask();
        FogMask after = current.mask();
        int block = after.width() / 8;
        int edge = after.width() * after.height() / 2 + block * 4;
        assertEquals(255, after.opacity(edge));
        assertEquals(255, after.opacity(edge + 1));
        assertTrue(after.opacity(edge - 2) > 0 && after.opacity(edge - 2) < 255);
        assertEquals(0, after.opacity(edge - 3));
        assertEquals(255, after.fadeOpacity(edge - 3, before));
        assertEquals(0, after.fadeOpacity(edge, before));
        assertEquals(0, after.fadeOpacity(edge - 3, after));
        WorldFog unchanged = WorldFog.capture(0, 0, 0, 0, (x, y) -> x < 128, (x, y) -> false, current);
        assertSame(after, unchanged.mask());
    }
}
