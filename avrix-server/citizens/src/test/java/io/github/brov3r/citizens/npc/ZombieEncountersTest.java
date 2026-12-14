package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZombieEncountersTest {

    @Test
    void sameFloorComparesFlooredZLevels() {
        assertTrue(ZombieEncounterRules.sameFloor(0f, 0));
        assertTrue(ZombieEncounterRules.sameFloor(1.99f, 1));
        assertTrue(ZombieEncounterRules.sameFloor(-0.1f, -1));
        assertFalse(ZombieEncounterRules.sameFloor(2f, 1));
        assertFalse(ZombieEncounterRules.sameFloor(-0.1f, 0));
        assertFalse(ZombieEncounterRules.sameFloor(Float.NaN, 0));
        assertFalse(ZombieEncounterRules.sameFloor(Float.POSITIVE_INFINITY, 0));
    }

    @Test
    void searchRadiusUsesActualDistanceAndRejectsInvalidCoordinates() {
        assertTrue(ZombieEncounterRules.withinSearchRadius(4f, 0f, 0f, 0f));
        assertFalse(ZombieEncounterRules.withinSearchRadius(4.01f, 0f, 0f, 0f));
        assertFalse(ZombieEncounterRules.withinSearchRadius(4f, 4f, 0f, 0f));
        assertFalse(ZombieEncounterRules.withinSearchRadius(Float.NaN, 0f, 0f, 0f));
        assertFalse(ZombieEncounterRules.withinSearchRadius(0f, 0f, 0f, Float.POSITIVE_INFINITY));
    }

    @Test
    void attackRangeIsTightAndRejectsInvalidCoordinates() {
        assertTrue(ZombieEncounterRules.withinAttackRange(0.5f, 0.5f, 0f, 0f, false));
        assertTrue(ZombieEncounterRules.withinAttackRange(1f, 0f, 0f, 0f, false));
        assertFalse(ZombieEncounterRules.withinAttackRange(1.01f, 0f, 0f, 0f, false));
        assertFalse(ZombieEncounterRules.withinAttackRange(0.75f, 0.75f, 0f, 0f, false));
        assertTrue(ZombieEncounterRules.withinAttackRange(0.75f, 0.75f, 0f, 0f, true));
        assertTrue(ZombieEncounterRules.withinAttackRange(1.3f, 0f, 0f, 0f, true));
        assertFalse(ZombieEncounterRules.withinAttackRange(1.31f, 0f, 0f, 0f, true));
        assertFalse(ZombieEncounterRules.withinAttackRange(Float.NaN, 0f, 0f, 0f, false));
        assertFalse(ZombieEncounterRules.withinAttackRange(0f, 0f, Float.NaN, 0f, false));
    }

    @Test
    void attackThrottleAllowsFreshExpiredAndReusedOnlineIds() {
        assertTrue(ZombieEncounterRules.allowAttack(10_000L, false, 0L, -1, 7));
        assertFalse(ZombieEncounterRules.allowAttack(10_000L, true, 9_500L, 7, 7));
        assertTrue(ZombieEncounterRules.allowAttack(10_000L, true, 9_000L, 7, 7));
        assertTrue(ZombieEncounterRules.allowAttack(10_000L, true, 1_000L, 7, 7));
        assertFalse(ZombieEncounterRules.allowAttack(10_000L, true, 10_001L, 7, 7));
        assertTrue(ZombieEncounterRules.allowAttack(10_000L, true, 9_900L, 7, 8));
    }

    @Test
    void assignmentAndStateLifetimesAreBounded() {
        assertTrue(ZombieEncounterRules.isAssignmentActive(2_000L, 2_000L));
        assertTrue(ZombieEncounterRules.isAssignmentActive(2_000L, 501L));
        assertFalse(ZombieEncounterRules.isAssignmentActive(2_000L, 500L));
        assertFalse(ZombieEncounterRules.isAssignmentActive(2_000L, 2_001L));

        long assignmentTtl = ZombieEncounterRules.ASSIGNMENT_TTL_MILLIS;
        assertTrue(ZombieEncounterRules.isAssignmentTracked(1_000L + assignmentTtl - 1L, 1_000L));
        assertFalse(ZombieEncounterRules.isAssignmentTracked(1_000L + assignmentTtl, 1_000L));
        assertFalse(ZombieEncounterRules.isAssignmentTracked(1_000L, 1_001L));

        assertTrue(ZombieEncounterRules.isStateLive(20_000L, 10_001L));
        assertFalse(ZombieEncounterRules.isStateLive(20_000L, 10_000L));
        assertFalse(ZombieEncounterRules.isStateLive(20_000L, 20_001L));
    }

    @Test
    void signedZombieIdIsValidExceptMinusOne() {
        assertFalse(ZombieEncounterRules.isValidZombieId((short) -1));
        assertTrue(ZombieEncounterRules.isValidZombieId((short) -2));
        assertTrue(ZombieEncounterRules.isValidZombieId(Short.MIN_VALUE));
        assertTrue(ZombieEncounterRules.isValidZombieId((short) 0));
        assertTrue(ZombieEncounterRules.isValidZombieId(Short.MAX_VALUE));
    }

    @Test
    void restoreAndRepeatControlLogThrottlesUseTenSecondCooldown() {
        assertTrue(ZombieEncounterRules.allowRestore(5_000L, 0L));
        assertFalse(ZombieEncounterRules.allowRestore(14_999L, 5_000L));
        assertTrue(ZombieEncounterRules.allowRestore(15_000L, 5_000L));
        assertFalse(ZombieEncounterRules.allowRestore(4_999L, 5_000L));

        assertTrue(ZombieEncounterRules.allowControlLog(5_000L, 0L));
        assertFalse(ZombieEncounterRules.allowControlLog(14_999L, 5_000L));
        assertTrue(ZombieEncounterRules.allowControlLog(15_000L, 5_000L));
        assertFalse(ZombieEncounterRules.allowControlLog(4_999L, 5_000L));
    }

    @Test
    void assignmentGuardRejectsOccupiedBusyInvalidOrDeadZombies() {
        assertTrue(ZombieEncounterRules.canAssignZombie(true, false, false, false, false,
                true, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(false, false, false, false, false,
                true, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, true, false, false, false,
                true, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, false, true, false, false,
                true, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, false, false, true, false,
                true, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, false, false, false, true,
                true, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, false, false, false, false,
                false, true, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, false, false, false, false,
                true, false, false));
        assertFalse(ZombieEncounterRules.canAssignZombie(true, false, false, false, false,
                true, true, true));
    }

    @Test
    void damageGuardRequiresFreshAttackAndEverySafetyCondition() {
        assertTrue(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, true,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(false, true, false, true, true, true,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, false, false, true, true, true,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, true, true, true, true,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, false, true, true,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, false, true,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, false,
                true, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, true,
                false, true, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, true,
                true, false, true, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, true,
                true, true, false, true, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, true,
                true, true, true, false, true));
        assertFalse(ZombieEncounterRules.canDamageCitizen(true, true, false, true, true, true,
                true, true, true, true, false));
    }
}
