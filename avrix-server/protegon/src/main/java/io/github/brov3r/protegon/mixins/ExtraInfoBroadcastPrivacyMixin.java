package io.github.brov3r.protegon.mixins;

import io.github.brov3r.protegon.modules.JoinPrivacyGuardModule;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.commands.serverCommands.GodModePlayerCommand;
import zombie.commands.serverCommands.InvisiblePlayerCommand;
import zombie.commands.serverCommands.NoClipPlayerCommand;
import zombie.network.PacketTypes;

/**
 * Filters extra-info broadcasts from the player flag commands to viewers that know the player.
 *
 * <p>{@link GodModePlayerCommand}, {@link InvisiblePlayerCommand}, and
 * {@link NoClipPlayerCommand} broadcast an {@code ExtraInfo} packet to every connection.
 * The wrapped broadcast replaces it with per-connection delivery restricted to the
 * player's own connection and connections that received the player profile.</p>
 */
@Mixin({
        GodModePlayerCommand.class,
        InvisiblePlayerCommand.class,
        NoClipPlayerCommand.class
})
public final class ExtraInfoBroadcastPrivacyMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ExtraInfoBroadcastPrivacyMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Replaces an extra-info broadcast with per-connection delivery.
     *
     * @param packetType native packet type
     * @param values     vanilla packet arguments
     * @param original   original broadcast operation
     */
    @WrapOperation(
            method = "Command()Ljava/lang/String;",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/INetworkPacket;sendToAll("
                            + "Lzombie/network/PacketTypes$PacketType;[Ljava/lang/Object;)V"
            )
    )
    private void protegon$filterExtraInfoBroadcast(
            PacketTypes.PacketType packetType,
            Object[] values,
            Operation<Void> original
    ) {
        if (JoinPrivacyGuardModule.dispatchPlayerStateBroadcast(packetType, values)) {
            return;
        }

        original.call(packetType, values);
    }
}
