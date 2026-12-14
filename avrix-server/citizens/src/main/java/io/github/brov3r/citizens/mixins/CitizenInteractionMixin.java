package io.github.brov3r.citizens.mixins;

import io.github.brov3r.citizens.network.CitizenInteractions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;

/**
 * Mixin for {@link PacketTypes.PacketType} that intercepts server-side packet parsing before vanilla
 * deserialization to politely refuse unsupported interactions targeting active citizen NPCs.
 */
@Mixin(value = PacketTypes.PacketType.class, remap = false)
public class CitizenInteractionMixin {

    /**
     * Cancels vanilla parsing when the packet is an unsupported interaction with a visible citizen NPC.
     *
     * @param reader        packet payload reader
     * @param connection    client connection that sent the packet
     * @param arrivalTimeMs packet arrival timestamp in milliseconds
     * @param callback      injection callback provided by the mixin framework
     */
    @Inject(
            method = "onServerPacket(Lzombie/core/network/ByteBufferReader;"
                    + "Lzombie/core/raknet/UdpConnection;J)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/INetworkPacket;parseServer("
                            + "Lzombie/core/network/ByteBufferReader;"
                            + "Lzombie/core/raknet/UdpConnection;)V"
            ),
            cancellable = true,
            remap = false
    )
    private void onServerPacket(
            ByteBufferReader reader, UdpConnection connection, long arrivalTimeMs, CallbackInfo callback
    ) {
        if (CitizenInteractions.handleServerPacket((PacketTypes.PacketType) (Object) this, reader, connection)) {
            callback.cancel();
        }
    }
}
