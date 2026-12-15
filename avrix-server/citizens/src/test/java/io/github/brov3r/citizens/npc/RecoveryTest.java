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

class RecoveryTest {

    @Test
    void onlyHurtMortalCitizensPerformShelterScansAndTreatment() {
        UUID id = uuid(1);
        Harness harness = new Harness();
        harness.safe = false;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);

        assertIdle(recovery.decide(citizen(id, 51, 2f, 3f), settings,
                0L, false, false, true));
        assertEquals(0, harness.safeCalls);
        assertEquals(0, harness.findCalls);
        assertEquals(0, harness.animationCalls);
        assertFalse(recovery.treating(id));

        assertIdle(recovery.decide(citizen(id, 10, 2f, 3f).withMortal(false), settings,
                1000L, false, false, true));
        assertEquals(0, harness.safeCalls);
        assertEquals(0, harness.findCalls);

        assertIdle(recovery.decide(citizen(id, 10, 2f, 3f),
                healing(false, 50, 20, 100, 1000, 5000), 2000L, false, false, true));
        assertEquals(0, harness.safeCalls);
        assertEquals(0, harness.findCalls);
        assertEquals(0, harness.animationCalls);

        assertIdle(recovery.decide(null, settings, 3000L, false, false, true));
        assertIdle(recovery.decide(citizen(id, 10, 2f, 3f), null,
                4000L, false, false, true));
        assertEquals(0, harness.safeCalls);
    }

    @Test
    void successfulBandageHealsOnceAfterCompletionAndCooldownAllowsRepeat() {
        UUID id = uuid(2);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);
        recovery.hurt(id, 0L);

        assertBusy(recovery.decide(npc, settings, 99L, false, false, true));
        assertEquals(0, harness.animationCalls);
        assertFalse(recovery.treating(id));

        assertBusy(recovery.decide(npc, settings, 100L, false, false, true));
        assertEquals(1, harness.animationCalls);
        assertEquals(CitizenActivity.BANDAGE, harness.lastActivity);
        assertEquals(1000L, harness.lastDuration);
        assertEquals(100L, harness.lastNow);
        assertEquals(2, harness.safeCalls);
        assertEquals(4, harness.lastSafeRadius);
        assertTrue(recovery.treating(id));

        // The animation is still running and cannot grant a heal even after its duration.
        assertBusy(recovery.decide(npc, settings, 5000L, false, false, true));
        assertEquals(0, recovery.decide(npc, settings, 5000L, false, false, true).healed());

        // A premature callback does not allow an early heal.
        harness.callbacks.get(0).run();
        assertBusy(recovery.decide(npc, settings, 500L, false, false, true));
        assertTrue(recovery.treating(id));

        Recovery.Decision healed = recovery.decide(npc, settings, 5000L,
                false, false, true);
        assertTrue(healed.busy());
        assertNull(healed.target());
        assertEquals(20, healed.healed());
        assertFalse(recovery.treating(id));

        assertBusy(recovery.decide(npc, settings, 5000L, false, false, true));
        assertEquals(1, harness.animationCalls);

        // Cancellation and a new hit must not bypass the active cooldown.
        recovery.hurt(id, 6000L);
        recovery.cancel(id);
        assertBusy(recovery.decide(npc, settings, 6100L, false, false, true));
        assertEquals(1, harness.animationCalls);

        Recovery.Decision restarted = recovery.decide(npc, settings, 10000L,
                false, false, true);
        assertBusy(restarted);
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));

        harness.callbacks.get(1).run();
        Recovery.Decision secondHeal = recovery.decide(npc, settings, 11000L,
                false, false, true);
        assertEquals(20, secondHeal.healed());
        assertFalse(recovery.treating(id));
    }

    @Test
    void newHitAndDangerInterruptAttemptsAndRestartQuietWindow() {
        UUID id = uuid(3);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        Runnable first = harness.callbacks.get(0);
        assertTrue(recovery.treating(id));

        recovery.hurt(id, 200L);
        assertFalse(recovery.treating(id));
        first.run();
        assertBusy(recovery.decide(npc, settings, 299L, false, false, true));
        assertEquals(1, harness.animationCalls);

        assertBusy(recovery.decide(npc, settings, 300L, false, false, true));
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));
        first.run();
        assertBusy(recovery.decide(npc, settings, 2000L, false, false, true));
        assertEquals(0, recovery.decide(npc, settings, 2000L,
                false, false, true).healed());
        assertTrue(recovery.treating(id));

        assertBusy(recovery.decide(npc, settings, 2100L, true, false, true));
        assertFalse(recovery.treating(id));
        harness.callbacks.get(1).run();
        assertBusy(recovery.decide(npc, settings, 2199L, false, false, true));
        assertEquals(2, harness.animationCalls);

        assertBusy(recovery.decide(npc, settings, 2200L, false, false, true));
        assertEquals(3, harness.animationCalls);
        harness.callbacks.get(2).run();
        Recovery.Decision healed = recovery.decide(npc, settings, 3200L,
                false, false, true);
        assertEquals(20, healed.healed());
    }

    @Test
    void positionChangeCancelAndStaleCallbackNeverCreditTheOldAttempt() {
        UUID id = uuid(4);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        Runnable first = harness.callbacks.get(0);

        Citizen moved = citizen(id, 40, 3f, 3f);
        assertBusy(recovery.decide(moved, settings, 200L, false, false, true));
        assertFalse(recovery.treating(id));
        first.run();

        assertBusy(recovery.decide(moved, settings, 300L, false, false, true));
        assertEquals(2, harness.animationCalls);
        Runnable second = harness.callbacks.get(1);

        recovery.cancel(id);
        assertFalse(recovery.treating(id));
        second.run();

        assertBusy(recovery.decide(moved, settings, 400L, false, false, true));
        assertEquals(3, harness.animationCalls);
        Runnable third = harness.callbacks.get(2);
        third.run();
        Recovery.Decision healed = recovery.decide(moved, settings, 1400L,
                false, false, true);
        assertEquals(20, healed.healed());
        assertFalse(recovery.treating(id));
    }

    @Test
    void expiredCallbackOfSupersededAttemptDoesNotCompleteCurrentAttempt() {
        UUID id = uuid(5);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        Runnable first = harness.callbacks.get(0);
        recovery.cancel(id);
        assertBusy(recovery.decide(npc, settings, 200L, false, false, true));
        assertEquals(2, harness.animationCalls);
        Runnable second = harness.callbacks.get(1);

        first.run();
        assertBusy(recovery.decide(npc, settings, 2000L, false, false, true));
        assertEquals(0, recovery.decide(npc, settings, 2000L,
                false, false, true).healed());
        assertTrue(recovery.treating(id));

        second.run();
        Recovery.Decision healed = recovery.decide(npc, settings, 2000L,
                false, false, true);
        assertEquals(20, healed.healed());
    }

    @Test
    void lostProjectionInterruptsCompletedAttemptWithoutHealing() {
        UUID id = uuid(6);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        harness.callbacks.get(0).run();
        assertTrue(recovery.treating(id));

        harness.projection = null;
        Recovery.Decision decision = recovery.decide(npc, settings, 1100L,
                false, false, true);
        assertBusy(decision);
        assertEquals(0, decision.healed());
        assertFalse(recovery.treating(id));

        harness.projection = new Object();
        assertBusy(recovery.decide(npc, settings, 1100L, false, false, true));
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));
    }

    @Test
    void safetyIsCheckedAgainAfterAnimationBeforeHealing() {
        UUID id = uuid(7);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        harness.callbacks.get(0).run();
        assertTrue(recovery.treating(id));

        harness.safe = false;
        Routines.Target shelter = new Routines.Target(7, 8);
        harness.attempt0 = shelter;
        Recovery.Decision decision = recovery.decide(npc, settings, 1100L,
                false, false, true);
        assertTrue(decision.busy());
        assertEquals(0, decision.healed());
        assertEquals(shelter, decision.target());
        assertEquals(1, harness.findCalls);
        assertEquals(List.of(0), harness.findAttempts);
        assertEquals(8, harness.lastShelterRadius);
        assertFalse(recovery.treating(id));
    }

    @Test
    void failedAnimationStartIsNotTreatingAndCallbackRemainsStale() {
        UUID id = uuid(8);
        Harness harness = new Harness();
        harness.playing = false;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        assertBusy(recovery.decide(npc, settings, 100L, false, false, true));
        assertEquals(1, harness.animationCalls);
        assertFalse(recovery.treating(id));
        harness.callbacks.get(0).run();

        harness.playing = true;
        assertBusy(recovery.decide(npc, settings, 1100L, false, false, true));
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));
        harness.callbacks.get(1).run();
        Recovery.Decision healed = recovery.decide(npc, settings, 2100L,
                false, false, true);
        assertEquals(20, healed.healed());
    }

    @Test
    void shelterUsesThreeSequentialAttemptsWithBackoffAndKeepsOwnRoute() {
        UUID id = uuid(9);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = new Routines.Target(10, 10);
        harness.attempt1 = new Routines.Target(20, 20);
        harness.attempt2 = null;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 1000, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        assertBusy(recovery.decide(npc, settings, 0L, false, false, false));
        assertEquals(0, harness.findCalls);

        Recovery.Decision first = recovery.decide(npc, settings, 10L,
                false, false, true);
        assertTrue(first.busy());
        assertEquals(new Routines.Target(10, 10), first.target());
        assertEquals(0, first.healed());
        assertEquals(List.of(0), harness.findAttempts);
        assertEquals(8, harness.lastShelterRadius);

        assertBusy(recovery.decide(npc, settings, 20L, false, true, true));
        assertEquals(1, harness.findCalls);

        assertIdle(recovery.decide(npc, settings, 30L, false, false, true));
        assertEquals(1, harness.findCalls);
        assertIdle(recovery.decide(npc, settings, 1029L, false, false, true));
        assertEquals(1, harness.findCalls);

        Recovery.Decision second = recovery.decide(npc, settings, 1030L,
                false, false, true);
        assertEquals(new Routines.Target(20, 20), second.target());
        assertEquals(List.of(0, 1), harness.findAttempts);

        assertIdle(recovery.decide(npc, settings, 1040L, false, false, true));
        assertIdle(recovery.decide(npc, settings, 2040L, false, false, true));
        assertEquals(List.of(0, 1, 2), harness.findAttempts);
        assertIdle(recovery.decide(npc, settings, 3039L, false, false, true));
        assertEquals(3, harness.findCalls);

        Recovery.Decision retried = recovery.decide(npc, settings, 3040L,
                false, false, true);
        assertEquals(new Routines.Target(10, 10), retried.target());
        assertEquals(List.of(0, 1, 2, 0), harness.findAttempts);
    }

    @Test
    void pruneForgetAndClearDiscardOnlyRequestedRecoveryState() {
        UUID active = uuid(10);
        UUID gone = uuid(11);
        UUID cleared = uuid(12);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);

        recovery.hurt(active, 0L);
        recovery.hurt(gone, 0L);
        recovery.hurt(cleared, 0L);
        recovery.decide(citizen(active, 40, 2f, 3f), settings,
                100L, false, false, true);
        recovery.decide(citizen(gone, 40, 2f, 3f), settings,
                100L, false, false, true);
        recovery.decide(citizen(cleared, 40, 2f, 3f), settings,
                100L, false, false, true);
        assertTrue(recovery.treating(active));
        assertTrue(recovery.treating(gone));
        assertTrue(recovery.treating(cleared));
        assertEquals(3, harness.animationCalls);

        recovery.prune(id -> id.equals(active) || id.equals(cleared));
        assertTrue(recovery.treating(active));
        assertFalse(recovery.treating(gone));
        assertTrue(recovery.treating(cleared));
        harness.callbacks.get(1).run();
        assertFalse(recovery.treating(gone));

        assertBusy(recovery.decide(citizen(active, 40, 2f, 3f),
                settings, 1100L, false, false, true));
        harness.callbacks.get(0).run();
        Recovery.Decision activeHeal = recovery.decide(citizen(active, 40, 2f, 3f),
                settings, 1100L, false, false, true);
        assertEquals(20, activeHeal.healed());

        recovery.forget(active);
        assertFalse(recovery.treating(active));

        recovery.clear();
        assertFalse(recovery.treating(cleared));
        harness.callbacks.get(2).run();
        assertFalse(recovery.treating(cleared));
    }

    @Test
    void forgetAllowsFreshReentryWithoutOldCooldown() {
        UUID id = uuid(13);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 100, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        harness.callbacks.get(0).run();
        Recovery.Decision healed = recovery.decide(npc, settings, 200L,
                false, false, true);
        assertEquals(20, healed.healed());
        assertBusy(recovery.decide(npc, settings, 300L, false, false, true));
        assertEquals(1, harness.animationCalls);

        recovery.forget(id);
        recovery.hurt(id, 300L);
        assertBusy(recovery.decide(npc, settings, 400L, false, false, true));
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));
    }

    @Test
    void safetyResetsShelterRouteAndStartsTreatment() {
        UUID id = uuid(14);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = new Routines.Target(4, 5);
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        Recovery.Decision shelter = recovery.decide(npc, settings, 0L,
                false, false, true);
        assertEquals(new Routines.Target(4, 5), shelter.target());
        harness.safe = true;
        Recovery.Decision safeAttempt = recovery.decide(npc, settings, 100L,
                false, false, true);
        assertBusy(safeAttempt);
        assertTrue(recovery.treating(id));
        assertEquals(1, harness.animationCalls);
    }

    @Test
    void failedAnimationExitRestartsQuietWindowAndAllowsRetry() {
        UUID id = uuid(15);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        Runnable stale = harness.callbacks.get(0);
        assertTrue(recovery.treating(id));

        harness.performing = false;
        Recovery.Decision interrupted = recovery.decide(npc, settings, 500L,
                false, false, true);
        assertBusy(interrupted);
        assertFalse(recovery.treating(id));
        assertEquals(1, harness.animationCalls);

        stale.run();
        assertBusy(recovery.decide(npc, settings, 599L, false, false, true));
        assertEquals(1, harness.animationCalls);

        harness.performing = true;
        assertBusy(recovery.decide(npc, settings, 600L, false, false, true));
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));
        harness.callbacks.get(1).run();
        Recovery.Decision healed = recovery.decide(npc, settings, 1600L,
                false, false, true);
        assertEquals(20, healed.healed());
    }

    @Test
    void prunePreservesCooldownAndInvalidatesInactiveEpisode() {
        UUID id = uuid(16);
        Harness harness = new Harness();
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 100, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        recovery.hurt(id, 0L);
        recovery.decide(npc, settings, 100L, false, false, true);
        harness.callbacks.get(0).run();
        Recovery.Decision healed = recovery.decide(npc, settings, 200L,
                false, false, true);
        assertEquals(20, healed.healed());

        harness.safe = false;
        harness.attempt0 = new Routines.Target(9, 9);
        Recovery.Decision shelter = recovery.decide(npc, settings, 300L,
                false, false, true);
        assertEquals(new Routines.Target(9, 9), shelter.target());

        recovery.prune(current -> false, 1000L);
        assertFalse(recovery.treating(id));
        harness.safe = true;
        assertBusy(recovery.decide(npc, settings, 1300L, false, false, true));
        recovery.hurt(id, 2000L);
        assertBusy(recovery.decide(npc, settings, 2100L, false, false, true));
        assertEquals(1, harness.animationCalls);

        assertBusy(recovery.decide(npc, settings, 5200L, false, false, true));
        assertEquals(2, harness.animationCalls);
        assertTrue(recovery.treating(id));

        UUID expired = uuid(17);
        Recovery second = harness.recovery();
        second.hurt(expired, 0L);
        second.decide(citizen(expired, 40, 2f, 3f), settings,
                100L, false, false, true);
        harness.callbacks.get(2).run();
        Recovery.Decision secondHeal = second.decide(citizen(expired, 40, 2f, 3f),
                settings, 200L, false, false, true);
        assertEquals(20, secondHeal.healed());
        second.prune(current -> false, 5200L);
        assertFalse(second.treating(expired));
    }

    @Test
    void shelterFailuresReturnIdleAndRetryIntervalIsAtLeastOneSecond() {
        UUID id = uuid(18);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = null;
        harness.attempt1 = null;
        harness.attempt2 = null;
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 0, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        assertIdle(recovery.decide(npc, settings, 0L, false, false, true));
        assertEquals(List.of(0), harness.findAttempts);
        assertIdle(recovery.decide(npc, settings, 999L, false, false, true));
        assertEquals(1, harness.findCalls);

        assertIdle(recovery.decide(npc, settings, 1000L, false, false, true));
        assertEquals(List.of(0, 1), harness.findAttempts);
        assertIdle(recovery.decide(npc, settings, 1999L, false, false, true));
        assertEquals(2, harness.findCalls);

        assertIdle(recovery.decide(npc, settings, 2000L, false, false, true));
        assertEquals(List.of(0, 1, 2), harness.findAttempts);
        assertIdle(recovery.decide(npc, settings, 2500L, false, false, true));
        assertEquals(3, harness.findCalls);

        assertIdle(recovery.decide(npc, settings, 3000L, false, false, true));
        assertEquals(List.of(0, 1, 2, 0), harness.findAttempts);
    }

    @Test
    void movingPreventsShelterLookupEvenWithoutOwnRouteState() {
        UUID id = uuid(19);
        Harness harness = new Harness();
        harness.safe = false;
        harness.attempt0 = new Routines.Target(6, 6);
        Recovery recovery = harness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen npc = citizen(id, 40, 2f, 3f);

        assertBusy(recovery.decide(npc, settings, 0L, false, true, true));
        assertBusy(recovery.decide(npc, settings, 5000L, false, true, true));
        assertEquals(0, harness.findCalls);

        Recovery.Decision found = recovery.decide(npc, settings, 5001L,
                false, false, true);
        assertEquals(new Routines.Target(6, 6), found.target());
        assertEquals(1, harness.findCalls);
    }

    @Test
    void dangerAndFailedSafetyRestartQuietWindowDuringTreatment() {
        UUID firstId = uuid(20);
        Harness firstHarness = new Harness();
        Recovery first = firstHarness.recovery();
        SurvivalRules.Healing settings = healing(true, 50, 20, 100, 1000, 5000);
        Citizen firstNpc = citizen(firstId, 40, 2f, 3f);

        first.hurt(firstId, 0L);
        first.decide(firstNpc, settings, 100L, false, false, true);
        firstHarness.safe = false;
        firstHarness.attempt0 = new Routines.Target(8, 8);
        Recovery.Decision unsafe = first.decide(firstNpc, settings, 500L,
                false, false, true);
        assertTrue(unsafe.busy());
        assertEquals(new Routines.Target(8, 8), unsafe.target());
        assertFalse(first.treating(firstId));
        firstHarness.safe = true;
        assertBusy(first.decide(firstNpc, settings, 599L, false, false, true));
        assertEquals(1, firstHarness.animationCalls);
        assertBusy(first.decide(firstNpc, settings, 600L, false, false, true));
        assertEquals(2, firstHarness.animationCalls);

        UUID secondId = uuid(21);
        Harness secondHarness = new Harness();
        Recovery second = secondHarness.recovery();
        Citizen secondNpc = citizen(secondId, 40, 2f, 3f);

        second.hurt(secondId, 0L);
        second.decide(secondNpc, settings, 100L, false, false, true);
        secondHarness.safe = false;
        assertBusy(second.decide(secondNpc, settings, 500L, true, false, false));
        assertFalse(second.treating(secondId));
        secondHarness.safe = true;
        assertBusy(second.decide(secondNpc, settings, 599L, false, false, true));
        assertEquals(1, secondHarness.animationCalls);
        assertBusy(second.decide(secondNpc, settings, 600L, false, false, true));
        assertEquals(2, secondHarness.animationCalls);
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
        return new Citizen(id, "Alice", false, List.of(), "", x, y, 0, 0.5f,
                Gait.WALK, false, true, health, List.of());
    }

    private static UUID uuid(int value) {
        return new UUID(0L, value);
    }

    private static final class Harness {
        private boolean safe = true;
        private int safeCalls;
        private int lastSafeRadius;
        private int findCalls;
        private int lastShelterRadius;
        private final List<Integer> findAttempts = new ArrayList<>();
        private Routines.Target attempt0;
        private Routines.Target attempt1;
        private Routines.Target attempt2;
        private Object projection = new Object();
        private boolean playing = true;
        private boolean performing = true;
        private int animationCalls;
        private CitizenActivity lastActivity;
        private long lastDuration;
        private long lastNow;
        private final List<Runnable> callbacks = new ArrayList<>();

        private Recovery recovery() {
            return new Recovery(
                    (npc, radius) -> {
                        safeCalls++;
                        lastSafeRadius = radius;
                        return safe;
                    },
                    (npc, radius, attempt) -> {
                        findCalls++;
                        lastShelterRadius = radius;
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
                        lastActivity = activity;
                        lastDuration = durationMillis;
                        lastNow = now;
                        callbacks.add(completed);
                        return playing;
                    },
                    id -> performing);
        }
    }
}
