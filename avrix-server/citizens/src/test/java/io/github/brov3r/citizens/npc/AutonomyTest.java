package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutonomyTest {

    @Test
    void disabledByDefaultAndFlagsAreIndependent() throws Exception {
        Autonomy disabled = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertFalse(disabled.routinesEnabled());
        assertFalse(disabled.populationEnabled());
        assertFalse(disabled.enabled());
        assertFalse(disabled.due(1_000L));

        Autonomy populationOnly = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                  radius: 12
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                  pauseSeconds: 2
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertFalse(populationOnly.routinesEnabled());
        assertTrue(populationOnly.populationEnabled());
        assertTrue(populationOnly.enabled());
        assertEquals(12, populationOnly.radius());
        assertEquals(2, populationOnly.decisions());
        assertEquals(1, populationOnly.maxPaths());
        assertEquals(100L, populationOnly.intervalMillis());
        assertEquals(2, populationOnly.pauseSeconds());

        Autonomy routinesOnly = new Autonomy(yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertTrue(routinesOnly.routinesEnabled());
        assertFalse(routinesOnly.populationEnabled());
        assertTrue(routinesOnly.enabled());
    }

    @Test
    void planRoundRobinsActiveIdentifiersAndHonorsBudgets() throws Exception {
        Autonomy autonomy = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                population:
                  enabled: true
                """), new RoutineRegistry());
        UUID first = uuid(1);
        UUID second = uuid(2);
        UUID third = uuid(3);
        List<UUID> active = List.of(first, second, third);

        assertTrue(autonomy.due(1_000L));
        Autonomy.Plan firstPlan = autonomy.planCycle(active, 1_000L, 0);
        assertEquals(List.of(first, second), firstPlan.candidates());
        assertTrue(autonomy.claim(firstPlan));
        assertFalse(autonomy.due(1_099L));
        assertTrue(autonomy.due(1_100L));

        Autonomy.Plan secondPlan = autonomy.planCycle(active, 1_100L, 0);
        assertEquals(List.of(third, first), secondPlan.candidates());
        assertTrue(autonomy.claim(secondPlan));

        Autonomy.Plan noPathBudget = autonomy.planCycle(active, 1_200L, 1);
        assertTrue(noPathBudget.candidates().isEmpty());
        assertFalse(autonomy.claim(firstPlan));
    }

    @Test
    void pauseBackoffDeactivateAndForgetUseConfiguredSeconds() throws Exception {
        Autonomy autonomy = new Autonomy(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                """), new RoutineRegistry());
        UUID id = uuid(1);

        autonomy.pause(id, 10_000L);
        assertTrue(autonomy.paused(id, 10_000L));
        assertTrue(autonomy.paused(id, 11_999L));
        assertFalse(autonomy.paused(id, 12_000L));

        autonomy.finished(id, false, 10_000L);
        assertTrue(autonomy.backedOff(id, 11_999L));
        assertFalse(autonomy.backedOff(id, 12_000L));
        autonomy.finished(id, false, 12_000L);
        assertTrue(autonomy.backedOff(id, 15_999L));
        assertFalse(autonomy.backedOff(id, 16_000L));

        autonomy.finished(id, true, 16_000L);
        assertFalse(autonomy.backedOff(id, 16_000L));
        autonomy.finished(id, false, 20_000L);
        assertTrue(autonomy.backedOff(id, 21_999L));
        assertFalse(autonomy.backedOff(id, 22_000L));

        autonomy.deactivate(id, 30_000L);
        assertTrue(autonomy.paused(id, 30_000L));
        assertFalse(autonomy.paused(id, 32_000L));

        autonomy.pause(id, 40_000L);
        autonomy.finished(id, false, 40_000L);
        autonomy.forget(id);
        assertFalse(autonomy.paused(id, 40_000L));
        assertFalse(autonomy.backedOff(id, 40_000L));
    }

    @Test
    void temporaryGroupTracksAcceptedIdentifiersWithoutTouchingPersistence() throws Exception {
        Autonomy autonomy = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                """), new RoutineRegistry());
        UUID id = uuid(1);
        Citizen wanderer = new Citizen(id, "Wanderer1", false, List.of(), "", 0f, 0f, 0, 0f);
        Citizen normal = new Citizen(uuid(2), "Alice", false, List.of(), "", 0f, 0f, 0, 0f);

        autonomy.accepted(List.of(wanderer), 1_000L);
        assertTrue(autonomy.temporary(id));
        assertFalse(autonomy.temporary(normal.id()));
        assertTrue(autonomy.firstShowAllowed(normal));
        assertFalse(autonomy.firstShowAllowed(wanderer));

        List<UUID> expired = autonomy.expired(2_000L, new CitizenIndex());
        assertEquals(List.of(id), expired);
        assertTrue(autonomy.temporary(id));

        autonomy.forget(id);
        assertFalse(autonomy.temporary(id));
    }

    @Test
    void minuteOfDayNormalizesGameTimeHours() {
        assertEquals(0, Autonomy.minuteOfDay(0f));
        assertEquals(750, Autonomy.minuteOfDay(12.5f));
        assertEquals(1_439, Autonomy.minuteOfDay(23.999f));
        assertEquals(0, Autonomy.minuteOfDay(24f));
        assertEquals(1_380, Autonomy.minuteOfDay(-1f));
        assertEquals(0, Autonomy.minuteOfDay(Float.NaN));
    }

    @Test
    void factoryCreatesNullWhenDisabledAndKeepsModeMatrix() throws Exception {
        assertNull(Autonomy.create(null, new RoutineRegistry()));
        assertNull(Autonomy.create(yaml("autonomy:\n  enabled: true"), null));
        assertNull(Autonomy.create(yaml("""
                autonomy:
                  enabled: false
                  schedules:
                    Alice:
                      - from: "24:00"
                        steps:
                          - move: [1, 0, 0]
                population:
                  enabled: false
                """), new RoutineRegistry()));

        Autonomy populationOnly = Autonomy.create(yaml("""
                autonomy:
                  enabled: false
                  radius: 12
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                  pauseSeconds: 2
                  schedules:
                    Alice:
                      - from: "24:00"
                        steps:
                          - move: [1, 0, 0]
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(populationOnly);
        assertFalse(populationOnly.routinesEnabled());
        assertTrue(populationOnly.populationEnabled());
        assertTrue(populationOnly.enabled());
        assertEquals(12, populationOnly.radius());
        assertEquals(2, populationOnly.decisions());
        assertEquals(1, populationOnly.maxPaths());
        assertEquals(100L, populationOnly.intervalMillis());
        assertEquals(2, populationOnly.pauseSeconds());

        assertThrows(IllegalArgumentException.class, () -> Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - from: "24:00"
                        steps:
                          - move: [1, 0, 0]
                """), new RoutineRegistry()));

        Autonomy routinesOnly = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertNotNull(routinesOnly);
        assertTrue(routinesOnly.routinesEnabled());
        assertFalse(routinesOnly.populationEnabled());

        Autonomy both = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(both);
        assertTrue(both.routinesEnabled());
        assertTrue(both.populationEnabled());
    }

    @Test
    void populationOnlySkipsSupplierAndFiltersTrackedIdsBeforeBudget() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: false
                  decisions: 1
                  maxPaths: 1
                  intervalMillis: 100
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID first = uuid(1);
        UUID second = uuid(2);
        UUID third = uuid(3);
        Citizen firstWanderer = new Citizen(first, "Wanderer1", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen secondWanderer = new Citizen(second, "Wanderer2", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen thirdWanderer = new Citizen(third, "Wanderer3", false, List.of(), "",
                0f, 0f, 0, 0f);
        autonomy.accepted(List.of(firstWanderer, secondWanderer, thirdWanderer), 1_000L);
        Supplier<List<UUID>> allActive = () -> {
            throw new AssertionError("Population-only planning must not call allActive");
        };

        Autonomy.Plan plan = autonomy.planCycle(allActive,
                id -> id.equals(second) || id.equals(third), 1_000L, 0);

        assertEquals(2, plan.sourceSize());
        assertEquals(List.of(second), plan.candidates());
    }

    @Test
    void populationOnlyUsesSharedSettingsAndClaimsEmptyCycle() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: false
                  radius: 12
                  decisions: 1
                  maxPaths: 1
                  intervalMillis: 100
                  pauseSeconds: 2
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        assertFalse(autonomy.routinesEnabled());
        assertTrue(autonomy.populationEnabled());
        assertTrue(autonomy.enabled());
        assertEquals(12, autonomy.radius());
        assertEquals(1, autonomy.decisions());
        assertEquals(1, autonomy.maxPaths());
        assertEquals(100L, autonomy.intervalMillis());
        assertEquals(2, autonomy.pauseSeconds());
        UUID id = uuid(1);
        Citizen wanderer = new Citizen(id, "Wanderer1", false, List.of(), "", 0f, 0f, 0, 0f);
        autonomy.accepted(List.of(wanderer), 1_000L);
        Supplier<List<UUID>> allActive = () -> {
            throw new AssertionError("Population-only planning must not call allActive");
        };

        Autonomy.Plan plan = autonomy.planCycle(allActive, candidate -> true, 1_000L, 1);

        assertNotNull(plan);
        assertTrue(plan.candidates().isEmpty());
        assertTrue(autonomy.claim(plan));
        assertFalse(autonomy.due(1_000L));
        assertFalse(autonomy.due(1_099L));
        assertTrue(autonomy.due(1_100L));
        autonomy.pause(id, 2_000L);
        assertTrue(autonomy.paused(id, 3_999L));
        assertFalse(autonomy.paused(id, 4_000L));
    }

    @Test
    void fairRotationForTwoIdsCompetingForOneSlot() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID first = uuid(1);
        UUID second = uuid(2);
        Supplier<List<UUID>> allActive = () -> List.of(first, second);
        Predicate<UUID> active = id -> true;

        Autonomy.Plan firstPlan = autonomy.planCycle(allActive, active, 1_000L, 0);
        assertEquals(List.of(first, second), firstPlan.candidates());
        assertTrue(autonomy.claim(firstPlan));
        autonomy.started(firstPlan, 0);
        Autonomy.Plan secondPlan = autonomy.planCycle(allActive, active, 1_100L, 0);
        assertEquals(List.of(second, first), secondPlan.candidates());
        assertTrue(autonomy.claim(secondPlan));
        autonomy.started(secondPlan, 0);
        Autonomy.Plan thirdPlan = autonomy.planCycle(allActive, active, 1_200L, 0);
        assertEquals(List.of(first, second), thirdPlan.candidates());
    }

    @Test
    void staleStartedDoesNotOverwriteNewerClaimedRotation() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID first = uuid(1);
        UUID second = uuid(2);
        UUID third = uuid(3);
        Supplier<List<UUID>> allActive = () -> List.of(first, second, third);
        Predicate<UUID> active = id -> true;

        Autonomy.Plan firstPlan = autonomy.planCycle(allActive, active, 1_000L, 0);
        assertTrue(autonomy.claim(firstPlan));
        autonomy.started(firstPlan, 0);
        Autonomy.Plan secondPlan = autonomy.planCycle(allActive, active, 1_100L, 0);
        assertEquals(List.of(second, third), secondPlan.candidates());
        assertTrue(autonomy.claim(secondPlan));
        autonomy.started(firstPlan, 0);
        Autonomy.Plan thirdPlan = autonomy.planCycle(allActive, active, 1_200L, 0);
        assertEquals(List.of(first, second), thirdPlan.candidates());
    }

    @Test
    void routinesPlanWhileFullAndPermitActionButWaitWithMove() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        List<String> executed = new ArrayList<>();
        registry.registerAction(new Object(), "test:a", npc -> {
            executed.add("test:a");
            return true;
        });
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                  maxPaths: 1
                  schedules:
                    Bob:
                      - loop: false
                        steps:
                          - action: "test:a"
                          - move: [2, 0, 0]
                """), registry);
        assertNotNull(autonomy);
        Citizen bob = new Citizen(uuid(2), "Bob", false, List.of(), "", 0f, 0f, 0, 0f);

        Autonomy.Plan plan = autonomy.planCycle(() -> List.of(bob.id()), id -> true,
                1_000L, 1);
        assertEquals(List.of(bob.id()), plan.candidates());
        assertTrue(autonomy.claim(plan));
        assertNull(autonomy.routineTarget(bob, 12 * 60, 1_000L, false));
        assertEquals(List.of("test:a"), executed);
        assertNull(autonomy.routineTarget(bob, 12 * 60, 1_000L, false));
        assertEquals(new Routines.Target(2, 0),
                autonomy.routineTarget(bob, 12 * 60, 1_500L, true));
    }

    @Test
    void failedRoutineMoveUsesRoutineBackoffAndTransitionsToNextInterval() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 60
                  schedules:
                    Alice:
                      - from: "08:00"
                        until: "18:00"
                        steps:
                          - move: [1, 0, 0]
                      - from: "18:00"
                        until: "08:00"
                        steps:
                          - move: [2, 0, 0]
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        Citizen alice = new Citizen(uuid(1), "Alice", false, List.of(), "", 0f, 0f, 0, 0f);
        UUID id = alice.id();
        long start = 60_000L;

        assertEquals(new Routines.Target(1, 0),
                autonomy.routineTarget(alice, 17 * 60 + 59, start, true));
        autonomy.finished(id, false, start);
        assertFalse(autonomy.backedOff(id, start));
        assertNull(autonomy.routineTarget(alice, 17 * 60 + 59, start + 500L, true));
        assertFalse(autonomy.backedOff(id, start + 500L));
        assertEquals(new Routines.Target(2, 0),
                autonomy.routineTarget(alice, 18 * 60, start + 500L, true));
    }

    @Test
    void occupiedFullCyclesPreservePathCursorForNextFreePlan() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: false
                  decisions: 1
                  maxPaths: 1
                  intervalMillis: 100
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID first = uuid(1);
        UUID second = uuid(2);
        Citizen firstWanderer = new Citizen(first, "Wanderer1", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen secondWanderer = new Citizen(second, "Wanderer2", false, List.of(), "",
                0f, 0f, 0, 0f);
        autonomy.accepted(List.of(firstWanderer, secondWanderer), 1_000L);
        Supplier<List<UUID>> unused = () -> {
            throw new AssertionError("Population-only planning must not call allActive");
        };
        Predicate<UUID> active = id -> true;

        Autonomy.Plan free = autonomy.planCycle(unused, active, 1_000L, 0, true);
        assertEquals(List.of(first), free.candidates());
        assertTrue(autonomy.claim(free));
        autonomy.started(free, 0);

        Autonomy.Plan occupiedFirst = autonomy.planCycle(unused, active, 1_100L, 1, true);
        assertEquals(List.of(first), occupiedFirst.candidates());
        assertTrue(autonomy.claim(occupiedFirst));
        Autonomy.Plan occupiedSecond = autonomy.planCycle(unused, active, 1_200L, 1, true);
        assertEquals(List.of(second), occupiedSecond.candidates());
        assertTrue(autonomy.claim(occupiedSecond));

        Autonomy.Plan nextFree = autonomy.planCycle(unused, active, 1_300L, 0, true);
        assertEquals(List.of(second), nextFree.candidates());
        assertTrue(autonomy.claim(nextFree));
        autonomy.started(nextFree, 0);
        Autonomy.Plan afterStart = autonomy.planCycle(unused, active, 1_400L, 1, true);
        assertEquals(List.of(first), afterStart.candidates());
    }

    @Test
    void temporaryProfileScheduleFallbackTracksBackoffAndInterrupt() throws Exception {
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                  decisions: 1
                  maxPaths: 1
                  pauseSeconds: 2
                  intervalMillis: 100
                population:
                  enabled: true
                personalities:
                  profiles:
                    test:routine:
                      schedule:
                        - loop: false
                          steps:
                            - move: [1, 0, 0]
                            - move: [2, 0, 0]
                    test:wander:
                      wanderIntervalSeconds: 5
                  bindings:
                    Wanderer1: test:routine
                    Wanderer2: test:wander
                """);
        RoutineRegistry registry = new RoutineRegistry();
        Autonomy autonomy = Autonomy.create(root, registry);
        assertNotNull(autonomy);
        Personalities personalities = new Personalities(root, true);
        UUID id = uuid(1);
        Citizen temporary = new Citizen(id, "Wanderer1", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen wanderOnly = new Citizen(uuid(2), "Wanderer2", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen normal = new Citizen(uuid(3), "Alice", false, List.of(), "",
                0f, 0f, 0, 0f);
        Personalities.Profile routineProfile = personalities.resolve(temporary, false);
        Personalities.Profile wanderProfile = personalities.resolve(wanderOnly, false);
        assertNotNull(routineProfile);
        assertNotNull(wanderProfile);
        autonomy.accepted(List.of(temporary, wanderOnly), 1_000L);

        assertTrue(autonomy.scheduled(temporary, routineProfile));
        assertFalse(autonomy.scheduled(wanderOnly, wanderProfile));
        assertFalse(autonomy.scheduled(normal, routineProfile));
        assertFalse(autonomy.scheduled(normal, null));
        assertNull(autonomy.routineTarget(normal, 12 * 60, 1_000L, true, routineProfile));

        assertEquals(new Routines.Target(1, 0),
                autonomy.routineTarget(temporary, 12 * 60, 1_000L, true, routineProfile));
        assertNull(autonomy.routineTarget(temporary, 12 * 60, 1_000L, true, routineProfile));
        autonomy.finished(id, true, 1_000L);
        assertEquals(new Routines.Target(2, 0),
                autonomy.routineTarget(temporary, 12 * 60, 1_100L, true, routineProfile));
        autonomy.finished(id, false, 1_100L);
        assertFalse(autonomy.backedOff(id, 1_100L));
        assertFalse(autonomy.backedOff(id, 1_200L));
        assertNull(autonomy.routineTarget(temporary, 12 * 60, 1_200L, true, routineProfile));
        assertEquals(new Routines.Target(2, 0),
                autonomy.routineTarget(temporary, 12 * 60, 3_100L, true, routineProfile));

        autonomy.pause(id, 3_200L);
        assertTrue(autonomy.paused(id, 3_200L));
        autonomy.interrupt(id);
        assertTrue(autonomy.paused(id, 3_200L));
        assertTrue(autonomy.temporary(id));
        assertFalse(autonomy.backedOff(id, 3_200L));
        assertEquals(new Routines.Target(1, 0),
                autonomy.routineTarget(temporary, 12 * 60, 3_200L, true, routineProfile));

        autonomy.forget(id);
        assertFalse(autonomy.temporary(id));
        assertFalse(autonomy.paused(id, 3_200L));
    }

    @Test
    void scheduledRequiresConfiguredOrProfileScheduleWhenRoutinesEnabled() throws Exception {
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: true
                  schedules:
                    Alice:
                      - steps:
                          - move: [1, 0, 0]
                personalities:
                  profiles:
                    test:routine:
                      schedule:
                        - steps:
                            - move: [1, 0, 0]
                  bindings:
                    Bob: test:routine
                """);
        Autonomy autonomy = Autonomy.create(root, new RoutineRegistry());
        assertNotNull(autonomy);
        Personalities personalities = new Personalities(root, true);
        Citizen alice = new Citizen(uuid(1), "Alice", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen bob = new Citizen(uuid(2), "Bob", false, List.of(), "",
                0f, 0f, 0, 0f);
        Personalities.Profile bobProfile = personalities.resolve(bob, false);
        assertNotNull(bobProfile);

        assertTrue(autonomy.scheduled(alice, null));
        assertFalse(autonomy.scheduled(bob, null));
        assertTrue(autonomy.scheduled(bob, bobProfile));
        assertEquals(new Routines.Target(1, 0),
                autonomy.routineTarget(bob, 12 * 60, 1_000L, true, bobProfile));
    }

    @Test
    void profileWanderIntervalThrottlesAttemptsAndCleansTiming() throws Exception {
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                  pauseSeconds: 2
                population:
                  enabled: true
                personalities:
                  profiles:
                    test:paused:
                      wanderIntervalSeconds: 5
                    test:old:
                      wanderIntervalSeconds: 0
                  bindings:
                    Wanderer1: test:paused
                    Wanderer2: test:old
                """);
        Autonomy autonomy = Autonomy.create(root, new RoutineRegistry());
        assertNotNull(autonomy);
        Personalities personalities = new Personalities(root, true);
        UUID firstId = uuid(1);
        UUID secondId = uuid(2);
        Citizen first = new Citizen(firstId, "Wanderer1", false, List.of(), "",
                0f, 0f, 0, 0f);
        Citizen second = new Citizen(secondId, "Wanderer2", false, List.of(), "",
                0f, 0f, 0, 0f);
        Personalities.Profile pausedProfile = personalities.resolve(first, false);
        Personalities.Profile oldProfile = personalities.resolve(second, false);
        assertNotNull(pausedProfile);
        assertNotNull(oldProfile);
        assertEquals(5_000L, pausedProfile.wanderIntervalMillis());
        assertEquals(0L, oldProfile.wanderIntervalMillis());
        autonomy.accepted(List.of(first, second), 1_000L);

        assertNull(autonomy.populationTarget(first, 1_000L, pausedProfile));
        assertTrue(autonomy.wanderPaused(firstId, 5_999L, 5_000L));
        assertFalse(autonomy.wanderPaused(firstId, 6_000L, 5_000L));
        assertNull(autonomy.populationTarget(first, 2_000L, pausedProfile));
        assertTrue(autonomy.wanderPaused(firstId, 5_999L, 5_000L));
        assertNull(autonomy.populationTarget(first, 6_000L, pausedProfile));
        assertTrue(autonomy.wanderPaused(firstId, 10_999L, 5_000L));
        assertFalse(autonomy.wanderPaused(firstId, 11_000L, 5_000L));

        autonomy.pause(firstId, 6_100L);
        assertTrue(autonomy.paused(firstId, 6_100L));
        autonomy.interrupt(firstId);
        assertFalse(autonomy.wanderPaused(firstId, 6_100L, 5_000L));
        assertTrue(autonomy.paused(firstId, 6_100L));
        assertTrue(autonomy.temporary(firstId));
        assertNull(autonomy.populationTarget(first, 6_200L, pausedProfile));
        assertTrue(autonomy.wanderPaused(firstId, 6_200L, 5_000L));
        autonomy.forget(firstId);
        assertFalse(autonomy.temporary(firstId));
        assertFalse(autonomy.wanderPaused(firstId, 6_200L, 5_000L));
        assertFalse(autonomy.paused(firstId, 6_100L));

        assertNull(autonomy.populationTarget(second, 7_000L, oldProfile));
        assertFalse(autonomy.wanderPaused(secondId, 7_000L, 5_000L));
        assertNull(autonomy.populationTarget(second, 7_000L, oldProfile));
        assertFalse(autonomy.wanderPaused(secondId, 7_000L, 5_000L));
    }

    private static UUID uuid(long value) {
        return new UUID(0x100L, value);
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }
}
