package io.github.brov3r.citizens.npc;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import zombie.network.NetworkVariables;
import zombie.network.packets.character.ZombiePacket;
import zombie.pathfind.PathFindBehavior2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZombiePursuitTest {

    @Test
    void idleRecoveryGuidesDistantZombieButLeavesBiteRangeToOwner() {
        ZombiePacket source = new ZombiePacket();
        source.realState = NetworkVariables.ZombieState.Idle;
        source.realX = 12f;
        source.realY = 8f;
        ZombiePacket near = ZombiePursuit.prepareSnapshot(source, (short) 4);
        ZombiePursuit.guidePursuit(near, 12.5f, 8f, false);
        assertEquals(NetworkVariables.ZombieState.Idle, near.realState);
        assertEquals(0, near.predictionType);

        ZombiePacket distant = ZombiePursuit.prepareSnapshot(source, (short) 4);
        ZombiePursuit.guidePursuit(distant, 14f, 9f, false);
        assertEquals(NetworkVariables.ZombieState.WalkToward, distant.realState);
        assertTrue((distant.update & ZombiePacket.UpdateFlags.STATE) != 0);
        assertEquals(7, distant.predictionType);
        assertEquals(14f, distant.x);
        assertEquals(9f, distant.y);
        assertEquals(12f, distant.realX);
        assertEquals(8f, distant.realY);
    }

    @Test
    void recoveredAttackWalksTowardNewPositionWithoutMovingZombieOrEditingOwnerPacket() {
        ZombiePacket source = new ZombiePacket();
        source.realState = NetworkVariables.ZombieState.Attack;
        source.update = ZombiePacket.UpdateFlags.STATE;
        source.realX = 12.5f;
        source.realY = 8.5f;
        source.health = 750;
        ZombiePacket resumed = ZombiePursuit.prepareSnapshot(source, (short) 12);
        ZombiePursuit.resumeWalking(resumed, 15f, 9f);
        assertEquals(NetworkVariables.ZombieState.WalkToward, resumed.realState);
        assertEquals(7, resumed.predictionType);
        assertEquals(15f, resumed.x);
        assertEquals(9f, resumed.y);
        assertEquals(12.5f, resumed.realX);
        assertEquals(8.5f, resumed.realY);
        assertEquals(750, resumed.health);
        assertEquals(12, resumed.target);
        assertEquals(NetworkVariables.ZombieState.Attack, source.realState);
        assertEquals(0, source.predictionType);
    }

    @Test
    void authListRequiresContainmentAndLengthCap() {
        List<Short> ids = List.of((short) 5, (short) -2, (short) 7);

        assertTrue(ZombiePursuit.isValidAuthList(ids, (short) -2));
        assertTrue(ZombiePursuit.isValidAuthList(ids, (short) 7));
        assertFalse(ZombiePursuit.isValidAuthList(ids, (short) 9));
        assertFalse(ZombiePursuit.isValidAuthList(ids, (short) -1));
        assertFalse(ZombiePursuit.isValidAuthList(null, (short) 5));
        assertFalse(ZombiePursuit.isValidAuthList(List.<Short>of(), (short) 5));

        List<Short> capped = new ArrayList<>();
        for (int i = 0; i < ZombiePursuit.MAX_AUTH_IDS; i++) {
            capped.add((short) i);
        }
        assertTrue(ZombiePursuit.isValidAuthList(capped, (short) 511));

        capped.add((short) 600);
        assertFalse(ZombiePursuit.isValidAuthList(capped, (short) 511));
    }

    @Test
    void excludeZombieRemovesOnlySelectedEntryAndPreservesOrder() {
        List<Short> original = List.of((short) 5, (short) -2, (short) 7, (short) -1, (short) 0);
        List<Short> reduced = ZombiePursuit.excludeZombie(original, (short) -2);

        assertEquals(List.of((short) 5, (short) 7, (short) -1, (short) 0), reduced);
        assertEquals(List.of((short) 5, (short) -2, (short) 7, (short) -1, (short) 0), original);

        List<Short> duplicates = List.of((short) 5, (short) 7, (short) 5);
        assertEquals(List.of((short) 7, (short) 5),
                ZombiePursuit.excludeZombie(duplicates, (short) 5));

        List<Short> signed = List.of(Short.MIN_VALUE, (short) 12, (short) -7);
        assertEquals(List.of(Short.MIN_VALUE, (short) 12),
                ZombiePursuit.excludeZombie(signed, (short) -7));
    }

    @Test
    void targetAllowsRestoreOnlyWhenUnusedOrSamePlayer() {
        assertTrue(ZombiePursuit.targetAllowsRestore((short) -1, (short) 7));
        assertTrue(ZombiePursuit.targetAllowsRestore((short) 7, (short) 7));
        assertFalse(ZombiePursuit.targetAllowsRestore((short) 8, (short) 7));
        assertFalse(ZombiePursuit.targetAllowsRestore((short) -2, (short) 7));
    }

    @Test
    void observationGuardRequiresFreshStationaryFiniteMatchingHealthyPacket() {
        assertTrue(observation((short) 12, (short) 12, (short) 2500, (byte) 0, (short) 0,
                10.09f, 20f, 1f));
        assertTrue(observation((short) 12, (short) 12, (short) 2500, (byte) 0,
                (short) ZombiePursuit.MAX_REMOTE_UPDATE_AGE, 10.09f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 2500, (byte) 0, (short) -1,
                10f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 2500, (byte) 0,
                (short) (ZombiePursuit.MAX_REMOTE_UPDATE_AGE + 1), 10f, 20f, 1f));
        assertFalse(observation((short) 13, (short) 12, (short) 2500, (byte) 0, (short) 10,
                10f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 0, (byte) 0, (short) 10,
                10f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) -1, (byte) 0, (short) 10,
                10f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 2500, (byte) 1, (short) 10,
                10f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 2500, (byte) 0, (short) 10,
                10.11f, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 2500, (byte) 0, (short) 10,
                Float.NaN, 20f, 1f));
        assertFalse(observation((short) 12, (short) 12, (short) 2500, (byte) 0, (short) 10,
                Float.POSITIVE_INFINITY, 20f, 1f));
        assertFalse(ZombiePursuit.isRecentStationaryObservation((short) 12, (short) 12, (short) 2500,
                (byte) 0, (short) 10, 10f, 20f, 1f, Float.NaN, 20f, 1f));
    }

    @Test
    void prepareSnapshotForcesNeutralMovingAndPursuitFlags() {
        ZombiePacket source = new ZombiePacket();
        source.id = 42;
        source.update = (byte) (ZombiePacket.UpdateFlags.STATE
                | ZombiePacket.UpdateFlags.MOVING
                | ZombiePacket.UpdateFlags.VARIABLES
                | ZombiePacket.UpdateFlags.ZNOTZERO);
        source.x = 10f;
        source.y = 20f;
        source.z = (byte) 1;
        source.outfitId = 77;
        source.health = (short) 2500;
        source.walkType = NetworkVariables.WalkType.WT1;
        source.booleanVariables = (short) 3;
        source.dirAngleRads = 0.5f;
        source.realState = NetworkVariables.ZombieState.WalkToward;
        source.speedMod = (short) 555;
        source.predictionType = 2;
        source.realX = 10.05f;
        source.realY = 19.95f;
        source.realZ = (byte) 1;
        source.target = (short) -1;
        source.timeSinceSeenFlesh = (short) 120;
        source.skinTextureIndex = 9;

        ZombiePacket snapshot = ZombiePursuit.prepareSnapshot(source, (short) 7);

        assertNotSame(source, snapshot);
        assertEquals((byte) (source.update | ZombiePacket.UpdateFlags.TARGET
                | ZombiePacket.UpdateFlags.PATHFINDING | ZombiePacket.UpdateFlags.MOVING),
                snapshot.update);
        assertEquals((short) 7, snapshot.target);
        assertEquals((short) 0, snapshot.timeSinceSeenFlesh);
        assertEquals((short) 1, snapshot.speedMod);
        assertEquals((byte) 0, snapshot.predictionType);
        assertEquals(10.05f, snapshot.realX);
        assertEquals(19.95f, snapshot.realY);
        assertEquals((byte) 1, snapshot.realZ);
        assertEquals(10f, snapshot.x);
        assertEquals(20f, snapshot.y);
        assertEquals((byte) 1, snapshot.z);
        assertEquals(77, snapshot.outfitId);
        assertEquals((short) 2500, snapshot.health);
        assertEquals((short) 3, snapshot.booleanVariables);
        assertEquals(NetworkVariables.ZombieState.WalkToward, snapshot.realState);
        assertEquals(9, snapshot.skinTextureIndex);
        assertEquals(PathFindBehavior2.Goal.Character, snapshot.pfb.goal);

        assertEquals(source.update, (byte) (ZombiePacket.UpdateFlags.STATE
                | ZombiePacket.UpdateFlags.MOVING
                | ZombiePacket.UpdateFlags.VARIABLES
                | ZombiePacket.UpdateFlags.ZNOTZERO));
        assertEquals((short) -1, source.target);
        assertEquals((short) 120, source.timeSinceSeenFlesh);
        assertEquals((short) 555, source.speedMod);
        assertEquals((byte) 2, source.predictionType);
        assertEquals(10.05f, source.realX);
    }

    @Test
    void prepareSnapshotKeepsSourceRealPositionWhenMovingFlagWasAbsent() {
        ZombiePacket source = new ZombiePacket();
        source.id = 42;
        source.update = ZombiePacket.UpdateFlags.STATE;
        source.x = 10f;
        source.y = 20f;
        source.z = (byte) 1;
        source.realState = NetworkVariables.ZombieState.Idle;
        source.realX = 10.05f;
        source.realY = 19.95f;
        source.realZ = (byte) 1;

        ZombiePacket snapshot = ZombiePursuit.prepareSnapshot(source, (short) 7);

        assertEquals(10.05f, snapshot.realX);
        assertEquals(19.95f, snapshot.realY);
        assertEquals((byte) 1, snapshot.realZ);
        assertTrue((snapshot.update & ZombiePacket.UpdateFlags.MOVING) != 0);
        assertEquals((short) 1, snapshot.speedMod);
        assertEquals((byte) 0, snapshot.predictionType);
        assertEquals((short) 7, snapshot.target);
        assertEquals(PathFindBehavior2.Goal.Character, snapshot.pfb.goal);
    }

    private static boolean observation(short packetId, short zombieId, short health, byte predictionType,
                                       short lastRemoteUpdate, float realX, float realY, float realZ) {
        return ZombiePursuit.isRecentStationaryObservation(packetId, zombieId, health, predictionType,
                lastRemoteUpdate, realX, realY, realZ, 10f, 20f, 1f);
    }
}
