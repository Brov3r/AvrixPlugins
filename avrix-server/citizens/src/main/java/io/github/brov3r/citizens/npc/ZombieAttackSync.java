package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;
import zombie.network.NetworkVariables;
import zombie.network.PacketTypes;
import zombie.network.packets.character.ZombiePacket;
import zombie.network.packets.character.ZombieSynchronizationPacket;

/**
 * Relays a confirmed bite to observers before a later owner update can replace the Attack state.
 */
final class ZombieAttackSync {
    private static final Logger LOGGER = LoggerFactory.getLogger(ZombieAttackSync.class);
    private static final int ATTACK_FLAGS = ZombiePacket.UpdateFlags.STATE | ZombiePacket.UpdateFlags.TARGET;

    private ZombieAttackSync() {
    }

    /**
     * Sends the original owner snapshot once per accepted episode, before the victim's reaction.
     *
     * @param replication active citizen projections
     * @param zombie attacker whose owner packet was just applied and cached
     * @param target citizen projection visible to the owner
     * @param now monotonic time in milliseconds used for viewer synchronization leases
     */
    static void send(Replication replication, IsoZombie zombie, IsoPlayer target, long now) {
        UdpEngine engine = GameServer.udpEngine;
        UdpConnection owner = zombie.getOwner();
        short targetId = target.getOnlineID();
        if (engine == null || engine.connections.size() < 2 || owner == null
                || !matches(zombie.zombiePacket, zombie.getOnlineID(), targetId)) {
            return;
        }
        // The synchronization packet drains its own queue. ZombieList would replace client ownership.
        ZombieSynchronizationPacket packet = new ZombieSynchronizationPacket();
        for (UdpConnection viewer : engine.connections.toArray(UdpConnection[]::new)) {
            if (viewer == null || viewer == owner || viewer.getConnectedGUID() == owner.getConnectedGUID()) {
                continue;
            }
            try {
                if (replication.visiblePlayer(targetId, viewer) != target
                        || !viewer.RelevantTo(zombie.getX(), zombie.getY(), (viewer.getRelevantRange() - 2) * 10)) {
                    continue;
                }
                packet.hasNeighborPlayer = viewer.isNeighborPlayer() || ZombieFastSync.isActive(viewer, now);
                packet.sendQueue.add(zombie);
                ZombieEncounters.sendOrdered(viewer, PacketTypes.PacketType.ZombieSynchronizationReliable, packet);
            } catch (RuntimeException e) {
                packet.sendQueue.clear();
                LOGGER.warn("Failed to relay attack by zombie {} to connection {}",
                        zombie.getOnlineID(), viewer.getConnectedGUID(), e);
            }
        }
    }

    static boolean matches(ZombiePacket snapshot, short zombieId, short targetId) {
        return snapshot != null && ZombieEncounterRules.isValidZombieId(zombieId) && targetId >= 0
                && snapshot.id == zombieId && snapshot.target == targetId && snapshot.health > 0
                && snapshot.realState == NetworkVariables.ZombieState.Attack
                && (snapshot.update & ATTACK_FLAGS) == ATTACK_FLAGS;
    }
}
