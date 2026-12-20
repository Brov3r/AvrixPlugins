package com.avrix.api.events;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Comprehensive unit test suite for {@link EventManager}.
 * <p>
 * Covers game and custom event names, priority ordering,
 * argument adaptation, primitive unboxing and defaults, numeric conversion, resilience,
 * unregistration, and concurrency.
 */
@DisplayName("EventManager Comprehensive Unit Tests")
class EventManagerTest {

    // =========================================================================
    // Default Game Events (Vanilla DefaultEvents)
    // =========================================================================

    @Nested
    @DisplayName("Default Game Events")
    class DefaultEventsTests {

        static class VanillaListener {
            boolean tickCalled = false;
            String deathPlayerName = null;

            @SubscribeEvent("OnTick")
            void onTick() {
                this.tickCalled = true;
            }

            @SubscribeEvent("OnPlayerDeath")
            void onPlayerDeath(String playerName) {
                this.deathPlayerName = playerName;
            }
        }

        @Test
        @DisplayName("Should invoke a zero-argument handler for a game event name")
        void shouldInvokeZeroArgVanillaHandler() {
            VanillaListener listener = new VanillaListener();
            EventManager.register(listener);

            EventManager.publish(DefaultEvents.ON_TICK.getName());

            assertThat(listener.tickCalled).isTrue();
            EventManager.unregister(listener);
        }

        @Test
        @DisplayName("Should invoke a parameterized handler for a game event name")
        void shouldInvokeParameterizedVanillaHandler() {
            VanillaListener listener = new VanillaListener();
            EventManager.register(listener);

            EventManager.publish(DefaultEvents.ON_PLAYER_DEATH.getName(), "SurvivorBob");

            assertThat(listener.deathPlayerName).isEqualTo("SurvivorBob");
            EventManager.unregister(listener);
        }
    }

    // =========================================================================
    // Custom Events
    // =========================================================================

    @Nested
    @DisplayName("Custom Events")
    class CustomEventsTests {

        static class CustomEventListener {
            String questId = null;
            int questReward = 0;

            @SubscribeEvent("CustomPlugin_OnQuestStart")
            void onQuestStart(String questId, Integer reward) {
                this.questId = questId;
                this.questReward = reward != null ? reward : 0;
            }
        }

        @Test
        @DisplayName("Should invoke custom event via string identifier")
        void shouldInvokeCustomEventByString() {
            CustomEventListener listener = new CustomEventListener();
            EventManager.register(listener);

            EventManager.publish("CustomPlugin_OnQuestStart", "quest_01", 500);

            assertThat(listener.questId).isEqualTo("quest_01");
            assertThat(listener.questReward).isEqualTo(500);

            EventManager.unregister(listener);
        }

        @Test
        @DisplayName("Should deliver the public config reload name to a constant-based subscriber in argument order")
        void shouldDeliverPublicConfigReloadNameToConstantSubscriber() {
            class ConfigReloadListener {
                final List<String> reloadArguments = new ArrayList<>();

                @SubscribeEvent(AvrixEvents.PLUGIN_CONFIG_RELOADED)
                void onReload(String pluginId, String relativePath) {
                    reloadArguments.add(pluginId);
                    reloadArguments.add(relativePath);
                }
            }
            ConfigReloadListener listener = new ConfigReloadListener();
            EventManager.register(listener);
            try {
                EventManager.publish("Avrix_PluginConfigReloaded", "FireAxe", "settings/weapons.yml");

                assertThat(listener.reloadArguments).containsExactly("FireAxe", "settings/weapons.yml");
            } finally {
                EventManager.unregister(listener);
            }
        }
    }

    // =========================================================================
    // Priority Execution Order
    // =========================================================================

    @Nested
    @DisplayName("Priority Execution Order")
    class PriorityTests {

        static class PriorityListener {
            final List<String> executionLog = new ArrayList<>();

