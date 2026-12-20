package com.avrix.api.events;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import zombie.Lua.LuaEventManager;
import zombie.Lua.LuaManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

/**
 * Unit tests for the Project Zomboid event bridge behavior that does not require a running Lua VM.
 */
@DisplayName("PzEventBridge Tests")
class PzEventBridgeTest {

    private KahluaTable previousEnvironment;
    private KahluaThread previousThread;

    @BeforeEach
    void disableLuaEnvironment() {
        previousEnvironment = LuaManager.env;
        previousThread = LuaManager.thread;
        LuaManager.env = null;
        LuaManager.thread = null;
    }

    @AfterEach
    void restoreLuaEnvironment() {
        LuaManager.env = previousEnvironment;
        LuaManager.thread = previousThread;
    }

    @Test
    @DisplayName("Should ignore dispatch and Lua forwarding when the Lua environment is not ready")
    void shouldIgnoreBridgeWhenLuaEnvironmentIsMissing() {
        assertThatCode(() -> {
            PzEventBridge.dispatch("Test_Dynamic");
            PzEventBridge.drain();
        }).doesNotThrowAnyException();

        assertThat(PzEventBridge.forwardToLua("Test_Dynamic")).isFalse();
        assertThat(PzEventBridge.forwardToLua("Test_Dynamic", 1, 2, 3)).isFalse();
    }

    @Test
    void nestedDispatchFinishesBeforeTheNextQueuedEventStarts() throws InterruptedException {
        LuaManager.env = mock(KahluaTable.class);
        LuaManager.thread = mock(KahluaThread.class);
        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        List<String> order = new ArrayList<>();
        Object listener = new Object() {
            @SubscribeEvent("Test_Queued")
            void onQueued(String name) {
                order.add(name);
                PzEventBridge.dispatch("Test_Nested", name);
                order.add("done " + name);
            }

            @SubscribeEvent("Test_Nested")
            void onNested(String name) {
                order.add("nested " + name);
            }
        };
        EventManager.register(listener);
        try {
            Thread producer = Thread.startVirtualThread(() -> {
                PzEventBridge.dispatch("Test_Queued", "first");
                PzEventBridge.dispatch("Test_Queued", "second");
            });
            producer.join();
            assertThat(order).isEmpty();
            PzEventBridge.drain();
            assertThat(order).containsExactly("first", "nested first", "done first",
                    "second", "nested second", "done second");
        } finally {
            EventManager.unregister(listener);
        }
    }

    @Test
    @DisplayName("Should publish to Java listeners even when Lua forwarding is unavailable")
    void shouldPublishToJavaWithoutLuaEnvironment() {
        AtomicInteger calls = new AtomicInteger();
        Object listener = new Object() {
            @SubscribeEvent("Test_PublishBoth")
            void onEvent() {
                calls.incrementAndGet();
            }
        };

        EventManager.register(listener);
        try {
            boolean forwarded = EventManager.publishBoth("Test_PublishBoth");
            assertThat(calls.get()).isEqualTo(1);
            assertThat(forwarded).isFalse();
        } finally {
            EventManager.unregister(listener);
        }
    }

    @Test
    @DisplayName("Should deliver an unknown Lua event by name without echoing Java forwards")
    void shouldNormalizeDynamicLuaNamesWithoutEchoingForwards() {
        String eventName = "Test_UnknownLuaName";
        String paddedName = "\u2003 Test_UnknownLuaName \t";
        AtomicInteger calls = new AtomicInteger();
        Object listener = new Object() {
            @SubscribeEvent("Test_UnknownLuaName")
            void onEvent() {
                calls.incrementAndGet();
            }
        };
        LuaManager.env = mock(KahluaTable.class);

        EventManager.register(listener);
        try (MockedStatic<LuaEventManager> lua = mockStatic(LuaEventManager.class)) {
            lua.when(() -> LuaEventManager.triggerEvent(eventName)).thenAnswer(invocation -> {
                assertThat(calls.get()).isEqualTo(1);
                // Simulate the bridge hook at the start of the game's trigger method.
                PzEventBridge.dispatch(paddedName);
                return null;
            });

            assertThat(DefaultEvents.findByName(eventName)).isNull();
            assertThat(EventManager.publishBoth(paddedName)).isTrue();
            assertThat(calls.get()).isEqualTo(1);

            assertThat(EventManager.publishToLua(paddedName)).isTrue();
            assertThat(calls.get()).isEqualTo(1);
            lua.verify(() -> LuaEventManager.triggerEvent(eventName), times(2));

            PzEventBridge.dispatch(paddedName);
            assertThat(calls.get()).isEqualTo(2);
        } finally {
            EventManager.unregister(listener);
        }
    }
}
