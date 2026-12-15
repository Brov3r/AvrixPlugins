package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import zombie.characters.NetworkPlayerVariables;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for the vanilla performing-action movement flag used by citizen activities.
 */
class PerformingActionFlagTest {
    /**
     * Verifies that the performing-action bit is added to walking and idle movement flags.
     */
    @Test
    void performingActionFlagIsPreservedForWalkingAndIdleFlags() {
        short performing = NetworkPlayerVariables.Flags.isPerformingAction.flag();
        short deferred = NetworkPlayerVariables.Flags.hasDeferredMovement.flag();
        short sneak = NetworkPlayerVariables.Flags.isSneaking.flag();

        assertEquals((short) 0x8000, performing);
        assertEquals((short) (performing | deferred),
                MovementPacket.booleanVariables(true, Gait.WALK, true));
        assertEquals(performing, MovementPacket.booleanVariables(false, Gait.WALK, true));
        assertEquals((short) (performing | deferred | sneak),
                MovementPacket.booleanVariables(true, Gait.SNEAK, true));
        assertEquals((short) (deferred),
                MovementPacket.booleanVariables(true, Gait.WALK, false));
    }

    /**
     * Verifies that only action-based activities require the player actions state flag.
     */
    @Test
    void onlyActionActivitiesUsePlayerActionsState() {
        assertTrue(ActivityPacket.usesActionState(CitizenActivity.BANDAGE));
        assertTrue(ActivityPacket.usesActionState(CitizenActivity.EAT));
        assertTrue(ActivityPacket.usesActionState(CitizenActivity.DRINK));
        assertTrue(ActivityPacket.usesActionState(CitizenActivity.WASH));
        assertTrue(ActivityPacket.usesActionState(CitizenActivity.LOOT));

        assertFalse(ActivityPacket.usesActionState(CitizenActivity.WAVE));
        assertFalse(ActivityPacket.usesActionState(CitizenActivity.SHOUT));
        assertFalse(ActivityPacket.usesActionState(CitizenActivity.STOP_GESTURE));
        assertFalse(ActivityPacket.usesActionState(CitizenActivity.SIT));
        assertFalse(ActivityPacket.usesActionState(CitizenActivity.OPEN_DOOR));
        assertFalse(ActivityPacket.usesActionState(null));
    }
}
