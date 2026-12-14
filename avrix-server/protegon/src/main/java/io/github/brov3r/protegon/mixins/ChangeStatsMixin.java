package io.github.brov3r.protegon.mixins;

import io.github.brov3r.protegon.modules.ChangeStatsModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.fields.character.OnlinePlayer;
import zombie.network.packets.character.ChangePlayerStatsPacket;

/**
 * Guards the server-side player-stat update packet.
 *
 * <p>The hook runs at the head of {@code ChangePlayerStatsPacket#processServer}, after
 * the packet framework has parsed the target player field. The policy checks whether the
 * sending connection may modify that parsed player before vanilla applies any field. A
 * kick or ban cancels the whole update before any field is changed.</p>
 */
@Mixin(ChangePlayerStatsPacket.class)
public final class ChangeStatsMixin {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChangeStatsMixin.class);

    @Shadow
    @Final
    private OnlinePlayer player;

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ChangeStatsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Cancels a foreign statistics update when the policy applies a kick or ban.
     *
     * @param packetType native packet type
     * @param connection connection that sent the packet
     * @param callback   injection callback provided by the mixin framework
     */
    @Inject(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;"
                    + "Lzombie/core/raknet/UdpConnection;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void protegon$guardChangeStats(
            PacketTypes.PacketType packetType,
            UdpConnection connection,
            CallbackInfo callback
    ) {
        boolean cancel;
        try {
            IsoPlayer targetPlayer = player == null ? null : player.getPlayer();
            cancel = ChangeStatsModule.shouldCancel(targetPlayer, connection);
        } catch (RuntimeException exception) {
            LOGGER.warn("Change-stats policy failed for '{}'; allowing the update",
                    connection == null ? "unknown" : connection.getUserName(), exception);
            cancel = false;
        }

        if (cancel) {
            callback.cancel();
        }
    }
}
