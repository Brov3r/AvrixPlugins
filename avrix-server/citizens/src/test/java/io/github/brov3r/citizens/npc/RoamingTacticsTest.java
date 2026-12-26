package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.npc.Personalities.Reaction;
import io.github.brov3r.citizens.npc.RoamingTactics.Action;
import io.github.brov3r.citizens.npc.RoamingTactics.Focus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoamingTacticsTest {
    private static final SurvivalRules.Combat RULES = new SurvivalRules.Combat(true, true,
            true, false, false, true, 0, 5, 25, 15, 1_500, 25);

    @Test
    void holdsGroundAgainstOnePursuerAndDefendsBeforeTheFirstBite() {
        assertEquals(Action.FACE, RoamingTactics.decide(Focus.SELF, 3, 1, 0, 80, RULES, Reaction.PAUSE, false));
        assertEquals(Action.DEFEND, RoamingTactics.decide(Focus.SELF, 2, 1, 0, 80, RULES, Reaction.PAUSE, false));
        assertEquals(Action.DEFEND, RoamingTactics.decide(Focus.SELF, 4, 0, 0, 80, RULES, Reaction.PAUSE, true));
        assertEquals(Action.NONE, RoamingTactics.decide(Focus.OTHER, 1, 1, 0, 80, RULES, Reaction.PAUSE, true));
    }

    @Test
    void distressChangesTheDecisionEvenInsideMeleeRange() {
        assertEquals(Action.WITHDRAW, RoamingTactics.decide(Focus.SELF, 1, 1, 0, 25, RULES, Reaction.IGNORE, true));
        assertEquals(Action.WITHDRAW, RoamingTactics.decide(Focus.SELF, 1, 2, 0, 80, RULES, Reaction.IGNORE, true));
        assertEquals(Action.DEFEND, RoamingTactics.decide(Focus.SELF, 1, 2, 1, 80, RULES, Reaction.IGNORE, true));
        assertEquals(Action.WITHDRAW, RoamingTactics.decide(Focus.SELF, 1, 3, 2, 80, RULES, Reaction.IGNORE, true));
    }

    @Test
    void rescueRequiresSupportAndDoesNotOverrideFlightOrDisabledCombat() {
        assertEquals(Action.INTERCEPT, RoamingTactics.decide(Focus.COMPANION, 4, 0, 1, 80, RULES,
                Reaction.IGNORE, false));
        assertEquals(Action.NONE, RoamingTactics.decide(Focus.COMPANION, 4, 0, 1, 80, RULES,
                Reaction.FLEE, false));
        assertEquals(Action.WITHDRAW, RoamingTactics.decide(Focus.SELF, 4, 0, 0, 80, RULES, Reaction.FLEE, false));
        assertEquals(Action.WITHDRAW, RoamingTactics.decide(Focus.SELF, 1, 1, 0, 80,
                SurvivalRules.defaults().combat(), Reaction.IGNORE, true));
    }

    @Test
    void warningPromptsTheWoundedToLeaveBeforeHealthyObservers() {
        assertFalse(RoamingTactics.leaveWarning(6, 90, null));
        assertTrue(RoamingTactics.leaveWarning(6, 40, null));
        assertTrue(RoamingTactics.leaveWarning(2, 90, null));
    }

    @Test
    void flankedSurvivorBreaksOutThroughTheOpenSide() {
        Citizen npc = new Citizen(UUID.randomUUID(), "Alice", false, List.of(), "", 0.5f, 0.5f, 0, 0f);
        RoamingTactics.Crowd crowd = new RoamingTactics.Crowd();
        crowd.observe(-1, 0);
        crowd.observe(1, 0);
        crowd.observe(0, -2);
        LocalPerception.Threat pressure = crowd.pressure(npc);
        Routines.Target exit = LocalPerception.escapeTarget(npc.x(), npc.y(), npc.z(), pressure.x(),
                pressure.y(), 5, (x, y, z) -> true);
        assertEquals(new Routines.Target(0, 5), exit);
    }

    @Test
    void imminentBiteTakesPrecedenceOverDistantPursuitOrAnUnrelatedZombie() {
        assertTrue(RoamingTactics.priority(Focus.COMPANION, 1.8) < RoamingTactics.priority(Focus.SELF, 3));
        assertTrue(RoamingTactics.priority(Focus.SELF, 1.8) < RoamingTactics.priority(Focus.COMPANION, 1.8));
        assertTrue(RoamingTactics.priority(Focus.SELF, 4) < RoamingTactics.priority(Focus.OTHER, 1));
    }
}
