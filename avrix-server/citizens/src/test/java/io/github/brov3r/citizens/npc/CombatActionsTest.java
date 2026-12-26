package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.network.Replication;
import org.junit.jupiter.api.Test;
import zombie.core.network.ByteBufferWriter;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for combat target policy, guard validation, TTL and disabled behavior.
 */
class CombatActionsTest {

    private static final UUID NPC_ID = uuid(1);
    private static final UUID OTHER_ID = uuid(2);
    private static final UUID UNKNOWN_ID = uuid(999);

    @Test
    void constructorRequiresServicesButAllowsMissingLeaderDefense() {
        CitizenIndex index = new CitizenIndex();
        Replication replication = new Replication(index);
        Followers followers = new Followers(null);
        CombatActions.CitizenHit hit = (source, target, damage, now) -> true;

        assertThrows(NullPointerException.class,
                () -> new CombatActions(null, index, followers, null, hit));
        assertThrows(NullPointerException.class,
                () -> new CombatActions(replication, null, followers, null, hit));
        assertThrows(NullPointerException.class,
                () -> new CombatActions(replication, index, null, null, hit));
        assertThrows(NullPointerException.class,
                () -> new CombatActions(replication, index, followers, null, null));
        assertDoesNotThrow(
                () -> new CombatActions(replication, index, followers, null, hit));
    }

    @Test
    void guardValidatesSameFloorAndRadiusAndCanBeCleared() {
        Citizen npc = citizen(NPC_ID, "Alice", 10f, 20f, 0, 100, true);
        CitizenIndex index = new CitizenIndex();
        index.put(npc);
        CombatActions actions = actions(index);

        assertFalse(actions.guard(null, 1, 2, 0, 4));
        assertFalse(actions.guard(npc, 1, 2, 0, 0));
        assertFalse(actions.guard(npc, 1, 2, 0, 9));
        assertFalse(actions.guard(npc, 1, 2, 1, 4));
        assertTrue(actions.guard(npc, 1, 2, 0, 1));
        assertTrue(actions.guard(npc, 3, 4, 0, 8));
        assertTrue(actions.clearGuard(NPC_ID));
        assertFalse(actions.clearGuard(NPC_ID));
        assertFalse(actions.clearGuard(null));
    }

    @Test
    void pruneDropsTransientInactiveStateButKeepsSessionGuardAndForgetClearsIt() {
        Citizen npc = citizen(NPC_ID, "Alice", 10f, 10f, 0, 100, true);
        Citizen enemy = citizen(OTHER_ID, "Bob", 11f, 10f, 0, 100, true);
        CitizenIndex index = new CitizenIndex();
        index.put(npc);
        index.put(enemy);
        CombatActions actions = actions(index);

        actions.attackedByCitizen(NPC_ID, OTHER_ID, 1000L);
        assertTrue(actions.danger(npc, 2, 1000L));
        actions.prune(id -> false);
        assertFalse(actions.danger(npc, 2, 1000L));
        assertThrows(NullPointerException.class, () -> actions.prune(null));

        assertTrue(actions.guard(npc, 5, 5, 0, 4));
        actions.prune(id -> false);
        assertTrue(actions.clearGuard(NPC_ID));

        assertTrue(actions.guard(npc, 6, 6, 0, 4));
        actions.forget(NPC_ID);
        assertFalse(actions.clearGuard(NPC_ID));

        assertTrue(actions.guard(npc, 7, 7, 0, 4));
        actions.clear();
        assertFalse(actions.clearGuard(NPC_ID));
        assertFalse(actions.lastRanged(NPC_ID));
    }

