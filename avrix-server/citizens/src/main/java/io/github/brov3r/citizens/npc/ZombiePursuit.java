package io.github.brov3r.citizens.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.network.NetworkVariables;
import zombie.network.PacketTypes;
import zombie.network.packets.character.ZombieListPacket;
import zombie.network.packets.character.ZombiePacket;
import zombie.pathfind.PathFindBehavior2;
import zombie.popman.NetworkZombieManager;

/**
 * One-shot vanilla packet recovery for missed pursuit and stationary post-attack states.
 */
final class ZombiePursuit {

    private static final byte PURSUIT_UPDATE_FLAGS = (byte) (ZombiePacket.UpdateFlags.TARGET
            | ZombiePacket.UpdateFlags.PATHFINDING | ZombiePacket.UpdateFlags.MOVING);
    private static final short NEUTRAL_SPEED_MOD = 1;
    private static final byte LUNGE = 5;
    private static final byte LUNGE_HALF = 6;
    private static final byte WALK_TOWARD = 7;

    static final int MAX_AUTH_IDS = 512;
    static final int MAX_REMOTE_UPDATE_AGE = 2000;
    static final float POSITION_EPSILON = 0.1f;

    /**
     * Prevents instantiation of the static pursuit recovery helper.
     *
     * @throws UnsupportedOperationException always
     */
    private ZombiePursuit() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Restores pursuit for one recently observed stationary zombie owned by the connection.
     *
     * <p>The recovery sends the ownership list without the zombie, then one reliable synchronized
     * snapshot, and always restores the exact original ownership list in a finally block. Server
     * ownership, game state and the zombie packet cache are never modified.
     *
     * @param owner fully connected existing owner of the zombie
     * @param zombie stationary zombie whose cached packet belongs to the current owner
     * @param player player whose online id becomes the pursuit target
     * @param afterAttack whether matching owner samples confirmed a stalled attack
     * @return true only when the synchronization snapshot and restored ownership list were sent
     */
    static boolean restore(UdpConnection owner, IsoZombie zombie, IsoPlayer player, boolean afterAttack) {
        if (owner == null || !owner.isFullyConnected() || zombie == null || player == null) {
            return false;
        }
        if (zombie.getOwner() != owner) {
            return false;
        }
        short zombieId = zombie.getOnlineID();
        if (!ZombieEncounterRules.isValidZombieId(zombieId)) {
            return false;
        }
        short playerId = player.getOnlineID();
        if (playerId < 0 || !Float.isFinite(player.getX()) || !Float.isFinite(player.getY())) {
            return false;
        }
        if (!zombie.isAlive() || (zombie.getTarget() != null && zombie.getTarget() != player)) {
            return false;
        }
        ZombiePacket source = zombie.zombiePacket;
        if (source == null) {
            return false;
        }
        if (afterAttack && (source.target != playerId || !postAttackState(source.realState))) {
            return false;
        }
        // A lunge predicts the target position even when successive actual positions are unchanged.
        byte prediction = source.predictionType;
        if (afterAttack && source.realState == NetworkVariables.ZombieState.Lunge
                && (prediction == LUNGE || prediction == LUNGE_HALF)) {
            prediction = 0;
        }
        if (!isRecentStationaryObservation(source.id, zombieId, source.health,
                prediction, zombie.lastRemoteUpdate,
                source.realX, source.realY, source.realZ,
                zombie.getX(), zombie.getY(), zombie.getZ())) {
            return false;
        }
        if (!targetAllowsRestore(source.target, playerId)) {
            return false;
        }
        if (zombie.realState != source.realState
                || (!afterAttack && source.realState != NetworkVariables.ZombieState.Idle)) {
            return false;
        }
        if (isGrappling(zombie, source)) {
            return false;
        }
        ZombieListPacket original = new ZombieListPacket();
        int snapshotHash = NetworkZombieManager.getInstance().getZombieAuth(owner, original);
        // A changed list means the normal replication pass owns the next update, so leave it alone.
        if (snapshotHash != owner.getZombieListHash()) {
            return false;
        }
        if (!isValidAuthList(original.zombiesAuth, zombieId)) {
            return false;
        }
        ZombieListPacket reduced = new ZombieListPacket();
        reduced.zombiesAuth.addAll(excludeZombie(original.zombiesAuth, zombieId));
        ZombiePacket snapshot = prepareSnapshot(source, playerId);
        guidePursuit(snapshot, player.getX(), player.getY(), afterAttack);
        snapshot.pfb.target.set(player);
        try {
            sendOrdered(owner, PacketTypes.PacketType.ZombieList, reduced::write);
            sendOrdered(owner, PacketTypes.PacketType.ZombieSynchronizationReliable, writer -> {
                // The nearby visible NPC counts as a neighbor, keeping the client's 200 ms zombie
                // send period instead of 4000 ms; vanilla refresh restores it within 3800 ms.
                writer.putBoolean(true);
                writer.putShort((short) 1);
                snapshot.write(writer);
            });
        } finally {
            sendOrdered(owner, PacketTypes.PacketType.ZombieList, original::write);
        }
        return true;
    }

    /**
     * Checks whether an ownership list is bounded and contains the selected zombie identifier.
     *
     * @param ids online zombie identifiers reported by the owner
     * @param zombieId selected online zombie identifier
     * @return true when the list is non-empty, capped, contains the id and the id is selectable
     */
    static boolean isValidAuthList(List<Short> ids, short zombieId) {
        if (!ZombieEncounterRules.isValidZombieId(zombieId) || ids == null || ids.isEmpty()
                || ids.size() > MAX_AUTH_IDS) {
            return false;
        }
        return ids.contains(Short.valueOf(zombieId));
    }

