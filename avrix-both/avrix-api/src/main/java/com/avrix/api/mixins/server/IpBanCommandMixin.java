package com.avrix.api.mixins.server;

import com.avrix.api.utils.ModerationEvent.Target;
import com.avrix.api.utils.VanillaBanObservation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.commands.serverCommands.BanIPCommand;
import zombie.commands.serverCommands.UnbanIPCommand;
import zombie.core.raknet.UdpConnection;

/**
 * Observes IP bans and unbans from {@link BanIPCommand} and {@link UnbanIPCommand}.
 * <p>
 * Wraps {@code BanSystem.BanIP(String, UdpConnection, String, boolean)} in both commands
 * so the native call is routed through {@link VanillaBanObservation#observe} for the
 * {@link Target#IP} target while preserving its result.
 */
@Mixin(value = {BanIPCommand.class, UnbanIPCommand.class}, remap = false)
public class IpBanCommandMixin {

    private IpBanCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "Command()Ljava/lang/String;",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanIP(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;Ljava/lang/String;Z)"
                            + "Ljava/lang/String;"),
            require = 1,
            allow = 1,
            remap = false
    )
    private String avrix$observeIpBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(
                Target.IP, value, ban, () -> original.call(value, admin, reason, ban));
    }
}
