package com.avrix.api.mixins.server;

import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.commands.serverCommands.KickUserCommand;
import zombie.core.raknet.UdpConnection;

/**
 * Publishes accepted kicks from the native {@link KickUserCommand}.
 */
@Mixin(value = KickUserCommand.class, remap = false)
public class KickUserCommandMixin {

    private KickUserCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "Command()Ljava/lang/String;",
            at = @At(value = "INVOKE",
                    target = "Lzombie/core/raknet/UdpConnection;forceDisconnect(Ljava/lang/String;)V"),
            require = 1,
            allow = 1,
            remap = false
    )
    private void observeKick(
            UdpConnection connection, String description, Operation<Void> original,
            @Local(index = 1) String targetUsername
    ) {
        ServerConnectionEventDispatcher.requestKick(connection, targetUsername,
                () -> original.call(connection, description));
    }
}
