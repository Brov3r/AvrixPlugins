package com.avrix.api.mixins.server;

import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.avrix.api.utils.ModerationEvent.Target;
import com.avrix.api.utils.VanillaBanObservation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import zombie.core.raknet.UdpConnection;
import zombie.network.packets.BanUnbanUserActionPacket;

/**
 * Publishes accepted admin panel kicks and observes manual bans and unbans from
 * {@link BanUnbanUserActionPacket}.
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

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanUser(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;"
                            + "Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 2,
            allow = 2,
            remap = false
    )
    private String avrix$observeUserBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(Target.USERNAME, value, ban,
                () -> original.call(value, admin, reason, ban));
    }

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanUserByIP(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;"
                            + "Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 2,
            allow = 2,
            remap = false
    )
    private String avrix$observeAccountIpBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(Target.ACCOUNT_IP, value, ban,
                () -> original.call(value, admin, reason, ban));
    }

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanIP(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;"
                            + "Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 1,
            allow = 1,
            remap = false
    )
    private String avrix$observeIpBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(Target.IP, value, ban,
                () -> original.call(value, admin, reason, ban));
    }

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/BanSystem;BanUserBySteamID(Ljava/lang/String;"
                            + "Lzombie/core/raknet/UdpConnection;"
                            + "Ljava/lang/String;Z)Ljava/lang/String;"),
            require = 2,
            allow = 2,
            remap = false
    )
    private String avrix$observeSteamIdBan(
            String value, UdpConnection admin, String reason, boolean ban, Operation<String> original
    ) {
        return VanillaBanObservation.observe(Target.STEAM_ID, value, ban,
                () -> original.call(value, admin, reason, ban));
    }
}
