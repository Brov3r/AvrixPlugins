package com.avrix.api.mixins.server;

import com.avrix.api.utils.ModerationEvent.Target;
import com.avrix.api.utils.VanillaBanObservation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.commands.serverCommands.BanUserCommand;
import zombie.core.raknet.UdpConnection;

/**
 * Observes account IP bans in {@link BanUserCommand}.
 * <p>
 * Wraps the {@code BanSystem.BanUserByIP} call inside {@code Command()} so the account IP
 * ban state change is published as a moderation event.
 */
@Mixin(value = BanUserCommand.class, remap = false)
public class AccountIpBanCommandMixin {

    private AccountIpBanCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "Command()Ljava/lang/String;",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanUserByIP(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;"
                            + "Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 1,
            allow = 1,
            remap = false
    )
    private String avrix$observeAccountIpBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(Target.ACCOUNT_IP, value, ban,
                () -> original.call(value, admin, reason, ban));
    }
}
