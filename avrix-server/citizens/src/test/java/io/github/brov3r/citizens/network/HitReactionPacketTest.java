package io.github.brov3r.citizens.network;

import org.junit.jupiter.api.Test;
import zombie.ai.State;
import zombie.ai.states.PlayerActionsState;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for non-lethal hit reaction packet construction.
 */
class HitReactionPacketTest {
    private static final short ONLINE_ID = 23;

    /**
     * Verifies that the hit event uses a player actions execute substate with only the hit event.
     */
    @Test
    void executePacketReportsHitEventWithoutChangingActionState() {
        HitReactionPacket packet = HitReactionPacket.execute(ONLINE_ID, 1.5f, -2.5f, 1f);

        assertSame(PlayerActionsState.instance(), packet.getState());
        assertEquals(State.Stage.Execute, packet.getStage());
        assertTrue(packet.substate());
        assertEquals(ONLINE_ID, packet.onlineId());
        assertEquals(1.5f, packet.getX(), 0f);
        assertEquals(-2.5f, packet.getY(), 0f);
        assertEquals(1f, packet.getZ(), 0f);
        assertNull(packet.param("stage"));
        assertNull(packet.param("variables"));
        assertEquals(Map.of("washit", ""), packet.eventMap());
    }
}
