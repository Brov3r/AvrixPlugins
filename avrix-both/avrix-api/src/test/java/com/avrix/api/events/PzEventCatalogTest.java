package com.avrix.api.events;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.MockedStatic;
import zombie.Lua.Event;
import zombie.Lua.LuaEventManager;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/**
 * Verifies catalog refresh against a controlled registry without a running game.
 */
@Isolated
class PzEventCatalogTest {

    @Test
    @DisplayName("Should replace the cached catalog with game event names from the Lua registry")
    void shouldRefreshGameEventCatalogFromLuaRegistry() throws ReflectiveOperationException {
        Field eventNames = PzEventCatalog.class.getDeclaredField("eventNames");
        eventNames.setAccessible(true);
        Object previousSnapshot = eventNames.get(null);
        String gameEventName = "OnTileObjectAdded";

        try (MockedStatic<LuaEventManager> lua = mockStatic(LuaEventManager.class)) {
            // A non-empty cache ensures that reading it cannot stand in for an explicit refresh.
            eventNames.set(null, Set.of("OnTick"));
            lua.when(() -> LuaEventManager.getEvents(any(), any())).thenAnswer(invocation -> {
                Event event = new Event(gameEventName, 0);
                List<Event> events = invocation.getArgument(0);
                Map<String, Event> eventsByName = invocation.getArgument(1);
                events.add(event);
                eventsByName.put(gameEventName, event);
                return null;
            });

            EventManager.refreshGameEvents();

            assertThat(EventManager.getKnownGameEvents()).containsExactly(gameEventName);
            assertThat(EventManager.isGameEvent(gameEventName)).isTrue();
            lua.verify(() -> LuaEventManager.getEvents(any(), any()));
        } finally {
            eventNames.set(null, previousSnapshot);
        }
    }
}
