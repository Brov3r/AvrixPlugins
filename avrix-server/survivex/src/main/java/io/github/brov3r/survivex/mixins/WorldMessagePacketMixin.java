package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.moderation.Restrictions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.packets.WorldMessagePacket;

/**
 * Cancels the server-side world message broadcast for text-restricted connections.
 * <p>
 * The check uses the authenticated connection username and every player slot of the issuing
 * connection, so a restricted user cannot bypass the restriction by using another local player name
 * on a shared connection. Packet fields are not used to identify the sender, and a blocked attempt
 * sends one personal notice to the first restricted identity of the connection.
 */
@Mixin(value = WorldMessagePacket.class, remap = false)
public class WorldMessagePacketMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private WorldMessagePacketMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Stops processing before any broadcast, logging or Discord forwarding happens and notifies the
     * restricted sender.
     *
     * @param packetType packet type being processed, unused by the restriction check
     * @param connection connection that sent the world message
     * @param callback   injection callback used to cancel vanilla processing
     */
    @Inject(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void survivex$skipGaggedWorldMessage(
            final PacketTypes.PacketType packetType, final UdpConnection connection, final CallbackInfo callback
    ) {
        if (connection == null) {
            return;
        }
        String username = restrictedUsername(connection);
        if (username == null) {
            return;
        }
        callback.cancel();
        Restrictions.notifyGaggedAttempt(username);
    }

    /**
     * Finds the first restricted identity owned by a connection.
     * <p>
     * Player slots are checked before the authenticated connection username, which keeps the
     * split-screen protection of the existing restriction check.
     *
     * @param connection connection whose slots and authenticated username are inspected
     * @return username of the first restricted slot or account, or {@code null} when the connection
     *         may send world messages
     */
    private static String restrictedUsername(final UdpConnection connection) {
        IsoPlayer[] players = connection.players;
        if (players != null) {
            for (IsoPlayer player : players) {
                if (player != null && Restrictions.isGagged(player.getUsername())) {
                    return player.getUsername();
                }
            }
        }
        String username = connection.getUserName();
        return Restrictions.isGagged(username) ? username : null;
    }
}