            @SubscribeEvent(value = "OnGameStart", priority = -100)
            void onLow() {
                executionLog.add("LOW");
            }

            @SubscribeEvent(value = "OnGameStart", priority = 1000)
            void onHighest() {
                executionLog.add("HIGHEST");
            }

            @SubscribeEvent(value = "OnGameStart", priority = 0)
            void onNormal() {
                executionLog.add("NORMAL");
            }

            @SubscribeEvent(value = "OnGameStart", priority = 500)
            void onHigh() {
                executionLog.add("HIGH");
            }
        }

        @Test
        @DisplayName("Should execute listeners strictly in descending priority order")
        void shouldExecuteInDescendingPriorityOrder() {
            PriorityListener listener = new PriorityListener();
            EventManager.register(listener);

            EventManager.publish("OnGameStart");

            assertThat(listener.executionLog)
                    .containsExactly("HIGHEST", "HIGH", "NORMAL", "LOW");

            EventManager.unregister(listener);
        }
    }

    // =========================================================================
    // Argument Adaptation (Signature Matching)
    // =========================================================================

    @Nested
    @DisplayName("Argument Adaptation")
    class ArgumentAdaptationTests {

        static class AdaptiveListener {
            boolean noArgsCalled = false;
            String firstArg = null;
            String secondArg = null;
            Object thirdArg = null;

            @SubscribeEvent("Test_AdaptiveArgs")
            void onNoArgs() {
                this.noArgsCalled = true;
            }

            @SubscribeEvent("Test_AdaptiveArgs")
            void onSingleArg(String arg1) {
                this.firstArg = arg1;
            }

            @SubscribeEvent("Test_AdaptiveArgs")
            void onMultipleArgs(String arg1, String arg2, Object arg3) {
                this.secondArg = arg2;
                this.thirdArg = arg3;
            }
        }

        @Test
        @DisplayName("Should adapt arguments when game passes more args than method requires")
        void shouldAdaptWhenMoreArgsProvided() {
            AdaptiveListener listener = new AdaptiveListener();
            EventManager.register(listener);

            EventManager.publish("Test_AdaptiveArgs", "Param1", "Param2", 42, "Extra1", "Extra2");

            assertThat(listener.noArgsCalled).isTrue();
            assertThat(listener.firstArg).isEqualTo("Param1");
            assertThat(listener.secondArg).isEqualTo("Param2");
            assertThat(listener.thirdArg).isEqualTo(42);

            EventManager.unregister(listener);
        }

        @Test
        @DisplayName("Should fill missing trailing reference arguments with null when fewer args provided")
        void shouldFillMissingReferenceArgsWithNull() {
            AdaptiveListener listener = new AdaptiveListener();
            EventManager.register(listener);

            EventManager.publish("Test_AdaptiveArgs", "OnlyOne");

            assertThat(listener.firstArg).isEqualTo("OnlyOne");
            assertThat(listener.secondArg).isNull();
            assertThat(listener.thirdArg).isNull();

            EventManager.unregister(listener);
        }
    }

    // =========================================================================
    // Primitive Types, Boxing & Numeric Adaptation
    // =========================================================================

    @Nested
    @DisplayName("Primitive Types & Boxing")
    class PrimitiveTypesTests {

        static class PrimitiveListener {
            int receivedInt = -1;
            float receivedFloat = -1.0f;
            double receivedDouble = -1.0d;
            boolean receivedBoolean = false;
            long receivedLong = -1L;
            short receivedShort = -1;
            byte receivedByte = -1;

            @SubscribeEvent("Test_Primitives")
            void onPrimitives(int a, float b, double c, boolean d, long e, short f, byte g) {
                this.receivedInt = a;
                this.receivedFloat = b;
                this.receivedDouble = c;
                this.receivedBoolean = d;
                this.receivedLong = e;
                this.receivedShort = f;
                this.receivedByte = g;
            }

