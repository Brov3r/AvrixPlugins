package io.github.brov3r.citizens.mixins;

import io.github.brov3r.citizens.Main;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.packets.WaveSignalPacket;

/**
 * Mixin for {@link WaveSignalPacket} that suppresses radio transmissions consumed by citizen
 * dialogue before the packet is redistributed.
 */
@Mixin(value = WaveSignalPacket.class, remap = false)
public class CitizenRadioMixin {

    /**
     * Radio transmission text carried by the packet.
     */
    @Shadow
    String msg;

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private CitizenRadioMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Suppresses the server radio transmission when the dialogue service consumes its text.
     *
     * @param packetType native packet type
     * @param connection connection that sent the packet
     * @param callback   injection callback used to cancel vanilla processing
     */
    @Inject(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;"
                    + "Lzombie/core/raknet/UdpConnection;)V",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private void citizens$suppressRadio(
            PacketTypes.PacketType packetType,
            UdpConnection connection,
            CallbackInfo callback
    ) {
        if (Main.radio(connection, msg)) {
            callback.cancel();
        }
    }
}
