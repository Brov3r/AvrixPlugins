package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombatMemoryTest {

    @Test
    void initialStateHasNoActiveTarget() {
        CombatMemory memory = new CombatMemory();
        Citizen citizen = citizen(0f, 0f, 0);

        assertTrue(memory.expired(0L));
        assertNull(memory.source());
        assertEquals((short) -1, memory.targetId());
        assertEquals(CombatMemory.Reaction.IDLE, memory.reaction(citizen, 0L));
    }

    @Test
    void rememberStoresTargetAndReplacesPreviousObservation() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.PLAYER, (short) 7, 10f, 10f, 0, 1_000L, false);

        assertFalse(memory.expired(1_000L));
        assertEquals(CombatMemory.Source.PLAYER, memory.source());
        assertEquals((short) 7, memory.targetId());

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 42, 1f, 0f, 0, 2_000L, true);

        assertEquals(CombatMemory.Source.ZOMBIE, memory.source());
        assertEquals((short) 42, memory.targetId());
    }

    @Test
    void defaultReactionIsDefendForFreshTarget() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.PLAYER, (short) 1, 10f, 0f, 0, 1_000L, false);

        assertEquals(CombatMemory.Reaction.DEFEND,
                memory.reaction(citizen(0f, 0f, 0), 1_500L));
    }

    @Test
    void meleeReactionUsesContinuousSquaredTwoDimensionalDistance() {
        CombatMemory memory = new CombatMemory();
        Citizen citizen = citizen(0f, 0f, 0);

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 2, 2f, 0f, 0, 100L, false);
        assertEquals(CombatMemory.Reaction.MELEE, memory.reaction(citizen, 200L));

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 2, 2.01f, 0f, 0, 100L, false);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 200L));

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 2, 1.5f, 1.5f, 0, 100L, false);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 200L));

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 2, 1.5f, 1.3f, 0, 100L, false);
        assertEquals(CombatMemory.Reaction.MELEE, memory.reaction(citizen, 200L));
    }

    @Test
    void rangedReactionRequiresCapabilityAndRange() {
        CombatMemory memory = new CombatMemory();
        Citizen citizen = citizen(0f, 0f, 0);

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 5f, 0f, 0, 100L, true);
        assertEquals(CombatMemory.Reaction.RANGED, memory.reaction(citizen, 100L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 12f, 0f, 0, 100L, true);
        assertEquals(CombatMemory.Reaction.RANGED, memory.reaction(citizen, 100L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 12.01f, 0f, 0, 100L, true);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 100L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 8f, 8f, 0, 100L, true);
        assertEquals(CombatMemory.Reaction.RANGED, memory.reaction(citizen, 100L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 9f, 9f, 0, 100L, true);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 100L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 5f, 0f, 0, 100L, false);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 100L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 2f, 0f, 0, 100L, true);
        assertEquals(CombatMemory.Reaction.MELEE, memory.reaction(citizen, 100L));
    }

    @Test
    void differentFloorsNeverSelectMeleeOrRanged() {
        CombatMemory memory = new CombatMemory();
        Citizen citizen = citizen(0f, 0f, 0);

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 2, 1f, 0f, 1, 100L, false);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 200L));

        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 5f, 0f, -1, 100L, true);
        assertEquals(CombatMemory.Reaction.DEFEND, memory.reaction(citizen, 200L));
    }

    @Test
    void retreatUsesCurrentCitizenHealthAfterObservation() {
        CombatMemory memory = new CombatMemory();
        Citizen healthy = citizen(0f, 0f, 0).withHealth(26);
        Citizen low = healthy.withHealth(25);
        memory.remember(CombatMemory.Source.ZOMBIE, (short) 3, 1f, 0f, 0, 100L, true);

        assertEquals(CombatMemory.Reaction.MELEE, memory.reaction(healthy, 100L));
        assertEquals(CombatMemory.Reaction.RETREAT, memory.reaction(low, 100L));
        assertEquals(CombatMemory.Reaction.RETREAT,
                memory.reaction(healthy.withHealth(1), 100L));
        assertEquals(CombatMemory.Reaction.IDLE,
                new CombatMemory().reaction(low, 100L));
    }

    @Test
    void rememberValidatesSourceAndCoordinates() {
        CombatMemory memory = new CombatMemory();

        assertThrows(NullPointerException.class,
                () -> memory.remember(null, (short) 1, 0f, 0f, 0, 100L, false));
        assertThrows(IllegalArgumentException.class,
                () -> memory.remember(CombatMemory.Source.PLAYER, (short) 1, Float.NaN, 0f, 0,
                        100L, false));
        assertThrows(IllegalArgumentException.class,
                () -> memory.remember(CombatMemory.Source.PLAYER, (short) 1, 0f,
                        Float.POSITIVE_INFINITY, 0, 100L, false));

        assertTrue(memory.expired(100L));
        assertNull(memory.source());
    }

    @Test
    void staleTargetExpiresAfterTimeoutAndIsDiscarded() {
        CombatMemory memory = new CombatMemory();
        Citizen citizen = citizen(0f, 0f, 0);
        memory.remember(CombatMemory.Source.PLAYER, (short) 9, 10f, 0f, 0, 1_000L, true);

        assertFalse(memory.expired(10_999L));
        assertEquals(CombatMemory.Reaction.RANGED, memory.reaction(citizen, 10_999L));
        assertTrue(memory.expired(11_000L));
        assertNull(memory.source());
        assertEquals((short) -1, memory.targetId());

        memory.remember(CombatMemory.Source.ZOMBIE, (short) 11, 1f, 0f, 0, 2_000L, false);
        assertEquals(CombatMemory.Reaction.IDLE, memory.reaction(citizen, 12_000L));
        assertNull(memory.source());
        assertEquals((short) -1, memory.targetId());

        memory.remember(CombatMemory.Source.PLAYER, (short) 9, 10f, 0f, 0, 1_000L, true);
        memory.remember(CombatMemory.Source.PLAYER, (short) 9, 10f, 0f, 0, 9_000L, true);
        assertFalse(memory.expired(18_999L));
        assertTrue(memory.expired(19_000L));
    }

    @Test
    void reactionUsesCitizenPositionAgainstLastKnownAttackerCoordinates() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.PLAYER, (short) 1, 10f, 10f, 0, 100L, false);

        assertEquals(CombatMemory.Reaction.MELEE,
                memory.reaction(citizen(9f, 10f, 0), 200L));
        assertEquals(CombatMemory.Reaction.DEFEND,
                memory.reaction(citizen(0f, 10f, 0), 200L));
    }

    @Test
    void reactionRejectsNullCitizen() {
        CombatMemory memory = new CombatMemory();

        assertThrows(NullPointerException.class, () -> memory.reaction(null, 0L));
    }

    private static Citizen citizen(float x, float y, int z) {
        return new Citizen(UUID.randomUUID(), "Citizen", false, List.of(), "", x, y, z, 0f);
    }
}
