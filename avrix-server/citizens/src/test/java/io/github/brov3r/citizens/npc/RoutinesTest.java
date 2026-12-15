package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.npc.Routines.Settings;
import io.github.brov3r.citizens.npc.Routines.Target;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoutinesTest {

    @Test
    void disabledReturnsNullWithDefaultSettings() throws Exception {
        String text = """
                autonomy:
                  enabled: false
                  schedules:
                    Alice:
                      - steps:
                          - move: [5, 0, 0]
                          - action: "test:a"
                """;
        Routines routines = new Routines(yaml(text), new RoutineRegistry());

        assertFalse(routines.enabled());
        assertEquals(36, routines.radius());
        assertEquals(8, routines.decisions());
        assertEquals(4, routines.maxPaths());
        assertEquals(500L, routines.intervalMillis());
        assertEquals(60, routines.pauseSeconds());
        assertNull(routines.decide(citizen(uuid(1), "Alice"), 12 * 60, 60_000L));
    }

    @Test
    void settingsAreClampedAndInvalidTypesFallBackToDefaults() throws Exception {
        Routines clamped = new Routines(yaml("""
                autonomy:
                  enabled: true
                  radius: 100
                  decisions: 0
                  maxPaths: 999
                  intervalMillis: 1
                  pauseSeconds: 99999
                """), new RoutineRegistry());
        assertTrue(clamped.enabled());
        assertEquals(40, clamped.radius());
        assertEquals(1, clamped.decisions());
        assertEquals(32, clamped.maxPaths());
        assertEquals(100L, clamped.intervalMillis());
        assertEquals(3600, clamped.pauseSeconds());

        Routines fallback = new Routines(yaml("""
                autonomy:
                  enabled: "true"
                  radius: "wide"
                  decisions: 2.5
                  maxPaths: [4]
                  intervalMillis: nope
                  pauseSeconds: -5
                """), new RoutineRegistry());
        assertFalse(fallback.enabled());
        assertEquals(36, fallback.radius());
        assertEquals(8, fallback.decisions());
        assertEquals(4, fallback.maxPaths());
        assertEquals(500L, fallback.intervalMillis());
        assertEquals(1, fallback.pauseSeconds());
    }

    @Test
    void invalidSchedulesAreRejected() throws Exception {
        String[] invalid = {
                """
                autonomy:
                  schedules:
                    Alice:
                      - from: "24:00"
                        steps:
                          - move: [1, 0, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - unknown: true
                        steps:
                          - move: [1, 0, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - priority: 101
                        steps:
                          - move: [1, 0, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - loop: 5
                        steps:
                          - move: [1, 0, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps: []
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                            wait: 5
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - move: [1.5, 0, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - wait: -1
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - wait: 3601
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - action: ""
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - wait: 1
                            extra: true
                """,
                """
                autonomy:
                  schedules:
                    Alice: []
                """,
                """
                autonomy:
                  schedules:
                    "bad name!":
                      - steps:
                          - move: [1, 0, 0]
                """,
                """
                autonomy:
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                    alice:
                      - steps:
                          - move: [2, 0, 0]
                """
        };
        for (String text : invalid) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Routines(yaml(text), new RoutineRegistry()), text);
        }
    }

    @Test
    void defaultLoopRepeatsAndRequiresFinishedArrival() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        registry.registerAction(new Object(), "test:a", npc -> {
            executed.add("test:a");
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 2, 0]
                          - action: "test:a"
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertEquals(new Target(1, 2), routines.decide(alice, 12 * 60, 60_000L));
        assertNull(routines.decide(alice, 12 * 60, 60_500L));
        assertTrue(executed.isEmpty());

        routines.finished(id, true, 61_000L);
        assertNull(routines.decide(alice, 12 * 60, 61_000L));
        assertEquals(List.of("test:a"), executed);
        assertEquals(new Target(1, 2), routines.decide(alice, 12 * 60, 61_500L));
        assertEquals(List.of("test:a"), executed);
    }

    @Test
    void loopFalseWaitsForNextInterval() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        registry.registerAction(new Object(), "test:a", npc -> true);
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - from: "08:00"
                        until: "18:00"
                        loop: false
                        steps:
                          - move: [1, 0, 0]
                          - action: "test:a"
                      - from: "18:00"
                        until: "08:00"
                        loop: false
                        steps:
                          - move: [2, 0, 0]
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertEquals(new Target(1, 0), routines.decide(alice, 9 * 60, 60_000L));
        routines.finished(id, true, 60_500L);
        assertNull(routines.decide(alice, 9 * 60, 60_500L));
        assertNull(routines.decide(alice, 9 * 60 + 1, 61_000L));
        assertEquals(new Target(2, 0), routines.decide(alice, 19 * 60, 61_500L));
    }

    @Test
    void optionalAndEqualTimeBoundsWork() throws Exception {
        String text = """
                autonomy:
                  enabled: true
                  schedules:
                    AllDay:
                      - from: "10:00"
                        until: "10:00"
                        steps:
                          - move: [1, 0, 0]
                    FromOnly:
                      - from: "20:00"
                        steps:
                          - move: [2, 0, 0]
                    UntilOnly:
                      - until: "05:00"
                        steps:
                          - move: [3, 0, 0]
                """;
        RoutineRegistry registry = new RoutineRegistry();
        Citizen allDay = citizen(uuid(1), "AllDay");
        Citizen fromOnly = citizen(uuid(2), "FromOnly");
        Citizen untilOnly = citizen(uuid(3), "UntilOnly");

        assertEquals(new Target(1, 0), targetAt(text, registry, allDay, 0));
        assertEquals(new Target(1, 0), targetAt(text, registry, allDay, 12 * 60));
        assertEquals(new Target(2, 0), targetAt(text, registry, fromOnly, 20 * 60));
        assertNull(targetAt(text, registry, fromOnly, 19 * 60 + 59));
        assertEquals(new Target(3, 0), targetAt(text, registry, untilOnly, 4 * 60 + 59));
        assertNull(targetAt(text, registry, untilOnly, 5 * 60));
    }

    @Test
    void crossMidnightIntervalsStayActiveAfterMidnight() throws Exception {
        String text = """
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - from: "22:00"
                        until: "06:00"
                        steps:
                          - move: [1, 0, 0]
                      - from: "06:00"
                        until: "22:00"
                        steps:
                          - move: [2, 0, 0]
                """;
        RoutineRegistry registry = new RoutineRegistry();
        Citizen alice = citizen(uuid(1), "Alice");

        assertEquals(new Target(1, 0), targetAt(text, registry, alice, 22 * 60));
        assertEquals(new Target(1, 0), targetAt(text, registry, alice, 23 * 60 + 59));
        assertEquals(new Target(1, 0), targetAt(text, registry, alice, 0));
        assertEquals(new Target(1, 0), targetAt(text, registry, alice, 5 * 60 + 59));
        assertEquals(new Target(2, 0), targetAt(text, registry, alice, 6 * 60));
        assertEquals(new Target(2, 0), targetAt(text, registry, alice, 12 * 60));
        assertEquals(new Target(2, 0), targetAt(text, registry, alice, 21 * 60 + 59));
    }

    @Test
    void highestPriorityWinsAndTiesUseListOrder() throws Exception {
        String text = """
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - from: "08:00"
                        until: "18:00"
                        priority: 1
                        steps:
                          - move: [1, 0, 0]
                      - from: "08:00"
                        until: "18:00"
                        priority: 5
                        steps:
                          - move: [2, 0, 0]
                      - from: "12:00"
                        until: "13:00"
                        priority: 5
                        steps:
                          - move: [3, 0, 0]
                """;
        RoutineRegistry registry = new RoutineRegistry();
        Citizen alice = citizen(uuid(1), "Alice");

        assertEquals(new Target(2, 0), targetAt(text, registry, alice, 9 * 60));
        assertEquals(new Target(2, 0), targetAt(text, registry, alice, 12 * 60 + 30));
    }

    @Test
    void decisionsBudgetLimitsInspectionsPerCall() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        AtomicInteger conditionCalls = new AtomicInteger();
        registry.registerCondition(new Object(), "test:off", npc -> {
            conditionCalls.incrementAndGet();
            return false;
        });
        String template = """
                autonomy:
                  enabled: true
                  decisions: %d
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - move: [1, 0, 0]
                            condition: "test:off"
                          - move: [2, 0, 0]
                            condition: "test:off"
                          - move: [3, 0, 0]
                """;
        Citizen alice = citizen(uuid(1), "Alice");

        Routines limited = new Routines(yaml(template.formatted(2)), registry);
        assertNull(limited.decide(alice, 12 * 60, 60_000L));
        assertEquals(2, conditionCalls.get());

        conditionCalls.set(0);
        Routines allowed = new Routines(yaml(template.formatted(3)), registry);
        assertEquals(new Target(3, 0), allowed.decide(alice, 12 * 60, 60_000L));
        assertEquals(2, conditionCalls.get());
    }

    @Test
    void maxPathsLimitsSimultaneousMovement() throws Exception {
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  maxPaths: 1
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                    Bob:
                      - steps:
                          - move: [2, 0, 0]
                """), new RoutineRegistry());
        Citizen alice = citizen(uuid(1), "Alice");
        Citizen bob = citizen(uuid(2), "Bob");

        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 60_000L));
        assertNull(routines.decide(bob, 12 * 60, 60_000L));

        routines.finished(alice.id(), true, 60_500L);
        assertEquals(new Target(2, 0), routines.decide(bob, 12 * 60, 60_500L));
    }

    @Test
    void conditionsAndSameFloorAndWaitStepsControlExecution() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        registry.registerCondition(new Object(), "test:off", npc -> false);
        registry.registerCondition(new Object(), "test:on", npc -> true);
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - steps:
                          - move: [3, 0, 0]
                            condition: "test:off"
                          - move: [2, 1, 1]
                          - wait: 2
                            condition: "test:on"
                          - move: [1, 0, 0]
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertNull(routines.decide(alice, 12 * 60, 61_999L));
        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 62_000L));
    }

    @Test
    void failedMovementAppliesBackoffWithoutAdvancing() throws Exception {
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 3
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - move: [4, 5, 0]
                          - move: [6, 7, 0]
                """), new RoutineRegistry());
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertEquals(new Target(4, 5), routines.decide(alice, 12 * 60, 60_000L));
        routines.finished(id, false, 60_000L);
        assertNull(routines.decide(alice, 12 * 60, 62_999L));
        assertEquals(new Target(4, 5), routines.decide(alice, 12 * 60, 63_000L));

        routines.finished(id, false, 63_000L);
        assertNull(routines.decide(alice, 12 * 60, 68_999L));
        assertEquals(new Target(4, 5), routines.decide(alice, 12 * 60, 69_000L));
    }

    @Test
    void actionErrorStopsRoutineWithExponentialBackoff() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        registry.registerAction(new Object(), "test:boom", npc -> {
            executed.add("test:boom");
            throw new IllegalStateException("boom");
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 10
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - action: "test:boom"
                          - move: [1, 0, 0]
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        long start = 60_000L;

        assertNull(routines.decide(alice, 12 * 60, start));
        assertEquals(List.of("test:boom"), executed);
        assertNull(routines.decide(alice, 12 * 60, start + 1L));
        assertEquals(1, executed.size());

        assertNull(routines.decide(alice, 12 * 60, start + 10_000L));
        assertEquals(2, executed.size());
        assertNull(routines.decide(alice, 12 * 60, start + 20_000L));
        assertEquals(2, executed.size());
        assertNull(routines.decide(alice, 12 * 60, start + 30_000L));
        assertEquals(3, executed.size());
    }

    @Test
    void deactivateResetsRoutineWithoutCatchUp() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        Object owner = new Object();
        registry.registerAction(owner, "test:first", npc -> {
            executed.add("test:first");
            return true;
        });
        registry.registerAction(owner, "test:second", npc -> {
            executed.add("test:second");
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - action: "test:first"
                          - action: "test:second"
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertEquals(List.of("test:first"), executed);
        routines.deactivate(id, 60_000L);
        assertNull(routines.decide(alice, 12 * 60, 61_999L));
        assertEquals(List.of("test:first"), executed);
        assertNull(routines.decide(alice, 12 * 60, 62_000L));
        assertEquals(List.of("test:first", "test:first"), executed);
    }

    @Test
    void deactivateCancelsPendingMovement() throws Exception {
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - move: [1, 0, 0]
                          - move: [2, 0, 0]
                """), new RoutineRegistry());
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 60_000L));
        routines.deactivate(id, 60_000L);
        routines.finished(id, true, 61_000L);
        assertNull(routines.decide(alice, 12 * 60, 61_999L));
        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 62_000L));
    }

    @Test
    void forgetClearsRuntimeState() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        registry.registerAction(new Object(), "test:a", npc -> true);
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - move: [1, 0, 0]
                          - action: "test:a"
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 60_000L));
        routines.forget(id);
        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 60_500L));
    }

    @Test
    void uuidTakesPrecedenceOverCaseInsensitiveName() throws Exception {
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    "00000000-0000-0000-0000-000000000001":
                      - loop: false
                        steps:
                          - move: [1, 0, 0]
                    ALICE:
                      - loop: false
                        steps:
                          - move: [2, 0, 0]
                """), new RoutineRegistry());
        UUID fixed = UUID.fromString("00000000-0000-0000-0000-000000000001");
        Citizen byUuid = citizen(fixed, "Alice");
        Citizen byName = citizen(uuid(2), "alice");
        Citizen unknown = citizen(uuid(3), "Bob");

        assertEquals(new Target(1, 0), routines.decide(byUuid, 12 * 60, 60_000L));
        assertEquals(new Target(2, 0), routines.decide(byName, 12 * 60, 60_000L));
        assertNull(routines.decide(unknown, 12 * 60, 60_000L));
    }

    @Test
    void intervalChangeClearsLongWaitAndBackoffOfPreviousInterval() throws Exception {
        String waitText = """
                autonomy:
                  enabled: true
                  pauseSeconds: 60
                  schedules:
                    Alice:
                      - from: "08:00"
                        until: "18:00"
                        steps:
                          - wait: 300
                          - move: [1, 0, 0]
                      - from: "18:00"
                        until: "08:00"
                        steps:
                          - move: [2, 0, 0]
                """;
        Citizen alice = citizen(uuid(1), "Alice");
        long start = 60_000L;
        Routines waiting = new Routines(yaml(waitText), new RoutineRegistry());
        assertNull(waiting.decide(alice, 17 * 60 + 59, start));
        assertNull(waiting.decide(alice, 17 * 60 + 59, start + 500L));
        assertEquals(new Target(2, 0), waiting.decide(alice, 18 * 60, start + 500L));

        RoutineRegistry registry = new RoutineRegistry();
        registry.registerAction(new Object(), "test:boom", npc -> {
            throw new IllegalStateException("boom");
        });
        String backoffText = """
                autonomy:
                  enabled: true
                  pauseSeconds: 60
                  schedules:
                    Alice:
                      - from: "08:00"
                        until: "18:00"
                        steps:
                          - action: "test:boom"
                          - move: [1, 0, 0]
                      - from: "18:00"
                        until: "08:00"
                        steps:
                          - move: [2, 0, 0]
                """;
        Routines backingOff = new Routines(yaml(backoffText), registry);
        assertNull(backingOff.decide(alice, 17 * 60 + 59, start));
        assertNull(backingOff.decide(alice, 17 * 60 + 59, start + 500L));
        assertEquals(new Target(2, 0), backingOff.decide(alice, 18 * 60, start + 1_000L));
    }

    @Test
    void forgetAndDeactivateReleasePathBudgetForOther() throws Exception {
        String text = """
                autonomy:
                  enabled: true
                  maxPaths: 1
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                    Bob:
                      - steps:
                          - move: [2, 0, 0]
                """;
        RoutineRegistry registry = new RoutineRegistry();
        Citizen alice = citizen(uuid(1), "Alice");
        Citizen bob = citizen(uuid(2), "Bob");
        long now = 60_000L;

        Routines forgotten = new Routines(yaml(text), registry);
        assertEquals(new Target(1, 0), forgotten.decide(alice, 12 * 60, now));
        assertNull(forgotten.decide(bob, 12 * 60, now));
        forgotten.forget(alice.id());
        assertEquals(new Target(2, 0), forgotten.decide(bob, 12 * 60, now + 500L));

        Routines deactivated = new Routines(yaml(text), registry);
        assertEquals(new Target(1, 0), deactivated.decide(alice, 12 * 60, now));
        assertNull(deactivated.decide(bob, 12 * 60, now));
        deactivated.deactivate(alice.id(), now);
        assertEquals(new Target(2, 0), deactivated.decide(bob, 12 * 60, now + 500L));
    }

    @Test
    void sharedSettingsLoadAndConfiguredDoNotReadSchedules() throws Exception {
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: true
                  radius: 100
                  decisions: 0
                  maxPaths: 2
                  intervalMillis: 1
                  pauseSeconds: 10
                  schedules:
                    Alice: []
                """);
        assertTrue(Routines.configured(root));
        Settings settings = Routines.loadSettings(root);
        assertTrue(settings.enabled());
        assertEquals(40, settings.radius());
        assertEquals(1, settings.decisions());
        assertEquals(2, settings.maxPaths());
        assertEquals(100L, settings.intervalMillis());
        assertEquals(10, settings.pauseSeconds());
        assertThrows(IllegalArgumentException.class,
                () -> new Routines(root, new RoutineRegistry()));
        assertFalse(Routines.configured(yaml("autonomy:\n  enabled: \"true\"")));
        assertThrows(IllegalArgumentException.class,
                () -> Routines.configured(yaml("autonomy: broken")));
        Routines reused = new Routines(yaml("""
                autonomy:
                  enabled: false
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                """), new RoutineRegistry(), settings);
        assertTrue(reused.enabled());
        assertEquals(40, reused.radius());
        assertEquals(new Target(1, 0),
                reused.decide(citizen(uuid(1), "Alice"), 12 * 60, 60_000L));
    }

    @Test
    void forgetFromMoveConditionLeavesPathSlotFreeForAnother() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        AtomicReference<Routines> holder = new AtomicReference<>();
        registry.registerCondition(new Object(), "test:forget", npc -> {
            holder.get().forget(npc.id());
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  maxPaths: 1
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                            condition: "test:forget"
                    Bob:
                      - steps:
                          - move: [2, 0, 0]
                """), registry);
        holder.set(routines);
        Citizen alice = citizen(uuid(1), "Alice");

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertFalse(routines.moving(alice.id()));
        assertEquals(new Target(2, 0),
                routines.decide(citizen(uuid(2), "Bob"), 12 * 60, 60_000L));
    }

    @Test
    void stopFromConditionCancelsActionUntilPause() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        AtomicReference<Routines> holder = new AtomicReference<>();
        AtomicBoolean once = new AtomicBoolean(true);
        registry.registerCondition(new Object(), "test:stop", npc -> {
            if (once.getAndSet(false)) {
                holder.get().deactivate(npc.id(), 60_000L);
            }
            return true;
        });
        registry.registerAction(new Object(), "test:a", npc -> {
            executed.add("test:a");
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 5
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - action: "test:a"
                            condition: "test:stop"
                """), registry);
        holder.set(routines);
        Citizen alice = citizen(uuid(1), "Alice");

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertNull(routines.decide(alice, 12 * 60, 64_999L));
        assertTrue(executed.isEmpty());
        assertNull(routines.decide(alice, 12 * 60, 65_000L));
        assertEquals(List.of("test:a"), executed);
    }

    @Test
    void actionCallingDeactivateDoesNotSkipFirstStep() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        AtomicReference<Routines> holder = new AtomicReference<>();
        AtomicBoolean once = new AtomicBoolean(true);
        registry.registerAction(new Object(), "test:deactivate", npc -> {
            executed.add("test:deactivate");
            if (once.getAndSet(false)) {
                holder.get().deactivate(npc.id(), 60_000L);
            }
            return true;
        });
        registry.registerAction(new Object(), "test:second", npc -> {
            executed.add("test:second");
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - action: "test:deactivate"
                          - action: "test:second"
                """), registry);
        holder.set(routines);
        Citizen alice = citizen(uuid(1), "Alice");

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertNull(routines.decide(alice, 12 * 60, 61_999L));
        assertEquals(List.of("test:deactivate"), executed);
        assertNull(routines.decide(alice, 12 * 60, 62_000L));
        assertEquals(List.of("test:deactivate", "test:deactivate"), executed);
        assertNull(routines.decide(alice, 12 * 60, 62_500L));
        assertEquals(List.of("test:deactivate", "test:deactivate", "test:second"),
                executed);
    }

    @Test
    void blockedPathBudgetAllowsActionAndLeavesMovePending() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        registry.registerAction(new Object(), "test:a", npc -> {
            executed.add("test:a");
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  maxPaths: 1
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                    Bob:
                      - loop: false
                        steps:
                          - action: "test:a"
                          - move: [2, 0, 0]
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        Citizen bob = citizen(uuid(2), "Bob");
        long now = 60_000L;

        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, now));
        assertNull(routines.decide(bob, 12 * 60, now + 500L));
        assertEquals(List.of("test:a"), executed);
        assertNull(routines.decide(bob, 12 * 60, now + 1_000L));
        routines.finished(alice.id(), true, now + 1_500L);
        assertNull(routines.decide(bob, 12 * 60, now + 1_500L, false));
        assertFalse(routines.moving(bob.id()));
        assertEquals(new Target(2, 0),
                routines.decide(bob, 12 * 60, now + 1_500L, true));
        assertEquals(List.of("test:a"), executed);
    }

    @Test
    void deactivateInactiveResetsToFirstStepAndPauseIsNotRefreshed() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        registry.registerAction(new Object(), "test:first", npc -> {
            executed.add("test:first");
            return true;
        });
        registry.registerAction(new Object(), "test:second", npc -> {
            executed.add("test:second");
            return true;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - action: "test:first"
                          - action: "test:second"
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        routines.deactivateInactive(other -> true, 60_250L);
        assertNull(routines.decide(alice, 12 * 60, 60_500L));
        assertEquals(List.of("test:first", "test:second"), executed);
        routines.deactivateInactive(other -> !other.equals(id), 61_000L);
        routines.deactivateInactive(other -> !other.equals(id), 62_500L);
        assertNull(routines.decide(alice, 12 * 60, 62_999L));
        assertEquals(List.of("test:first", "test:second"), executed);
        assertNull(routines.decide(alice, 12 * 60, 63_000L));
        assertEquals(List.of("test:first", "test:second", "test:first"), executed);
    }

    @Test
    void deactivateInactiveLeavesPendingMovementUndisturbed() throws Exception {
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                  schedules:
                    Alice:
                      - loop: false
                        steps:
                          - move: [1, 0, 0]
                          - move: [2, 0, 0]
                """), new RoutineRegistry());
        Citizen alice = citizen(uuid(1), "Alice");
        UUID id = alice.id();

        assertEquals(new Target(1, 0), routines.decide(alice, 12 * 60, 60_000L));
        routines.deactivateInactive(other -> !other.equals(id), 60_500L);
        assertTrue(routines.moving(id));
        routines.finished(id, true, 61_000L);
        assertEquals(new Target(2, 0), routines.decide(alice, 12 * 60, 61_000L));
    }

    @Test
    void skippedConditionsInLoopingIntervalAreInspectedOncePerPass() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        AtomicInteger conditionCalls = new AtomicInteger();
        registry.registerCondition(new Object(), "test:off", npc -> {
            conditionCalls.incrementAndGet();
            return false;
        });
        Routines routines = new Routines(yaml("""
                autonomy:
                  enabled: true
                  decisions: 8
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                            condition: "test:off"
                          - move: [2, 0, 0]
                            condition: "test:off"
                """), registry);
        Citizen alice = citizen(uuid(1), "Alice");

        assertNull(routines.decide(alice, 12 * 60, 60_000L));
        assertEquals(2, conditionCalls.get());
        assertNull(routines.decide(alice, 12 * 60, 60_500L));
        assertEquals(4, conditionCalls.get());
    }

    private static Target targetAt(String text, RoutineRegistry registry, Citizen citizen,
                                   int minuteOfDay) throws Exception {
        return new Routines(yaml(text), registry).decide(citizen, minuteOfDay, 60_000L);
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static UUID uuid(long value) {
        return new UUID(0L, value);
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 0f, 0f, 0, 0f);
    }
}
