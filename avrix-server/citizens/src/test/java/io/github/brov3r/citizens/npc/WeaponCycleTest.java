package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;
import zombie.AttackType;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeaponCycleTest {
    @Test
    void budgetRotationAllowsAimAndReloadToFinishEvenWithSlowDecisions() {
        Object target = new Object();
        WeaponCycle cycle = new WeaponCycle(1, 1);
        cycle.schedule(SurvivorArms.decisionWindow(4_000L, 9, 4));
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(target, 0));
        assertEquals(WeaponCycle.Step.FIRE, cycle.prepare(target, 12_000));
        cycle.fired();
        assertEquals(WeaponCycle.Step.RELOAD, cycle.prepare(target, 24_000));
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(target, 36_000));
        assertEquals(WeaponCycle.Step.FIRE, cycle.prepare(target, 48_000));
        assertTrue(cycle.stale(65_000));
    }

    @Test
    void changingTargetsOrLosingSightRequiresFreshAimWithoutUsingAmmo() {
        WeaponCycle cycle = new WeaponCycle(2, 1);
        Object first = new Object();
        Object second = new Object();
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(first, 0));
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(second, 500));
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(second, 949));
        cycle.cancel();
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(second, 1_000));
        assertEquals(WeaponCycle.Step.FIRE, cycle.prepare(second, 1_450));
        assertEquals(2, cycle.loaded());
        cycle.fired();
        assertEquals(1, cycle.loaded());
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(second, 4_000));
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(second, 9_000));
    }

    @Test
    void interruptedReloadPreservesReserveAndCompletedReloadCannotGenerateExtraRounds() {
        WeaponCycle cycle = new WeaponCycle(1, 1);
        Object target = new Object();
        cycle.prepare(target, 0);
        assertEquals(WeaponCycle.Step.FIRE, cycle.prepare(target, 500));
        cycle.fired();
        assertEquals(WeaponCycle.Step.RELOAD, cycle.prepare(target, 2_000));
        assertEquals(WeaponCycle.Step.RELOAD, cycle.prepare(target, 4_499));
        cycle.cancel();
        assertEquals(1, cycle.reserve());
        assertEquals(0, cycle.loaded());
        assertEquals(WeaponCycle.Step.RELOAD, cycle.prepare(target, 5_000));
        assertEquals(WeaponCycle.Step.AIM, cycle.prepare(target, 7_500));
        assertEquals(0, cycle.reserve());
        assertEquals(1, cycle.loaded());
        assertEquals(WeaponCycle.Step.FIRE, cycle.prepare(target, 8_000));
        cycle.fired();
        assertEquals(WeaponCycle.Step.EMPTY, cycle.prepare(target, 10_000));
        assertEquals(0, cycle.loaded());
    }

    @Test
    void protectsBystandersAcrossTheSegmentAndAtImpactWithoutBlockingPeopleBehindTheShooter() {
        assertTrue(FiringLane.blocks(6, 0, 3, 0.4));
        assertTrue(FiringLane.blocks(-4, 4, -2, 2));
        assertTrue(FiringLane.blocks(0, 5, 0.1, 5.2));
        assertFalse(FiringLane.blocks(6, 0, 3, 0.7));
        assertFalse(FiringLane.blocks(6, 0, -1, 0));
        assertFalse(FiringLane.blocks(6, 0, 7, 0));
    }

    @Test
    void sidestepClearsTheFiringLineInsteadOfClosingOnTheProtectedAlly() {
        Citizen npc = new Citizen(UUID.randomUUID(), "Scout", false, List.of(), "", 4.5f, 4.5f, 0, 0f);
        var side = RoamingTactics.sideStep(npc, 10.5f, 4.5f);
        var route = LocalPerception.escapeTarget(npc.x(), npc.y(), 0, side.x(), side.y(), 3,
                (x, y, z) -> true);
        assertEquals(4, route.x());
        assertEquals(3, Math.abs(route.y() - 4));
    }

    @Test
    void floorAndStandingAnimationsMatchTheWeaponAndNeverShootDuringAStomp() {
        assertEquals(AttackType.STOMP, CombatVisual.attackType(false, true, true, true));
        assertEquals(AttackType.STOMP, CombatVisual.attackType(true, false, true, true));
        assertEquals(AttackType.MELEE_TO_FLOOR, CombatVisual.attackType(false, false, true, true));
        assertEquals(AttackType.SHOVE, CombatVisual.attackType(false, true, false, false));
        assertEquals(AttackType.MELEE_SWING, CombatVisual.attackType(false, false, false, true));
        assertEquals(AttackType.SHOT, CombatVisual.attackType(true, false, false, true));
    }
}