    /**
     * Checks whether a cached packet target allows restoring the same pursuit player.
     *
     * @param packetTarget target online id cached in the zombie packet
     * @param playerId desired pursuit player online id
     * @return true when the cached target is unused or already points to the same player
     */
    static boolean targetAllowsRestore(short packetTarget, short playerId) {
        return packetTarget == -1 || packetTarget == playerId;
    }

    /**
     * Checks whether a cached packet is a fresh stationary observation from the owning client.
     *
     * @param packetId online zombie id stored in the cached packet
     * @param zombieId current online zombie id
     * @param packetHealth cached zombie health in packet units
     * @param predictionType cached movement prediction type
     * @param lastRemoteUpdate age in milliseconds of the last client remote update
     * @param realX cached real x coordinate
     * @param realY cached real y coordinate
     * @param realZ cached real z coordinate
     * @param actualX current zombie x coordinate
     * @param actualY current zombie y coordinate
     * @param actualZ current zombie z coordinate
     * @return true when id and health match, the observation is recent and the cached position is stationary
     */
    static boolean isRecentStationaryObservation(short packetId, short zombieId, short packetHealth,
                                                  byte predictionType, short lastRemoteUpdate,
                                                  float realX, float realY, float realZ,
                                                  float actualX, float actualY, float actualZ) {
        return packetId == zombieId && packetHealth > 0
                && lastRemoteUpdate >= 0 && lastRemoteUpdate <= MAX_REMOTE_UPDATE_AGE
                && predictionType == 0
                && samePosition(realX, actualX)
                && samePosition(realY, actualY)
                && samePosition(realZ, actualZ);
    }

    /**
     * Returns a copy of the ownership list without the first occurrence of the selected zombie.
     *
     * @param ids full original ownership list
     * @param zombieId selected online zombie identifier to exclude once
     * @return new list preserving the order and values of every other entry
     */
    static List<Short> excludeZombie(List<Short> ids, short zombieId) {
        List<Short> result = new ArrayList<>(ids);
        result.remove(Short.valueOf(zombieId));
        return result;
    }

    /**
     * Creates a detached pursuit snapshot from the cached packet without modifying the source.
     *
     * <p>The MOVING flag is forced with prediction type zero and neutral speed mod one because the
     * existing-zombie client parse path consumes the raw speed mod without scaling and defaults it
     * to one thousand when MOVING is absent. Source flags and real coordinates are preserved.
     *
     * @param source cached server packet belonging to the selected zombie
     * @param targetId online player id to encode as pursuit target
     * @return new snapshot with target, pathfinding and explicit neutral movement fields
     */
    static ZombiePacket prepareSnapshot(ZombiePacket source, short targetId) {
        ZombiePacket snapshot = new ZombiePacket();
        snapshot.copy(source);
        snapshot.target = targetId;
        snapshot.timeSinceSeenFlesh = 0;
        snapshot.predictionType = 0;
        snapshot.speedMod = NEUTRAL_SPEED_MOD;
        snapshot.realX = source.realX;
        snapshot.realY = source.realY;
        snapshot.realZ = source.realZ;
        snapshot.pfb.goal = PathFindBehavior2.Goal.Character;
        snapshot.update = (byte) (snapshot.update | PURSUIT_UPDATE_FLAGS);
        return snapshot;
    }

    static boolean postAttackState(NetworkVariables.ZombieState state) {
        return state == NetworkVariables.ZombieState.Attack
                || state == NetworkVariables.ZombieState.Lunge
                || state == NetworkVariables.ZombieState.Idle;
    }

    static void guidePursuit(ZombiePacket snapshot, float targetX, float targetY, boolean afterAttack) {
        // A target alone can leave a stationary owner in Idle. Let vanilla handle close bites.
        if (afterAttack || !ZombieEncounterRules.withinAttackRange(
                snapshot.realX, snapshot.realY, targetX, targetY, false)) {
            resumeWalking(snapshot, targetX, targetY);
        }
    }

    static void resumeWalking(ZombiePacket snapshot, float targetX, float targetY) {
        snapshot.realState = NetworkVariables.ZombieState.WalkToward;
        snapshot.update |= ZombiePacket.UpdateFlags.STATE;
        snapshot.x = targetX;
        snapshot.y = targetY;
        snapshot.z = snapshot.realZ;
        snapshot.predictionType = WALK_TOWARD;
    }

    private static boolean samePosition(float packetCoordinate, float actualCoordinate) {
        return Float.isFinite(packetCoordinate) && Float.isFinite(actualCoordinate)
                && Math.abs(packetCoordinate - actualCoordinate) <= POSITION_EPSILON;
    }

    private static boolean isGrappling(IsoZombie zombie, ZombiePacket packet) {
        if (zombie.isGrappling() || zombie.isBeingGrappled() || zombie.getGrappledBy() != null) {
            return true;
        }
        String sharedGrappleType = zombie.getSharedGrappleType();
        if (sharedGrappleType != null && !sharedGrappleType.isEmpty()) {
            return true;
        }
        if ((packet.update & ZombiePacket.UpdateFlags.GRAPPLED) != 0) {
            return true;
        }
        if (packet.grappledBy != null && (packet.grappledBy.getPlayer() != null
                || packet.grappledBy.getId() != -1)) {
            return true;
        }
        return packet.sharedGrappleType != null && !packet.sharedGrappleType.isEmpty();
    }

    private static void sendOrdered(UdpConnection owner, PacketTypes.PacketType type,
                                    Consumer<ByteBufferWriter> payload) {
        ByteBufferWriter writer = owner.startPacket();
        try {
            type.doPacket(writer);
            payload.accept(writer);
            owner.endPacket();
        } catch (RuntimeException | Error failure) {
            owner.cancelPacket();
            throw failure;
        }
    }
}