            @SubscribeEvent("Test_PrimitiveDefaults")
            void onMissingPrimitives(int a, boolean b, float c, double d, long e) {
                this.receivedInt = a;
                this.receivedBoolean = b;
                this.receivedFloat = c;
                this.receivedDouble = d;
                this.receivedLong = e;
            }

            @SubscribeEvent("Test_LuaNumberAdaptation")
            void onLuaNumbers(int damageInt, float damageFloat, long xpLong) {
                this.receivedInt = damageInt;
                this.receivedFloat = damageFloat;
                this.receivedLong = xpLong;
            }
        }

        @Test
        @DisplayName("Should successfully unbox and invoke with exact primitives")
        void shouldHandleExactPrimitives() {
            PrimitiveListener listener = new PrimitiveListener();
            EventManager.register(listener);

            EventManager.publish("Test_Primitives", 100, 25.5f, 99.99d, true, 123456789L, (short) 12, (byte) 4);

            assertThat(listener.receivedInt).isEqualTo(100);
            assertThat(listener.receivedFloat).isEqualTo(25.5f);
            assertThat(listener.receivedDouble).isEqualTo(99.99d);
            assertThat(listener.receivedBoolean).isTrue();
            assertThat(listener.receivedLong).isEqualTo(123456789L);
            assertThat(listener.receivedShort).isEqualTo((short) 12);
            assertThat(listener.receivedByte).isEqualTo((byte) 4);

            EventManager.unregister(listener);
        }

        @Test
        @DisplayName("Should populate primitive defaults (0, false) instead of NPE when fewer args provided")
        void shouldFillPrimitiveDefaultsOnMissingArgs() {
            PrimitiveListener listener = new PrimitiveListener();
            EventManager.register(listener);

            // Handler expects (int, boolean, float, double, long), but we pass only the first int
            EventManager.publish("Test_PrimitiveDefaults", 42);

            assertThat(listener.receivedInt).isEqualTo(42);
            assertThat(listener.receivedBoolean).isFalse();
            assertThat(listener.receivedFloat).isEqualTo(0.0f);
            assertThat(listener.receivedDouble).isEqualTo(0.0d);
            assertThat(listener.receivedLong).isEqualTo(0L);

            EventManager.unregister(listener);
        }

        @Test
        @DisplayName("Should automatically adapt Lua Double numbers into int, float, and long parameters")
        void shouldAdaptLuaDoublesToPrimitives() {
            PrimitiveListener listener = new PrimitiveListener();
            EventManager.register(listener);

            // In PZ Kahlua VM, all numbers originate as Double objects
            Double luaDamage1 = 50.0d;
            Double luaDamage2 = 75.5d;
            Double luaXp = 1000.0d;

            EventManager.publish("Test_LuaNumberAdaptation", luaDamage1, luaDamage2, luaXp);

            assertThat(listener.receivedInt).isEqualTo(50);
            assertThat(listener.receivedFloat).isEqualTo(75.5f);
            assertThat(listener.receivedLong).isEqualTo(1000L);

            EventManager.unregister(listener);
        }
    }

    // =========================================================================
    // Unregistration
    // =========================================================================

    @Nested
    @DisplayName("Unregistration")
    class UnregistrationTests {

        static class SimpleListener {
            int callCount = 0;

            @SubscribeEvent("OnTick")
            void onTick() {
                callCount++;
            }
        }

        @Test
        @DisplayName("Should not receive events after unregister is called")
        void shouldNotReceiveEventsAfterUnregister() {
            SimpleListener listener = new SimpleListener();
            EventManager.register(listener);

            EventManager.publish("OnTick");
            assertThat(listener.callCount).isEqualTo(1);

            EventManager.unregister(listener);

            EventManager.publish("OnTick");
            assertThat(listener.callCount).isEqualTo(1);
        }
    }

    // =========================================================================
    // Resilience & Error Handling
    // =========================================================================

