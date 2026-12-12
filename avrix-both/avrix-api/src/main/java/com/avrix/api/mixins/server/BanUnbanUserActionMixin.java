package com.avrix.api.mixins.server;

import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import zombie.core.raknet.UdpConnection;
import zombie.network.packets.BanUnbanUserActionPacket;

/**
 * Publishes accepted admin panel kicks from {@link BanUnbanUserActionPacket}.
 */
@Mixin(value = BanUnbanUserActionPacket.class, remap = false)
public class BanUnbanUserActionMixin {

    @Shadow
    private String username;

    private BanUnbanUserActionMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/core/raknet/UdpConnection;forceDisconnect(Ljava/lang/String;)V"),
            require = 1,
            allow = 1,
            remap = false
    )
    private void observeKick(UdpConnection connection, String description, Operation<Void> original) {
        ServerConnectionEventDispatcher.requestKick(connection, username, () -> original.call(connection, description));
    }
}
