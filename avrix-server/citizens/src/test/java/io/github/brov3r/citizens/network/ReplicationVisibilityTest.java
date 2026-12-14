package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.npc.CitizenIndex;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicationVisibilityTest {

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
