package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;
import zombie.network.NetworkVariables;
import zombie.network.packets.character.ZombiePacket;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZombieAttackSyncTest {

    @Test
    void cachedSnapshotMustDescribeTheLiveAttackerAndExactVictim() {
        ZombiePacket snapshot = attack();
        assertTrue(ZombieAttackSync.matches(snapshot, (short) -2, (short) 42));
        assertFalse(ZombieAttackSync.matches(snapshot, (short) 7, (short) 42));
        assertFalse(ZombieAttackSync.matches(snapshot, (short) -2, (short) 43));

        snapshot.realState = NetworkVariables.ZombieState.Lunge;
        assertFalse(ZombieAttackSync.matches(snapshot, (short) -2, (short) 42));
        snapshot.realState = NetworkVariables.ZombieState.Attack;
        snapshot.health = 0;
        assertFalse(ZombieAttackSync.matches(snapshot, (short) -2, (short) 42));
    }

    @Test
    void bothStateAndTargetMustBePresentOnTheWire() {
        ZombiePacket snapshot = attack();
        snapshot.update = ZombiePacket.UpdateFlags.STATE;
        assertFalse(ZombieAttackSync.matches(snapshot, snapshot.id, snapshot.target));
        snapshot.update = ZombiePacket.UpdateFlags.TARGET;
        assertFalse(ZombieAttackSync.matches(snapshot, snapshot.id, snapshot.target));
    }

    private static ZombiePacket attack() {
        ZombiePacket snapshot = new ZombiePacket();
        snapshot.id = -2;
        snapshot.target = 42;
        snapshot.realState = NetworkVariables.ZombieState.Attack;
        snapshot.health = 700;
        snapshot.update = ZombiePacket.UpdateFlags.STATE | ZombiePacket.UpdateFlags.TARGET
                | ZombiePacket.UpdateFlags.MOVING;
        return snapshot;
    }
}
