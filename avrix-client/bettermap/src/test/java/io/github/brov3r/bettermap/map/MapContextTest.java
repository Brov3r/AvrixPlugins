package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapContext}.
 */
class MapContextTest {
    @Test
    void nearestUsesScreenScaleForHitRadius() {
        MapScene.Person remote = new MapScene.Person("Remote", new MapScene.Point(110.0, 100.0), 0.0, false);
        MapContext context = contextWithPeople(List.of(remote));
        MapScene.Point click = new MapScene.Point(100.0, 100.0);

        assertEquals(remote, context.nearest(click, 1.0));
        assertNull(context.nearest(click, 2.0));
    }

    @Test
    void nearestSkipsLocalPerson() {
        MapScene.Person local = new MapScene.Person("Local", new MapScene.Point(100.0, 100.0), 0.0, true);
        MapScene.Person remote = new MapScene.Person("Remote", new MapScene.Point(108.0, 100.0), 0.0, false);
        MapScene.Point click = new MapScene.Point(100.0, 100.0);

        MapContext withRemote = contextWithPeople(List.of(local, remote));
        assertEquals(remote, withRemote.nearest(click, 1.0));

        MapContext localOnly = contextWithPeople(List.of(local));
        assertNull(localOnly.nearest(click, 1.0));
    }

    @Test
    void limitedContextAllowsOnlyPermittedActionsComparedWithPreview() {
        MapContext preview = MapContext.preview(List.of());
        MapContext limited = new MapContext(MapDetails.preview(), List.of(), List.of(),
                new MapCommand(true, false, false, false), false, false, false, false, List.of());

        for (MapContext.Action action : MapContext.Action.values()) {
            assertTrue(preview.allowed(action));
        }
        assertTrue(limited.allowed(MapContext.Action.TELEPORT));
        assertFalse(limited.allowed(MapContext.Action.TO_PLAYER));
        assertFalse(limited.allowed(MapContext.Action.BRING));
        assertFalse(limited.allowed(MapContext.Action.ZONES));
        assertFalse(limited.allowed(MapContext.Action.PING_FACTION));
        assertFalse(limited.allowed(MapContext.Action.PING_HOUSE));
        assertFalse(limited.allowed(MapContext.Action.SHARE_FACTION));
        assertFalse(limited.allowed(MapContext.Action.SHARE_HOUSE));
    }

    private static MapContext contextWithPeople(List<MapScene.Person> people) {
        return new MapContext(MapDetails.preview(), List.of(), List.of(), MapCommand.none(),
                false, false, false, false, people);
    }
}