    @Nested
    @DisplayName("Resilience & Error Handling")
    class ResilienceTests {

        static class FaultyListener {
            @SubscribeEvent("Test_Faulty")
            void throwError() {
                throw new RuntimeException("Simulated listener explosion");
            }
        }

        static class HealthyListener {
            boolean survived = false;

            @SubscribeEvent("Test_Faulty")
            void onEvent() {
                this.survived = true;
            }
        }

        @Test
        @DisplayName("Exception in one listener must not prevent subsequent listeners from executing")
        void exceptionShouldNotBreakPipeline() {
            FaultyListener faulty = new FaultyListener();
            HealthyListener healthy = new HealthyListener();

            EventManager.register(faulty);
            EventManager.register(healthy);

            assertThatCode(() -> EventManager.publish("Test_Faulty"))
                    .doesNotThrowAnyException();

            assertThat(healthy.survived).isTrue();

            EventManager.unregister(faulty);
            EventManager.unregister(healthy);
        }

        static class TypeMismatchListener {
            @SubscribeEvent("Test_TypeMismatch")
            void expectInteger(Integer number) {
                // Throws ClassCastException if String is passed
            }
        }

        static class TypeMismatchHealthyListener {
            boolean survived = false;

            @SubscribeEvent("Test_TypeMismatch")
            void onEvent() {
                this.survived = true;
            }
        }

        @Test
        @DisplayName("ClassCastException on parameter type mismatch should not stop later listeners")
        void typeMismatchShouldBeGraceful() {
            TypeMismatchListener faulty = new TypeMismatchListener();
            TypeMismatchHealthyListener healthy = new TypeMismatchHealthyListener();
            EventManager.register(faulty);
            EventManager.register(healthy);

            assertThatCode(() -> EventManager.publish("Test_TypeMismatch", "NotAnInteger"))
                    .doesNotThrowAnyException();
            assertThat(healthy.survived).isTrue();

            EventManager.unregister(faulty);
            EventManager.unregister(healthy);
        }
    }

    // =========================================================================
    // Edge Cases & Concurrency
    // =========================================================================

    @Nested
    @DisplayName("Edge Cases & Concurrency")
    class EdgeCasesTests {

        static class EmptyClass {
            // No @SubscribeEvent annotations
        }

