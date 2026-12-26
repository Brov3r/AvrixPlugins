package io.github.brov3r.citizens.network;

import org.junit.jupiter.api.Test;
import zombie.ai.State;
import zombie.ai.states.PlayerActionsState;
import zombie.ai.states.PlayerAimState;
import zombie.network.fields.Variables;
import zombie.scripting.objects.WeaponReloadType;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless checks for remote combat posture selection and vanilla state packet fields.
 */
class CombatPostureTest {
    private static final short ONLINE_ID = 31;

    @Test
    void movementDoesNotRestartAnUnchangedPostureOrReequipTheSameWeapon() {
        for (CombatPosture pose : CombatPosture.values()) {
            assertNull(CombatSync.transition(pose, pose, false));
        }
        CombatSync.Transition switchWeapon = CombatSync.transition(CombatPosture.AIM, CombatPosture.IDLE, true);
        assertSame(CombatPosture.AIM, switchWeapon.previous());
        assertTrue(switchWeapon.equip());
        assertSame(CombatPosture.IDLE, switchWeapon.next());
    }

    @Test
    void onlyCompletedReloadResendsAmmoBeforeReturningToAim() {
        CombatSync.Transition completed = CombatSync.transition(CombatPosture.RELOAD, CombatPosture.AIM, false);
        assertTrue(completed.equip());
        assertFalse(CombatSync.transition(CombatPosture.RELOAD, CombatPosture.IDLE, false).equip());
        assertFalse(CombatSync.transition(CombatPosture.AIM, CombatPosture.IDLE, false).equip());
    }

    @Test
    void reloadTakesPriorityUntilTheWeaponIsReady() {
        assertSame(CombatPosture.IDLE, CombatPosture.select(false, false));
        assertSame(CombatPosture.AIM, CombatPosture.select(true, false));
        assertSame(CombatPosture.RELOAD, CombatPosture.select(false, true));
        assertSame(CombatPosture.RELOAD, CombatPosture.select(true, true));
    }

    @Test
    void aimTransitionsToggleStandingAimWithoutStartingAnAction() {
        ActivityPacket enter = ActivityPacket.combat(CombatPosture.AIM, false, ONLINE_ID, 1.5f, 4f, 2f, null);
        ActivityPacket exit = ActivityPacket.combat(CombatPosture.AIM, true, ONLINE_ID, 1.5f, 4f, 2f, null);

        assertEquals(ONLINE_ID, enter.onlineId());
        assertEquals(1.5f, enter.getX(), 0f);
        assertEquals(4f, enter.getY(), 0f);
        assertEquals(2f, enter.getZ(), 0f);
        assertSame(PlayerAimState.instance(), enter.getState());
        assertSame(State.Stage.Enter, enter.getStage());
        assertFalse(enter.substate());
        assertEquals(Boolean.TRUE, enter.param("aim"));
        assertEquals(Boolean.FALSE, enter.param("aim_floor"));
        assertEquals(Float.valueOf(0f), enter.param("aim_floor_distance"));
        assertNull(enter.param("variables"));
        assertTrue(enter.eventMap().isEmpty());

        assertSame(PlayerAimState.instance(), exit.getState());
        assertSame(State.Stage.Exit, exit.getStage());
        assertFalse(exit.substate());
        assertEquals(Boolean.FALSE, exit.param("aim"));
        assertEquals(Boolean.FALSE, exit.param("aim_floor"));
        assertEquals(Float.valueOf(0f), exit.param("aim_floor_distance"));
    }

    @Test
    void reloadUsesTheHeldWeaponAnimationAndEndsTheSameActionSubstate() {
        ActivityPacket enter = ActivityPacket.combat(CombatPosture.RELOAD, false, ONLINE_ID,
                1f, 2f, 0f, WeaponReloadType.BOLT_ACTION_NO_MAG);
        ActivityPacket exit = ActivityPacket.combat(CombatPosture.RELOAD, true, ONLINE_ID,
                1f, 3f, 0f, WeaponReloadType.BOLT_ACTION_NO_MAG);

        assertSame(PlayerActionsState.instance(), enter.getState());
        assertSame(State.Stage.Enter, enter.getStage());
        assertSame(State.Stage.Enter, enter.param("stage"));
        assertTrue(enter.substate());
        assertEquals(Boolean.FALSE, enter.param("sitonground"));
        assertEquals(Boolean.FALSE, enter.param("override"));
        assertEquals("", enter.param("primary"));
        assertEquals("", enter.param("secondary"));
        assertEquals(Float.valueOf(1f), enter.param("reload_speed"));
        Variables variables = assertInstanceOf(Variables.class, enter.param("variables"));
        assertEquals(Map.of("PerformingAction", "Reload", "WeaponReloadType", "boltactionnomag"), variables.get());

        assertEquals(ONLINE_ID, exit.onlineId());
        assertEquals(3f, exit.getY(), 0f);
        assertSame(PlayerActionsState.instance(), exit.getState());
        assertSame(State.Stage.Exit, exit.getStage());
        assertSame(State.Stage.Exit, exit.param("stage"));
        assertTrue(exit.substate());
        assertTrue(exit.eventMap().isEmpty());
    }

    @Test
    void missingReloadTypeUsesTheDefaultHandgunAnimation() {
        for (WeaponReloadType type : new WeaponReloadType[]{null, WeaponReloadType.NONE}) {
            ActivityPacket enter = ActivityPacket.combat(CombatPosture.RELOAD, false, ONLINE_ID, 1f, 2f, 0f, type);
            Variables variables = assertInstanceOf(Variables.class, enter.param("variables"));
            assertEquals("handgun", variables.get().get("WeaponReloadType"));
        }
    }

    @Test
    void idleHasNoIndependentStatePacket() {
        assertThrows(IllegalArgumentException.class,
                () -> ActivityPacket.combat(CombatPosture.IDLE, false, ONLINE_ID, 1f, 2f, 0f, null));
    }
}
