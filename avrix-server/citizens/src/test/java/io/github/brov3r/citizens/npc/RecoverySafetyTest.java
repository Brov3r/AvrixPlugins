package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoverySafetyTest {

    @Test
    void failedShelterRetriesAreBoundedWithBackoffAndStopAfterLimit() {
        UUID id = uuid(1);
        Harness harness = new Harness();
        harness.safe = false;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 0, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        assertIdle(recovery.decide(npc, settings, 0L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 999L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 1000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 1999L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 2000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 3000L, false, false, true));
        assertEquals(4, harness.findCalls);

        // The fourth failure doubles the retry interval to two seconds.
        assertIdle(recovery.decide(npc, settings, 4999L, false, false, true));
        assertEquals(4, harness.findCalls);
        assertIdle(recovery.decide(npc, settings, 5000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 7000L, false, false, true));
        assertEquals(6, harness.findCalls);
        assertEquals(List.of(0, 1, 2, 0, 1, 2), harness.findAttempts);

        assertIdle(recovery.decide(npc, settings, 9000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 100_000L, false, false, true));
        assertEquals(6, harness.findCalls);
    }

    @Test
    void damagePreservesShelterAttemptRetryDelayAndActiveRouteProgress() {
        SurvivalRules.Healing settings = healing(true, 50, 20, 0, 1000, 5000);

        UUID waitingId = uuid(2);
        Harness waiting = new Harness();
        waiting.safe = false;
        waiting.attempt0 = null;
        waiting.attempt1 = new Routines.Target(7, 7);
        Recovery waitingRecovery = waiting.recovery();
        Citizen waitingNpc = citizen(waitingId, 40, 2f, 3f);

        assertIdle(waitingRecovery.decide(waitingNpc, settings, 0L, false, false, true));
        waitingRecovery.hurt(waitingId, 500L);
        Recovery.Decision resumed = waitingRecovery.decide(waitingNpc, settings, 1000L,
                false, false, true);
        assertEquals(new Routines.Target(7, 7), resumed.target());
        assertEquals(List.of(0, 1), waiting.findAttempts);

        UUID routeId = uuid(3);
        Harness route = new Harness();
        route.safe = false;
        route.attempt0 = new Routines.Target(5, 5);
        route.attempt1 = new Routines.Target(6, 6);
        Recovery routeRecovery = route.recovery();
        Citizen routeNpc = citizen(routeId, 40, 2f, 3f);

        Recovery.Decision started = routeRecovery.decide(routeNpc, settings, 0L,
                false, false, true);
        assertEquals(new Routines.Target(5, 5), started.target());
        routeRecovery.hurt(routeId, 100L);

        assertIdle(routeRecovery.decide(routeNpc, settings, 200L, false, false, true));
        assertEquals(1, route.findCalls);
        Recovery.Decision next = routeRecovery.decide(routeNpc, settings, 1200L,
                false, false, true);
        assertEquals(new Routines.Target(6, 6), next.target());
        assertEquals(List.of(0, 1), route.findAttempts);
    }

    @Test
    void cancelAlwaysResetsShelterRouteAndAttemptProgress() {
        SurvivalRules.Healing settings = healing(true, 50, 20, 0, 1000, 5000);
        UUID id = uuid(7);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = new Routines.Target(5, 5);
        Recovery recovery = harness.recovery();
        Citizen npc = citizen(id, 40, 2f, 3f);

        Recovery.Decision started = recovery.decide(npc, settings, 0L,
                false, false, true);
        assertEquals(new Routines.Target(5, 5), started.target());
        recovery.cancel(id);
        Recovery.Decision restarted = recovery.decide(npc, settings, 10L,
                false, false, true);
        assertEquals(new Routines.Target(5, 5), restarted.target());
        assertEquals(List.of(0, 0), harness.findAttempts);

        UUID waitingId = uuid(8);
        Harness waiting = new Harness();
        waiting.safe = false;
        waiting.attempt0 = null;
        waiting.attempt1 = new Routines.Target(7, 7);
        Recovery waitingRecovery = waiting.recovery();
        Citizen waitingNpc = citizen(waitingId, 40, 2f, 3f);

        assertIdle(waitingRecovery.decide(waitingNpc, settings, 0L, false, false, true));
        waitingRecovery.cancel(waitingId);
        Recovery.Decision fresh = waitingRecovery.decide(waitingNpc, settings, 10L,
                false, false, true);
        assertNull(fresh.target());
        assertEquals(List.of(0, 0), waiting.findAttempts);
    }

    @Test
    void exhaustedShelterRetriesAgainAfterPositionOrFloorChange() {
        SurvivalRules.Healing settings = healing(true, 50, 20, 0, 1000, 5000);

        UUID movingId = uuid(9);
        Harness moving = new Harness();
        moving.safe = false;
        Recovery movingRecovery = moving.recovery();
        Citizen movingNpc = citizen(movingId, 40, 2f, 3f);
        failSixShelterAttempts(movingRecovery, moving, movingNpc, settings);
        assertIdle(movingRecovery.decide(movingNpc, settings, 9000L, false, false, true));
        assertEquals(6, moving.findCalls);

        Citizen nearby = citizen(movingId, 40, 3f, 3f);
        assertIdle(movingRecovery.decide(nearby, settings, 9010L, false, false, true));
        assertEquals(6, moving.findCalls);

        Citizen moved = citizen(movingId, 40, 6f, 3f);
        assertIdle(movingRecovery.decide(moved, settings, 9020L, false, false, true));
        assertEquals(7, moving.findCalls);
        assertEquals(Integer.valueOf(0), moving.findAttempts.get(6));

        UUID floorId = uuid(10);
        Harness floor = new Harness();
        floor.safe = false;
        Recovery floorRecovery = floor.recovery();
        Citizen floorNpc = citizen(floorId, 40, 2f, 3f);
        failSixShelterAttempts(floorRecovery, floor, floorNpc, settings);
        assertIdle(floorRecovery.decide(floorNpc, settings, 9000L, false, false, true));
        assertEquals(6, floor.findCalls);

        Citizen upstairs = citizen(floorId, 40, 2f, 3f, 1);
        assertIdle(floorRecovery.decide(upstairs, settings, 9010L, false, false, true));
        assertEquals(7, floor.findCalls);
    }

    @Test
    void exhaustedShelterRetriesAgainAfterLongCooldownWithoutMoving() {
        UUID id = uuid(11);
        Harness harness = new Harness();
        harness.safe = false;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 0, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        failSixShelterAttempts(recovery, harness, npc, settings);
        assertIdle(recovery.decide(npc, settings, 9000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 126_999L, false, false, true));
        assertEquals(6, harness.findCalls);

        assertIdle(recovery.decide(npc, settings, 127_000L, false, false, true));
        assertEquals(7, harness.findCalls);
        assertEquals(Integer.valueOf(0), harness.findAttempts.get(6));
    }

    @Test
    void dangerDoesNotStartShelterDetourOrTreatment() {
        UUID id = uuid(4);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = new Routines.Target(4, 4);
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        Recovery.Decision decision = recovery.decide(npc, settings, 0L,
                true, false, true);

        assertBusy(decision);
        assertEquals(0, harness.findCalls);
        assertEquals(0, harness.animationCalls);
        assertFalse(recovery.treating(id));
    }

    @Test
    void missingOwnProjectionPreventsTreatmentStartUntilRestored() {
        UUID id = uuid(5);
        Harness harness = new Harness();
        harness.projection = null;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        assertBusy(recovery.decide(npc, settings, 100L, false, false, true));
        assertEquals(0, harness.animationCalls);
        assertFalse(recovery.treating(id));

        harness.projection = new Object();
        assertBusy(recovery.decide(npc, settings, 101L, false, false, true));
        assertEquals(1, harness.animationCalls);
        assertTrue(recovery.treating(id));
        harness.callbacks.get(0).run();
        Recovery.Decision healed = recovery.decide(npc, settings, 1101L,
                false, false, true);
        assertEquals(20, healed.healed());
    }

    @Test
    void healthyCitizenAbandonsShelterRouteWithoutNewDetourOrScan() {
        UUID id = uuid(6);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = new Routines.Target(4, 4);
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen hurt = citizen(id, 40, 2f, 3f);

        Recovery.Decision shelter = recovery.decide(hurt, settings, 0L,
                false, false, true);
        assertEquals(new Routines.Target(4, 4), shelter.target());
        int safeCalls = harness.safeCalls;

        Citizen healthy = citizen(id, 51, 2f, 3f);
        assertIdle(recovery.decide(healthy, settings, 10L, false, false, true));
        assertIdle(recovery.decide(healthy, settings, 20L, false, false, true));
        assertEquals(1, harness.findCalls);
        assertEquals(safeCalls, harness.safeCalls);
        assertEquals(0, harness.animationCalls);
    }

    private static void failSixShelterAttempts(Recovery recovery, Harness harness,
                                                Citizen npc, SurvivalRules.Healing settings) {
        assertIdle(recovery.decide(npc, settings, 0L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 1000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 2000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 3000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 5000L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 7000L, false, false, true));
        assertEquals(6, harness.findCalls);
    }

    private static void assertIdle(Recovery.Decision decision) {
        assertNotNull(decision);
        assertFalse(decision.busy());
        assertNull(decision.target());
        assertEquals(0, decision.healed());
    }

    private static void assertBusy(Recovery.Decision decision) {
        assertNotNull(decision);
        assertTrue(decision.busy());
        assertNull(decision.target());
        assertEquals(0, decision.healed());
    }

    private static SurvivalRules.Healing healing(boolean enabled, int threshold, int amount,
                                                 int delayMillis, int durationMillis,
                                                 int cooldownMillis) {
        return new SurvivalRules.Healing(enabled, threshold, amount, 4, 8,
                delayMillis, durationMillis, cooldownMillis);
    }

    private static Citizen citizen(UUID id, int health, float x, float y) {
        return citizen(id, health, x, y, 0);
    }

    private static Citizen citizen(UUID id, int health, float x, float y, int z) {
        return new Citizen(id, "Victor", false, List.of(), "", x, y, z, 0.5f,
                Gait.WALK, false, true, health, List.of());
    }

    private static UUID uuid(int value) {
        return new UUID(0L, value);
    }

    private static final class Harness {
        private boolean safe = true;
        private int safeCalls;
        private int findCalls;
        private final List<Integer> findAttempts = new ArrayList<>();
        private Routines.Target attempt0;
        private Routines.Target attempt1;
        private Routines.Target attempt2;
        private Object projection = new Object();
        private int animationCalls;
        private final List<Runnable> callbacks = new ArrayList<>();

        private Recovery recovery() {
            return new Recovery(
                    (npc, radius) -> {
                        safeCalls++;
                        return safe;
                    },
                    (npc, radius, attempt) -> {
                        findCalls++;
                        findAttempts.add(attempt);
                        return switch (attempt) {
                            case 0 -> attempt0;
                            case 1 -> attempt1;
                            case 2 -> attempt2;
                            default -> throw new AssertionError(
                                    "Attempt outside 0..2: " + attempt);
                        };
                    },
                    id -> projection,
                    (id, activity, durationMillis, now, completed) -> {
                        animationCalls++;
                        if (activity != CitizenActivity.BANDAGE) {
                            throw new AssertionError("Unexpected activity: " + activity);
                        }
                        callbacks.add(completed);
                        return true;
                    },
                    id -> true);
        }
    }
}
