package com.avrix.api.mixins.server;

import com.avrix.api.utils.ModerationEvent.Target;
import com.avrix.api.utils.VanillaBanObservation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.commands.serverCommands.BanUserCommand;
import zombie.commands.serverCommands.UnbanUserCommand;
import zombie.core.raknet.UdpConnection;

/**
 * Observes ban and unban commands in {@link BanUserCommand} and {@link UnbanUserCommand}.
 * <p>
 * Wraps the {@code BanSystem.BanUser} call inside {@code Command()} of both target classes
 * so the account username state change is published as a moderation event.
 */
@Mixin(value = {BanUserCommand.class, UnbanUserCommand.class}, remap = false)
public class BanUserCommandMixin {

    private BanUserCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "Command()Ljava/lang/String;",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanUser(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;"
                            + "Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 1,
            allow = 1,
            remap = false
    )
    private String avrix$observeUserBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(Target.USERNAME, value, ban,
                () -> original.call(value, admin, reason, ban));
    }
}
