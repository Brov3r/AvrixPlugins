package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapContext.Action;
import io.github.brov3r.bettermap.map.MapScene.Point;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapRevealTest {
    @Test
    void revealPermissionIsIndependentOfTeleportAndZonePermissions() {
        MapContext onlyReveal = context(new MapCommand(false, false, false, false, true));
        MapContext otherActions = context(new MapCommand(true, true, true, true));
        for (Action action : List.of(Action.REVEAL_MAP, Action.REVEAL_AREA, Action.RESTORE_FOG)) {
            assertTrue(onlyReveal.allowed(action));
            assertFalse(otherActions.allowed(action));
        }
        assertFalse(onlyReveal.allowed(Action.TELEPORT));
        assertFalse(onlyReveal.allowed(Action.ZONES));
        assertSame(MapReveal.ALL, MapReveal.ALL.authorized(onlyReveal.permissions()));
        assertSame(MapReveal.NONE, MapReveal.ALL.authorized(otherActions.permissions()));
    }

    @Test
    void localRevealUsesACircleAndPreservesExplorationOutsideIt() {
        MapReveal local = new MapReveal(false, new Point(-16, 16));
        WorldFog.Probe visited = local.overlay((x, y) -> y == 400);
        assertTrue(visited.test(-16, 16));
        assertTrue(visited.test(240, 16));
        assertFalse(visited.test(240, 48));
        assertFalse(visited.test(-208, 208));
        assertTrue(visited.test(800, 400));
    }

    @Test
    void restoringFogUsesTheCurrentDiscoveryStateEvenAfterAnOverviewReveal() {
        WorldFog.Probe visited = (x, y) -> x < 32;
        WorldFog.Probe known = (x, y) -> y < 32;
        WorldFog original = WorldFog.captureOverview(0, 0, 1, 1, visited, known, null);
        WorldFog open = WorldFog.captureOverview(0, 0, 1, 1, MapReveal.ALL.overlay(visited), known, original);
        assertTrue(open.bands().isEmpty());
        assertFalse(original.known(400, 400));
        WorldFog restored = WorldFog.captureOverview(0, 0, 1, 1,
                MapReveal.NONE.overlay((x, y) -> x < 64), known, open);
        assertEquals(0, restored.opacity(1, 3));
        assertEquals(128, restored.opacity(3, 0));
        assertFalse(restored.known(400, 400));
    }

    private static MapContext context(MapCommand commands) {
        return new MapContext(MapDetails.empty(), List.of(), List.of(), commands,
                false, false, false, false, List.of());
    }
}