    @Test
    void dangerUsesAggressorProximityRadiusFloorAndTtl() {
        Citizen npc = citizen(NPC_ID, "Alice", 10f, 10f, 0, 100, true);
        Citizen enemy = citizen(OTHER_ID, "Bob", 11f, 10f, 0, 100, true);
        CitizenIndex index = new CitizenIndex();
        index.put(npc);
        index.put(enemy);
        CombatActions actions = actions(index);

        actions.attackedByCitizen(NPC_ID, OTHER_ID, 1000L);
        assertTrue(actions.danger(npc, 2, 1000L));
        assertTrue(actions.danger(npc, 2, 10_999L));
        assertFalse(actions.danger(npc, 2, 11_000L));
        assertFalse(actions.danger(npc, 0, 1000L));
        assertFalse(actions.danger(npc, -1, 1000L));

        Citizen upstairs = citizen(UNKNOWN_ID, "Carol", 10f, 10f, 1, 100, true);
        CitizenIndex floors = new CitizenIndex();
        floors.put(npc);
        floors.put(upstairs);
        CombatActions floorActions = actions(floors);
        floorActions.attackedByCitizen(NPC_ID, UNKNOWN_ID, 1000L);
        assertFalse(floorActions.danger(npc, 2, 1000L));
    }

    @Test
    void attackedByCitizenRejectsSelfAndUnknownIdentities() {
        Citizen npc = citizen(NPC_ID, "Alice", 10f, 10f, 0, 100, true);
        Citizen enemy = citizen(OTHER_ID, "Bob", 11f, 10f, 0, 100, true);
        CitizenIndex index = new CitizenIndex();
        index.put(npc);
        index.put(enemy);
        CombatActions actions = actions(index);

        actions.attackedByCitizen(NPC_ID, NPC_ID, 1000L);
        actions.attackedByCitizen(NPC_ID, UNKNOWN_ID, 1000L);
        actions.attackedByCitizen(UNKNOWN_ID, OTHER_ID, 1000L);
        assertFalse(actions.danger(npc, 2, 1000L));
    }

    @Test
    void selectStrikeChoosesMeleeWithinTwoTilesAndRangedWithinConfiguredRange() {
        SurvivalRules.Combat combined = combat(true, 8);
        assertEquals(new CombatActions.Strike(false, 25),
                CombatActions.selectStrike(0f, combined));
        assertEquals(new CombatActions.Strike(false, 25),
                CombatActions.selectStrike(2f, combined));
        assertEquals(new CombatActions.Strike(true, 15),
                CombatActions.selectStrike(2.01f, combined));
        assertEquals(new CombatActions.Strike(true, 15),
                CombatActions.selectStrike(8f, combined));
        assertNull(CombatActions.selectStrike(8.01f, combined));

        SurvivalRules.Combat shorter = combat(true, 5);
        assertEquals(new CombatActions.Strike(true, 15),
                CombatActions.selectStrike(5f, shorter));
        assertNull(CombatActions.selectStrike(5.01f, shorter));

        SurvivalRules.Combat meleeOnly = combat(false, 8);
        assertEquals(new CombatActions.Strike(false, 25),
                CombatActions.selectStrike(2f, meleeOnly));
        assertNull(CombatActions.selectStrike(2.01f, meleeOnly));

        assertNull(CombatActions.selectStrike(Float.NaN, combined));
        assertNull(CombatActions.selectStrike(-1f, combined));
        assertNull(CombatActions.selectStrike(1f, null));
        assertNull(CombatActions.selectStrike(1f, new SurvivalRules.Combat(
                true, true, true, true, true, true, 0, 8, 0, 15, 1500, 25)));
        assertNull(CombatActions.selectStrike(3f, new SurvivalRules.Combat(
                true, true, true, true, true, true, 0, 8, 25, 0, 1500, 25)));
    }

