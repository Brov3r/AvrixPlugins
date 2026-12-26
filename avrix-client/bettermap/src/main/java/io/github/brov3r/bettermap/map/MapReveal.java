package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;

/**
 * Temporary administrator visibility applied only to BetterMap's sampled fog.
 */
record MapReveal(boolean all, Point center) {
    static final int RADIUS = 256;
    static final MapReveal NONE = new MapReveal(false, null);
    static final MapReveal ALL = new MapReveal(true, null);

    WorldFog.Probe overlay(WorldFog.Probe visited) {
        if (all) {
            return (x, y) -> true;
        }
        if (center == null) {
            return visited;
        }
        return (x, y) -> {
            double dx = x - center.x();
            double dy = y - center.y();
            return dx * dx + dy * dy <= RADIUS * RADIUS || visited.test(x, y);
        };
    }

    MapReveal authorized(MapCommand permissions) {
        return permissions.reveal() ? this : NONE;
    }
}
