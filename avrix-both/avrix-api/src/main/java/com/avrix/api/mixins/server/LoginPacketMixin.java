package com.avrix.api.mixins.server;

import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.core.raknet.UdpConnection;
import zombie.network.packets.connection.LoginPacket;

/**
 * Publishes selected admission decisions from the server handler of {@link LoginPacket}.
 */
@Mixin(value = LoginPacket.class, remap = false)
public class LoginPacketMixin {

    private LoginPacketMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/core/raknet/UdpConnection;forceDisconnect(Ljava/lang/String;)V"),
            require = 1,
            remap = false
    )
    private void observeRejection(UdpConnection connection, String description, Operation<Void> original) {
        ServerConnectionEventDispatcher.observeLoginDisconnect(connection, description,
                () -> original.call(connection, description));
    }
}