        @Test
        @DisplayName("Registering class without annotations should be a safe no-op")
        void shouldHandleClassWithoutAnnotations() {
            EmptyClass listener = new EmptyClass();
            assertThatCode(() -> {
                EventManager.register(listener);
                EventManager.unregister(listener);
            }).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("Publishing an event with a null name or null arguments should be safe")
        void shouldHandleNullPublications() {
            assertThatCode(() -> {
                EventManager.publish(null);
                EventManager.publish("UnregisteredEvent", (Object[]) null);
            }).doesNotThrowAnyException();
        }

        static class ConcurrentListener {
            final AtomicInteger counter = new AtomicInteger(0);

            @SubscribeEvent("Test_Concurrent")
            void onConcurrent() {
                counter.incrementAndGet();
            }
        }

        @Test
        @DisplayName("Should handle concurrent invocations safely across multiple worker threads")
        void shouldHandleConcurrentInvocations() throws InterruptedException {
            ConcurrentListener listener = new ConcurrentListener();
            EventManager.register(listener);

            int threads = 10;
            int callsPerThread = 100;
            ExecutorService executor = Executors.newFixedThreadPool(threads);
            CountDownLatch latch = new CountDownLatch(threads);

            for (int t = 0; t < threads; t++) {
                executor.submit(() -> {
                    try {
                        for (int i = 0; i < callsPerThread; i++) {
                            EventManager.publish("Test_Concurrent");
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }

            boolean completed = latch.await(5, TimeUnit.SECONDS);
            executor.shutdown();

            assertThat(completed).isTrue();
            assertThat(listener.counter.get()).isEqualTo(threads * callsPerThread);

            EventManager.unregister(listener);
        }
    }

    // =========================================================================
    // Advanced Registration, Ownership and Dynamic Event Tests
    // =========================================================================

    @Nested
    @DisplayName("Advanced Registration and Dynamic Events")
    class AdvancedRegistrationTests {

        static final AtomicInteger STATIC_CALLS = new AtomicInteger();

        static class AnnotatedBaseListener {
            final AtomicInteger calls = new AtomicInteger();

            @SubscribeEvent("Test_Inherited")
            void onInherited() {
                calls.incrementAndGet();
            }
        }

        static class InheritedListener extends AnnotatedBaseListener {
        }

        static class OverridingListener extends AnnotatedBaseListener {
            final AtomicInteger overrideCalls = new AtomicInteger();

            @Override
            void onInherited() {
                overrideCalls.incrementAndGet();
            }
        }

        static class StaticListener {
            @SubscribeEvent("Test_Static")
            static void onStatic() {
                STATIC_CALLS.incrementAndGet();
            }
        }

        static class CountingListener {
            final AtomicInteger calls = new AtomicInteger();

            @SubscribeEvent("Test_Duplicate")
            void onDuplicate() {
                calls.incrementAndGet();
            }
        }

        @Test
        @DisplayName("Should register annotated methods inherited from a superclass")
        void shouldRegisterInheritedMethod() {
            InheritedListener listener = new InheritedListener();
            EventManager.register(listener);
            try {
                EventManager.publish("Test_Inherited");
                assertThat(listener.calls.get()).isEqualTo(1);
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should not register an unannotated override of an annotated base method")
        void shouldNotRegisterUnannotatedOverride() {
            OverridingListener listener = new OverridingListener();
            EventManager.register(listener);
            try {
                EventManager.publish("Test_Inherited");
                assertThat(listener.calls.get()).isZero();
                assertThat(listener.overrideCalls.get()).isZero();
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should support static annotated listener methods")
        void shouldRegisterStaticMethod() {
            STATIC_CALLS.set(0);
            StaticListener listener = new StaticListener();
            EventManager.register(listener);
            try {
                EventManager.publish("Test_Static");
                assertThat(STATIC_CALLS.get()).isEqualTo(1);
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should ignore duplicate registration of the same listener method")
        void shouldIgnoreDuplicateRegistration() {
            CountingListener listener = new CountingListener();
            EventManager.register(listener);
            EventManager.register(listener);
            try {
                EventManager.publish("Test_Duplicate");
                assertThat(listener.calls.get()).isEqualTo(1);
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        void ownerCanUnregisterListenersThatDoNotSupportHashing() {
            Object owner = new Object();
            List<Integer> calls = new ArrayList<>();
            Object listener = new Object() {
                @SubscribeEvent("Test_OwnedIdentity")
                int onValue(int value) {
                    calls.add(value);
                    return value;
                }

                /**
                 * Rejects value-based registration of this listener.
                 *
                 * @return no hash code
                 * @throws UnsupportedOperationException always
                 */
                @Override
                public int hashCode() {
                    throw new UnsupportedOperationException("Listener identity only");
                }
            };
            EventManager.register(owner, listener);
            try {
                EventManager.publish("Test_OwnedIdentity", 1);
                EventManager.publish("Test_OwnedIdentity", 2L);
                EventManager.unregisterAll(owner);
                EventManager.publish("Test_OwnedIdentity", 3);
                assertThat(calls).containsExactly(1, 2);
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should unregister all listeners associated with an owner")
        void shouldUnregisterAllByOwner() {
            Object owner = new Object();
            CountingListener first = new CountingListener();
            CountingListener second = new CountingListener();

            EventManager.register(owner, first);
            EventManager.register(owner, second);
            try {
                EventManager.publish("Test_Duplicate");
                assertThat(first.calls.get()).isEqualTo(1);
                assertThat(second.calls.get()).isEqualTo(1);

                EventManager.unregisterAll(owner);
                EventManager.publish("Test_Duplicate");
                assertThat(first.calls.get()).isEqualTo(1);
                assertThat(second.calls.get()).isEqualTo(1);
            } finally {
                EventManager.unregisterAll(owner);
            }
        }

        @Test
        @DisplayName("Should expose listener diagnostics")
        void shouldExposeListenerDiagnostics() {
            CountingListener listener = new CountingListener();
            EventManager.register(listener);
            try {
                assertThat(EventManager.hasListeners("Test_Duplicate")).isTrue();
                assertThat(EventManager.getSubscriberCount("Test_Duplicate")).isEqualTo(1);
                assertThat(EventManager.getRegisteredEvents()).contains("Test_Duplicate");
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should normalize subscription, diagnostics and publication names without folding case")
        void shouldNormalizeCustomEventName() {
            AtomicInteger calls = new AtomicInteger();
            Object listener = new Object() {
                @SubscribeEvent("\u2003 Test_Normalized \t")
                void onEvent() {
                    calls.incrementAndGet();
                }
            };
            EventManager.register(listener);
            try {
                assertThat(EventManager.getRegisteredEvents()).contains("Test_Normalized");
                assertThat(EventManager.getSubscriberCount("\n Test_Normalized ")).isEqualTo(1);
                EventManager.publish("test_normalized");
                EventManager.publish(" \t Test_Normalized  ");
                assertThat(calls.get()).isEqualTo(1);
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should ignore a blank subscription without registering an implicit tick listener")
        void shouldIgnoreBlankSubscription() {
            Object listener = new Object() {
                @SubscribeEvent(" \t\u2003")
                void onBlankName() {
                }
            };
            Set<String> eventNames = EventManager.getRegisteredEvents();
            int tickSubscribers = EventManager.getSubscriberCount("OnTick");

            EventManager.register(listener);
            try {
                assertThat(EventManager.getRegisteredEvents()).isEqualTo(eventNames);
                assertThat(EventManager.getSubscriberCount("OnTick")).isEqualTo(tickSubscribers);
            } finally {
                EventManager.unregister(listener);
            }
        }

        @Test
        @DisplayName("Should expose exact names for the verified additions to the game event reference")
        void shouldExposeVerifiedGameEventNames() {
            Map<DefaultEvents, String> events = Map.of(
                    DefaultEvents.LOG_LEVEL_PERK, "LogLevelPerk",
                    DefaultEvents.ON_TILE_OBJECT_ADDED, "OnTileObjectAdded",
                    DefaultEvents.ON_ELECTRICITY_CHANGED, "OnElectricityChanged",
                    DefaultEvents.ON_EXIT_VEHICLE, "OnExitVehicle");

            assertThat(events).allSatisfy((event, name) -> {
                assertThat(event.getName()).isEqualTo(name);
                assertThat(DefaultEvents.findByName(name)).isSameAs(event);
            });
        }

        @Test
        @DisplayName("Should expose and refresh the dynamic game event catalog safely")
        void shouldExposeDynamicGameEventCatalog() {
            assertThatCode(EventManager::refreshGameEvents).doesNotThrowAnyException();

            Set<String> knownEvents = EventManager.getKnownGameEvents();
            assertThat(knownEvents).isNotNull();
            for (String eventName : knownEvents) {
                assertThat(EventManager.isGameEvent(eventName))
                        .as("catalog entry %s must be resolvable", eventName)
                        .isTrue();
            }
            assertThat(EventManager.isGameEvent(null)).isFalse();
            assertThat(EventManager.isGameEvent("  ")).isFalse();
            assertThat(EventManager.isGameEvent("AvrixDefinitelyNotAGameEvent")).isFalse();
        }
    }
}
