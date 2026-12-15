package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class CombatMemoryRetreatTest {

    @Test
    void customRetreatThresholdOverridesLegacyHealthBoundary() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.ZOMBIE, (short) 3, 1f, 0f, 0, 100L, false);

        assertEquals(CombatMemory.Reaction.RETREAT,
                memory.reaction(citizen(40), 200L, 40));
        assertEquals(CombatMemory.Reaction.MELEE,
                memory.reaction(citizen(41), 200L, 40));
        assertEquals(CombatMemory.Reaction.MELEE,
                memory.reaction(citizen(40), 200L));
    }

    @Test
    void staleCustomRetreatReactionIsIdleAndAttackerPositionIsRetained() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.PLAYER, (short) 5, 7.5f, -3.25f, 1, 1_000L, true);

        assertEquals(7.5f, memory.attackerX(), 0.0f);
        assertEquals(-3.25f, memory.attackerY(), 0.0f);
        assertEquals(1, memory.attackerZ());
        assertEquals(CombatMemory.Reaction.DEFEND,
                memory.reaction(citizen(80), 2_000L, 25));
        assertEquals(CombatMemory.Reaction.IDLE,
                memory.reaction(citizen(80), 11_000L, 25));
    }

    @Test
    void citizenAttackerIsRememberedAsDistinctSourceWithLastKnownPosition() {
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.CITIZEN, (short) -1, 4f, -2f, 0, 1_000L, false);

        assertEquals(CombatMemory.Source.CITIZEN, memory.source());
        assertNotEquals(CombatMemory.Source.PLAYER, memory.source());
        assertEquals((short) -1, memory.targetId());
        assertEquals(4f, memory.attackerX(), 0.0f);
        assertEquals(-2f, memory.attackerY(), 0.0f);
        assertEquals(CombatMemory.Reaction.DEFEND,
                memory.reaction(citizen(80), 1_500L, 25));
    }

    private static Citizen citizen(int health) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000901"),
                "Alice", false, List.of(), "", 0f, 0f, 0, 0f, Gait.WALK,
                false, true, health, List.of());
    }
}
