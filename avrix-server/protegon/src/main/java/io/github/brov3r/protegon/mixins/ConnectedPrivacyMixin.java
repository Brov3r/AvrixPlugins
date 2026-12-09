package io.github.brov3r.protegon.mixins;

import io.github.brov3r.protegon.modules.JoinPrivacyGuardModule;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.IConnection;
import zombie.network.PacketTypes;
import zombie.network.packets.INetworkPacket;

import java.util.List;

/**
 * Filters the {@link GameServer} player profiles and related extra info sent to a connection.
 *
 * <p>The connected-player packet contains coordinates, role, SteamID, XP, visuals, and
 * equipment. Vanilla sends it for every online player during login and again after a
 * {@code PlayerDataRequest}. The wrapped call only drops the packet itself, leaving the
 * surrounding custom-variable and equipment logic untouched. A client that later becomes
 * relevant requests the profile again and receives it then.</p>
 *
 * <p>The same class keeps the extra-info broadcast consistent with the profiles that were
 * actually sent, removes login-time duplicates, and releases per-connection knowledge on
 * disconnect.</p>
 */
@Mixin(GameServer.class)
public final class ConnectedPrivacyMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConnectedPrivacyMixin.class);

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ConnectedPrivacyMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Drops a connected-player packet that the receiving connection must not see yet.
     *
     * @param connection receiving connection
     * @param packetType native packet type
     * @param values     vanilla packet arguments
     * @param original   original send operation
     */
    @WrapOperation(
            method = "sendPlayerConnected(Lzombie/characters/IsoPlayer;"
                    + "Lzombie/network/IConnection;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/INetworkPacket;send("
                            + "Lzombie/network/IConnection;"
                            + "Lzombie/network/PacketTypes$PacketType;[Ljava/lang/Object;)V"
            )
    )
    private static void protegon$filterConnected(
            IConnection connection,
            PacketTypes.PacketType packetType,
            Object[] values,
            Operation<Void> original
    ) {
        if (packetType != PacketTypes.PacketType.ConnectedPlayer
                || values == null
                || values.length == 0
                || !(values[0] instanceof IsoPlayer player)) {
            original.call(connection, packetType, values);
            return;
        }

        if (!JoinPrivacyGuardModule.shouldSendConnected(player, connection)) {
            return;
        }

        original.call(connection, packetType, values);
        try {
            JoinPrivacyGuardModule.recordConnected(player, connection);
        } catch (RuntimeException ignored) {
            // Knowledge tracking must never break the vanilla profile send.
        }
    }

    /**
     * Filters the extra-info broadcast to connections that received the player profile.
     *
     * @param player   announced player
     * @param connection connection named by the vanilla call
     * @param original original broadcast operation
     */
    @WrapMethod(method = "sendPlayerExtraInfo(Lzombie/characters/IsoPlayer;"
            + "Lzombie/core/raknet/UdpConnection;)V")
    private static void protegon$filterExtraInfo(
            IsoPlayer player,
            UdpConnection connection,
            Operation<Void> original
    ) {
        List<UdpConnection> recipients = resolveExtraInfoRecipients(player, connection, false);
        if (recipients == null) {
            original.call(player, connection);
            return;
        }

        sendExtraInfo(recipients, player, false);
    }

    /**
     * Filters the forced extra-info broadcast to connections that received the profile.
     *
     * @param player   announced player
     * @param connection connection named by the vanilla call
     * @param forced   vanilla forced flag
     * @param original original broadcast operation
     */
    @WrapMethod(method = "sendPlayerExtraInfo(Lzombie/characters/IsoPlayer;"
            + "Lzombie/core/raknet/UdpConnection;Z)V")
    private static void protegon$filterForcedExtraInfo(
            IsoPlayer player,
            UdpConnection connection,
            boolean forced,
            Operation<Void> original
    ) {
        List<UdpConnection> recipients = resolveExtraInfoRecipients(player, connection, forced);
        if (recipients == null) {
            original.call(player, connection, forced);
            return;
        }

        sendExtraInfo(recipients, player, forced);
    }

    /**
     * Forgets one character when it leaves the world, keeping the rest of the connection
     * state for a possible respawn.
     *
     * @param player     disconnecting player
     * @param connection disconnecting connection
     * @param callback   injection callback provided by the mixin framework
     */
    @Inject(
            method = "disconnectPlayer(Lzombie/characters/IsoPlayer;"
                    + "Lzombie/network/IConnection;)V",
            at = @At("HEAD")
    )
    private static void protegon$forgetDisconnectedPlayer(
            IsoPlayer player,
            IConnection connection,
            CallbackInfo callback
    ) {
        try {
            JoinPrivacyGuardModule.onPlayerDisconnect(player);
        } catch (RuntimeException ignored) {
            // Cleanup must never block a disconnect.
        }
    }

    /**
     * Releases all per-connection knowledge when the network session is closed for good.
     *
     * @param connection disconnecting connection
     * @param reason     vanilla disconnect reason
     * @param callback   injection callback provided by the mixin framework
     */
    @Inject(
            method = "disconnect(Lzombie/core/raknet/UdpConnection;Ljava/lang/String;)V",
            at = @At("HEAD")
    )
    private static void protegon$forgetDisconnectedConnection(
            UdpConnection connection,
            String reason,
            CallbackInfo callback
    ) {
        try {
            JoinPrivacyGuardModule.onConnectionDisconnect(connection);
        } catch (RuntimeException ignored) {
            // Cleanup must never block a disconnect.
        }
    }

    private static List<UdpConnection> resolveExtraInfoRecipients(
            IsoPlayer player,
            UdpConnection connection,
            boolean forced
    ) {
        try {
            return JoinPrivacyGuardModule.extraInfoRecipients(player, connection, forced);
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to resolve extra-info recipients; sending vanilla extra info", exception);
            return null;
        }
    }

    private static void sendExtraInfo(List<UdpConnection> recipients, IsoPlayer player, boolean forced) {
        for (UdpConnection target : recipients) {
            INetworkPacket.send(target, PacketTypes.PacketType.ExtraInfo, player, forced);
        }
    }
}
