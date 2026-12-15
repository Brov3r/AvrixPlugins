package com.avrix.api.mixins.server;

import com.avrix.api.utils.ModerationEvent.Target;
import com.avrix.api.utils.VanillaBanObservation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.commands.serverCommands.BanSteamIDCommand;
import zombie.commands.serverCommands.UnbanSteamIDCommand;
import zombie.core.raknet.UdpConnection;

/**
 * Observes SteamID bans and unbans from {@link BanSteamIDCommand} and {@link UnbanSteamIDCommand}.
 * <p>
 * Wraps {@code BanSystem.BanUserBySteamID(String, UdpConnection, String, boolean)} in both commands
 * so the native call is routed through {@link VanillaBanObservation#observe} for the
 * {@link Target#STEAM_ID} target while preserving its result.
 */
@Mixin(value = {BanSteamIDCommand.class, UnbanSteamIDCommand.class}, remap = false)
public class SteamIdBanCommandMixin {

    private SteamIdBanCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "Command()Ljava/lang/String;",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanUserBySteamID(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 1,
            allow = 1,
            remap = false
    )
    private String avrix$observeSteamIdBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(
                Target.STEAM_ID, value, ban, () -> original.call(value, admin, reason, ban));
    }
}
