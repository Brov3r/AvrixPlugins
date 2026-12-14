package io.github.brov3r.protegon.mixins;

import io.github.brov3r.protegon.modules.JoinPrivacyGuardModule;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.characters.Roles;
import zombie.network.PacketTypes;

/**
 * Filters {@link Roles} player-state broadcasts to viewers that received the player profile.
 *
 * <p>A role update broadcasts {@code PlayerRole} and {@code Cheats} to every connection.
 * The wrapped broadcast replaces only the privacy-sensitive role packet with per-connection
 * delivery; the cheat packet is passed through unchanged.</p>
 */
@Mixin(Roles.class)
public final class PlayerRoleBroadcastPrivacyMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private PlayerRoleBroadcastPrivacyMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Replaces a player-role broadcast with per-connection delivery.
     *
     * @param packetType native packet type
     * @param values     vanilla packet arguments
     * @param original   original broadcast operation
     */
    @WrapOperation(
            method = "updatePlayerCheats(Lzombie/characters/Role;Ljava/util/Set;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/INetworkPacket;sendToAll("
                            + "Lzombie/network/PacketTypes$PacketType;[Ljava/lang/Object;)V"
            )
    )
    private static void protegon$filterPlayerRoleBroadcast(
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
