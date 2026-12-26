package io.github.brov3r.citizens.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.brov3r.citizens.Main;
import io.github.brov3r.citizens.npc.ZombieAttackEpisodes;
import io.github.brov3r.citizens.npc.ZombieFastSync;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoZombie;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.IConnection;
import zombie.network.NetworkVariables;
import zombie.network.packets.character.ZombiePacket;
import zombie.popman.NetworkZombiePacker;

/**
 * Mixin for {@link NetworkZombiePacker} that notifies the Citizens plugin about freshly applied
 * zombie packet snapshots, tracks episode transitions, and preserves the bounded owner fast-sync
 * lease while citizen encounters are active.
 */
@Mixin(value = NetworkZombiePacker.class, remap = false)
public class ZombieAttackMixin {

    /**
     * Packet currently applied by the packer.
     */
    @Shadow
    @Final
    private ZombiePacket packet;

    /**
     * Observes owner snapshots after the packer caches them for immediate replication.
     *
     * @param reader incoming zombie simulation payload
     * @param connection sender validated by the packer
     * @param callback injection callback provided by the mixin framework
     * @param zombie zombie whose packet state was applied
     */
    @Inject(
            method = "parseZombie(Lzombie/core/network/ByteBufferReader;Lzombie/network/IConnection;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/character/ZombiePacket;copy("
                            + "Lzombie/network/packets/character/ZombiePacket;)V",
                    shift = At.Shift.AFTER
            ),
            require = 1,
            allow = 1,
            remap = false
    )
    private void onApplyZombie(ByteBufferReader reader, IConnection connection, CallbackInfo callback,
                               @Local IsoZombie zombie) {
        if (zombie == null || connection == null || zombie.getOwner() != connection) {
            return;
        }
        if (packet.id != zombie.getOnlineID()) {
            return;
        }
        long now = ZombieFastSync.nowMillis();
        ZombieAttackEpisodes.observePacket(zombie, packet.realState, packet.target, now);
        if (packet.target < 0) {
            return;
        }
        Main.zombieObservation(zombie, packet.target);
        if (packet.realState != NetworkVariables.ZombieState.Attack) {
            return;
        }
        Main.zombieAttack(zombie, packet.target);
    }

    /**
     * Combines the vanilla neighbor flag with the bounded owner fast-sync lease so periodic zombie
     * synchronization packets do not immediately revert the accelerated client cadence.
     *
     * @param original value of {@code connection.isNeighborPlayer()}
     * @param connection owner connection supplied to {@code send}
     * @return true when the connection is a vanilla neighbor or has an active fast-sync lease
     */
    @ModifyExpressionValue(
            method = "send(Lzombie/core/raknet/UdpConnection;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/core/raknet/UdpConnection;isNeighborPlayer()Z"
            ),
            require = 1,
            allow = 1,
            remap = false
    )
    private boolean citizens$keepFastSync(boolean original,
                                          @Local(argsOnly = true) UdpConnection connection) {
        return original || ZombieFastSync.isActive(connection, ZombieFastSync.nowMillis());
    }
}
