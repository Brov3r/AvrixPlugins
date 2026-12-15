package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogueGreetingQueueTest {

    @Test
    void requestWaitsTwoTicksAndDetectsChangedCitizenSnapshots() {
        DialogueGreetingQueue<Object, Object> queue = new DialogueGreetingQueue<>(4);
        Object connection = new Object();
        Object player = new Object();
        UUID npcId = UUID.randomUUID();
        Citizen npc = citizen(npcId, "Alice", 0f, 0f, 100);

        assertTrue(queue.schedule(connection, player, npcId, npc, 10L));
        assertTrue(queue.schedule(connection, player, npcId, npc, 10L));
        assertTrue(queue.due(11L).isEmpty());
        List<DialogueGreetingQueue.Request<Object, Object>> due = queue.due(12L);
        assertEquals(1, due.size());

        DialogueGreetingQueue.Request<Object, Object> request = due.get(0);
        assertTrue(request.matches(npc));
        assertFalse(request.matches(npc.withHealth(75)));
        assertFalse(request.matches(npc.at(1f, 0f, 0, 0f)));
        assertFalse(request.matches(citizen(npcId, "Alice", 0f, 0f, 100)));
        assertFalse(request.matches(null));
    }

    @Test
    void manualChoiceAndDisconnectCancelQueuedRequests() {
        DialogueGreetingQueue<Object, Object> queue = new DialogueGreetingQueue<>(4);
        Object connectionOne = new Object();
        Object connectionTwo = new Object();
        Object playerOne = new Object();
        Object playerTwo = new Object();
        UUID firstNpcId = UUID.randomUUID();
        UUID secondNpcId = UUID.randomUUID();
        Citizen firstNpc = citizen(firstNpcId, "Alice", 0f, 0f, 100);
        Citizen secondNpc = citizen(secondNpcId, "Bob", 0f, 0f, 100);

        assertTrue(queue.schedule(connectionOne, playerOne, firstNpcId, firstNpc, 0L));
        assertTrue(queue.schedule(connectionOne, playerOne, secondNpcId, secondNpc, 0L));
        assertTrue(queue.schedule(connectionTwo, playerTwo, firstNpcId, firstNpc, 0L));

        queue.cancel(connectionOne, playerOne);
        List<DialogueGreetingQueue.Request<Object, Object>> remaining = queue.due(2L);
        assertEquals(1, remaining.size());
        assertSame(connectionTwo, remaining.get(0).connection());

        queue.removeConnection(connectionTwo);
        assertTrue(queue.isEmpty());
    }

    @Test
    void queueIsBoundedAndSpecificRequestCanBeRemoved() {
        DialogueGreetingQueue<Object, Object> queue = new DialogueGreetingQueue<>(2, 1);
        Object connection = new Object();
        Object player = new Object();
        Object otherConnection = new Object();
        Object otherPlayer = new Object();
        UUID npcId = UUID.randomUUID();
        UUID otherNpcId = UUID.randomUUID();
        Citizen npc = citizen(npcId, "Alice", 0f, 0f, 100);
        Citizen otherNpc = citizen(otherNpcId, "Bob", 0f, 0f, 100);

        assertTrue(queue.schedule(connection, player, npcId, npc, 0L));
        assertFalse(queue.schedule(otherConnection, otherPlayer, otherNpcId, otherNpc, 0L));
        DialogueGreetingQueue.Request<Object, Object> request = queue.due(2L).get(0);
        assertTrue(queue.remove(request));
        assertFalse(queue.remove(request));
        assertTrue(queue.schedule(otherConnection, otherPlayer, otherNpcId, otherNpc, 0L));
    }

    private static Citizen citizen(UUID id, String name, float x, float y, int health) {
        return new Citizen(id, name, false, List.of(), "", x, y, 0, 0f, Gait.WALK,
                false, false, health, List.of());
    }
}
