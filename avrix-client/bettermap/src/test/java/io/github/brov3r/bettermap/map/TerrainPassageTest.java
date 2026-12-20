package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Point;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainPassageTest {
    @Test
    void narrowCrossingRemainsReachableOnALargeDiagonalRoute() {
        Point start = new Point(50, 50);
        Point end = new Point(350, 350);
        MapScene scene = new MapScene(List.of(
                rectangle(Kind.FOREST, 0, 0, 400, 400),
                rectangle(Kind.WATER, 190, 0, 200, 150),
                rectangle(Kind.WATER, 190, 152, 200, 400)), List.of(), List.of(), List.of());
        WorldFog fog = WorldFog.capture(0, 0, 1, 1, (x, y) -> true, (x, y) -> false);
        List<Point> route = LocalRoute.find(scene, fog, start, end);
        assertEquals(start, route.getFirst());
        assertEquals(end, route.getLast());
        assertTrue(route.stream().anyMatch(point -> point.y() >= 150 && point.y() < 152));
    }

    private static Area rectangle(Kind kind, int left, int top, int right, int bottom) {
        return new Area(kind, List.of(new Point(left, top), new Point(right, top),
                new Point(right, bottom), new Point(left, bottom)));
    }
}