    @Test
    void ttlCooldownScanAndRetreatPoliciesRespectBoundaries() {
        assertTrue(CombatActions.isFresh(1000L, 1000L));
        assertTrue(CombatActions.isFresh(1000L, 999L));
        assertTrue(CombatActions.isFresh(1000L, 10_999L));
        assertFalse(CombatActions.isFresh(1000L, 11_000L));
        assertFalse(CombatActions.isFresh(0L, Long.MAX_VALUE));

        assertTrue(CombatActions.cooldownElapsed(false, 0L, 1500, 0L));
        assertTrue(CombatActions.cooldownElapsed(true, 1000L, 0, 1000L));
        assertFalse(CombatActions.cooldownElapsed(true, 1000L, 1500, 1000L));
        assertFalse(CombatActions.cooldownElapsed(true, 1000L, 1500, 2499L));
        assertTrue(CombatActions.cooldownElapsed(true, 1000L, 1500, 2500L));
        assertFalse(CombatActions.cooldownElapsed(true, 1000L, 1500, 999L));

        assertTrue(CombatActions.scanDue(false, 0L, 0L));
        assertFalse(CombatActions.scanDue(true, 1000L, 1999L));
        assertTrue(CombatActions.scanDue(true, 1000L, 2000L));
        assertFalse(CombatActions.scanDue(true, 1000L, 999L));

        SurvivalRules.Combat rules = combat(true, 8);
        assertTrue(CombatActions.retreats(citizen(NPC_ID, "Alice", 0f, 0f, 0, 25, true), rules));
        assertFalse(CombatActions.retreats(citizen(NPC_ID, "Alice", 0f, 0f, 0, 26, true), rules));
        assertFalse(CombatActions.retreats(citizen(NPC_ID, "Alice", 0f, 0f, 0, 1, true),
                new SurvivalRules.Combat(true, true, true, true, true, true, 0, 8, 25, 15,
                        1500, 0)));
        assertFalse(CombatActions.retreats(null, rules));
    }

    @Test
    void disabledRulesAndMissingArgumentsNeverStrikeOrMarkRangedVisual() {
        Citizen npc = citizen(NPC_ID, "Alice", 10f, 10f, 0, 100, true);
        Citizen other = citizen(OTHER_ID, "Bob", 11f, 10f, 0, 100, true);
        CitizenIndex index = new CitizenIndex();
        index.put(npc);
        index.put(other);
        CombatActions actions = actions(index);
        SurvivalRules.Combat disabled = new SurvivalRules.Combat(
                false, true, true, true, true, true, 4, 8, 25, 15, 1500, 25);
        SurvivalRules.Combat enabled = new SurvivalRules.Combat(
                true, true, true, true, true, true, 4, 8, 25, 15, 1500, 25);

        assertFalse(actions.automatic(npc, disabled, 0L));
        assertFalse(actions.attack(npc, disabled, null, 0L));
        assertFalse(actions.attackCitizen(npc, disabled, OTHER_ID, 0L));
        assertFalse(actions.automatic(npc, null, 0L));
        assertFalse(actions.attack(null, enabled, null, 0L));

        assertFalse(actions.attackCitizen(npc, enabled, OTHER_ID, 0L));
        assertFalse(actions.attackCitizen(npc, enabled, UNKNOWN_ID, 0L));
        assertFalse(actions.automatic(npc, enabled, 0L));
        assertFalse(actions.lastRanged(NPC_ID));
        assertFalse(actions.lastRanged(null));
    }

    @Test
    void strikeFacesTargetWithoutDisplacingCitizenOrDelayingCriticalRetreat() {
        Citizen npc = citizen(NPC_ID, "Alice", 10.5f, 20.5f, 0, 60, true);
        CombatActions.Strike strike = new CombatActions.Strike(false, 25);
        CombatVisual visual = new CombatVisual(10.5f, 19.5f, strike, null);
        assertEquals(npc.at(10.5f, 20.5f, 0, (float) (-Math.PI / 2)), visual.face(npc));
        assertEquals(npc, new CombatVisual(npc.x(), npc.y(), strike, null).face(npc));
        assertEquals(0, CombatVisual.holdMillis(25, 25, 1_500));
        assertEquals(1_000, CombatVisual.holdMillis(26, 25, 1_500));
        assertEquals(500, CombatVisual.holdMillis(60, 25, 500));
    }

