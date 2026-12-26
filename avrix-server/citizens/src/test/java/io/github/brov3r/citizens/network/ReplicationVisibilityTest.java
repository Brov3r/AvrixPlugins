package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.movement.Climb;
import io.github.brov3r.citizens.npc.CitizenIndex;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicationVisibilityTest {

    @Test
    void lateObserverNeverRestartsAnExpiredActionWhileTheTickStillOwesCompletion() {
        UUID id = UUID.randomUUID();
        ActivityTimeline timeline = new ActivityTimeline();
        Audience<String> audience = new Audience<>(250L);
        List<String> started = new ArrayList<>();
        List<String> completed = new ArrayList<>();
        assertTrue(timeline.play(id, CitizenActivity.LOOT, 2_000L, 500L, () -> completed.add("loot")));
        audience.sync(List.of("first"), observer -> {
            if (ActivityPacket.usesActionState(timeline.snapshot(id, 501L))) {
                started.add(observer);
            }
            return true;
        }, started::remove);
        audience.sync(List.of("first", "late"), observer -> {
            if (ActivityPacket.usesActionState(timeline.snapshot(id, 2_500L))) {
                started.add(observer);
            }
            return true;
        }, started::remove);
        assertEquals(List.of("first"), started);
        assertTrue(timeline.performing(id));
        assertEquals(2, audience.snapshot().size());
        var due = timeline.expire(2_500L);
        assertEquals(1, due.size());
        due.getFirst().completed().run();
        assertEquals(List.of("loot"), completed);
        assertTrue(timeline.expire(2_501L).isEmpty());
    }

    @Test
    void interruptionClearsTheSnapshotForBothObserversBeforeCombat() {
        ActivityTimeline timeline = new ActivityTimeline();
        UUID id = UUID.randomUUID();
        assertTrue(timeline.play(id, CitizenActivity.DRINK, 3_000L, 0L));
        assertEquals(CitizenActivity.DRINK, timeline.snapshot(id, 0L));
        assertEquals(CitizenActivity.DRINK, timeline.snapshot(id, 1_000L));
        assertTrue(timeline.stop(id));
        assertNull(timeline.snapshot(id, 1_001L));
        assertTrue(Replication.shouldPlayHitReaction(100, 80, Replication.NO_HIT_MILLIS,
                1_001L, false, false));
        assertTrue(timeline.expire(3_000L).isEmpty());
    }

    @Test
    void newObserverCanStartAClimbOnlyOnTheDepartureSquareBeforeTranslation() {
        for (Climb edge : List.of(new Climb(10, 4, 10, 5, 1, false),
                new Climb(10, 4, 9, 4, 1, true), new Climb(10, 4, 11, 4, 1, false, true))) {
            assertTrue(Replication.atTakeoff(edge, 10.5f, 4.5f, 1));
            assertFalse(Replication.atTakeoff(edge, 10.5f, 4.5f, 0));
            assertFalse(Replication.atTakeoff(edge, 10.5f + (edge.nx() - edge.x()) * 0.1f,
                    4.5f + (edge.ny() - edge.y()) * 0.1f, 1));
            assertFalse(Replication.atTakeoff(edge, edge.nx() + 0.5f, edge.ny() + 0.5f, 1));
        }
        assertFalse(Replication.atTakeoff(null, 10.5f, 4.5f, 1));
    }

    @Test
    void firstShowGuardDefersOnlyFirstUnapprovedShow() {
        assertTrue(Replication.shouldDeferFirstShow(false, false));
        assertFalse(Replication.shouldDeferFirstShow(false, true));
        assertFalse(Replication.shouldDeferFirstShow(true, false));
        assertFalse(Replication.shouldDeferFirstShow(true, true));
    }

    @Test
    void constructorsPreserveDefaultBehaviourAndRequireGuard() {
        Replication legacy = new Replication(new CitizenIndex());
        Replication guarded = new Replication(new CitizenIndex(), citizen -> true);
        assertNotNull(legacy);
        assertNotNull(guarded);
        assertTrue(legacy.activeIds().isEmpty());
        assertTrue(guarded.activeIds().isEmpty());
        assertFalse(legacy.active(UUID.randomUUID()));
        assertFalse(guarded.active(UUID.randomUUID()));
        assertThrows(NullPointerException.class, () -> new Replication(null));
        assertThrows(NullPointerException.class,
                () -> new Replication(new CitizenIndex(), null));
    }
}
