package io.github.brov3r.citizens.mixins;

import io.github.brov3r.citizens.Main;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.fields.IDShort;
import zombie.network.packets.character.PlayerDataRequestPacket;

/**
 * Mixin for {@link PlayerDataRequestPacket} that forwards player data requests after the native server
 * processing to the Citizens plugin when the requested identifier is not a real online player.
 */
@Mixin(value = PlayerDataRequestPacket.class, remap = false)
public class PlayerDataRequestMixin {

    /**
     * Forwards the requested identifier to the active citizen service after {@code processServer} finishes.
     *
     * @param packetType packet type supplied by the network dispatcher
     * @param connection client connection that sent the packet
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At("TAIL"),
            remap = false)
    private void onProcessServer(PacketTypes.PacketType packetType, UdpConnection connection, CallbackInfo callback) {
        short id = ((IDShort) (Object) this).getID();
        Main.handlePlayerDataRequest(id, connection);
    }
}