    @Test
    void counterattackWaitsForBiteRecoveryAndUsesTheLastConfirmedBite() {
        CombatMemory memory = new CombatMemory();
        assertTrue(CitizenService.readyToStrike(null, 0L));
        memory.remember(CombatMemory.Source.ZOMBIE, (short) 42, 1f, 0f, 0, 1_000L, false);
        assertFalse(CitizenService.readyToStrike(memory, 1_000L));
        memory.remember(CombatMemory.Source.ZOMBIE, (short) 43, 0f, 1f, 0, 1_600L, false);
        assertFalse(CitizenService.readyToStrike(memory, 2_799L));
        assertTrue(CitizenService.readyToStrike(memory, 2_800L));
        memory.remember(CombatMemory.Source.PLAYER, (short) 11, 0f, 1f, 0, 3_000L, false);
        assertTrue(CitizenService.readyToStrike(memory, 3_000L));
    }

    @Test
    void firstCounterShoveWaitsForBiteWithoutOverrunningTheCurrentStrike() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.ZOMBIE, (short) 42, 1f, 0f, 0, 1_000L, false);
        assertEquals(750, CombatVisual.shoveDelay(1_000, memory, 1_450L));
        assertEquals(900, CombatVisual.shoveDelay(1_000, memory, 1_010L));
        assertEquals(500, CombatVisual.shoveDelay(1_000, memory, 2_500L));
        memory.remember(CombatMemory.Source.PLAYER, (short) 11, 1f, 0f, 0, 3_000L, false);
        assertEquals(500, CombatVisual.shoveDelay(1_000, memory, 3_100L));
    }

    @Test
    void unarmedFollowThroughFitsInsideTheStrikeAndDoesNotDelayRetreat() {
        assertEquals(0, CombatVisual.shoveDelay(CombatVisual.holdMillis(25, 25, 1_500)));
        assertEquals(125, CombatVisual.shoveDelay(CombatVisual.holdMillis(60, 25, 250)));
        assertEquals(500, CombatVisual.shoveDelay(CombatVisual.holdMillis(60, 25, 1_500)));
    }

    @Test
    void relayedZombieImpactPreservesDirectionAndDamageAfterClientReduction() {
        ByteBuffer bytes = ByteBuffer.allocate(64);
        CombatVisual.impact((float) Math.PI, 25, 0.5f).write(new ByteBufferWriter(bytes));
        bytes.flip();
        assertEquals(0.5f, bytes.getFloat());
        assertEquals(-1f, bytes.getFloat(), 0.0001f);
        assertEquals(0f, bytes.getFloat(), 0.0001f);
        assertEquals(0, bytes.get());
        assertEquals(0, bytes.get());
        assertEquals(0, bytes.get(), "Damage must not be ignored");
        assertEquals(0, bytes.get(), "The server already confirmed contact");
        assertEquals(0, bytes.get());
        assertEquals(0.25f, bytes.getFloat() * 0.5f);
        assertFalse(bytes.hasRemaining());
    }

    private static CombatActions actions(CitizenIndex index) {
        return new CombatActions(new Replication(index), index, new Followers(null), null,
                (source, target, damage, now) -> true);
    }

    private static SurvivalRules.Combat combat(boolean ranged, int range) {
        return new SurvivalRules.Combat(true, true, true, true, true, ranged, 0, range,
                25, 15, 1500, 25);
    }

    private static Citizen citizen(UUID id, String name, float x, float y, int z, int health,
                                   boolean mortal) {
        return new Citizen(id, name, false, List.of(), "", x, y, z, 0f, Gait.WALK,
                false, mortal, health, List.of());
    }

    private static UUID uuid(long value) {
        return new UUID(0L, value);
    }
}
