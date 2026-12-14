package io.github.brov3r.citizens.mixins;

import io.github.brov3r.citizens.Main;
import io.github.brov3r.citizens.network.CitizenHits;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.iso.IsoObject;
import zombie.network.IConnection;
import zombie.network.PacketTypes;
import zombie.network.fields.character.CharacterID;
import zombie.network.fields.character.ConnectionPlayer;
import zombie.network.packets.hit.PlayerHit;
import zombie.network.packets.hit.PlayerHitPacket;
import zombie.network.packets.hit.PlayerHitPlayerPacket;

import java.util.ArrayList;
import java.util.List;

/**
 * Mixin for {@link PlayerHitPacket} that redirects validated PvP hits against visible detached
 * citizen NPCs into scoped server hit events without affecting real player processing.
 */
@Mixin(value = PlayerHitPacket.class, remap = false)
public class CitizenHitMixin {
    @Shadow
    @Final
    private List<?> packets;

    @Shadow
    @Final
    private ConnectionPlayer player;

    @Unique
    private final List<PlayerHitPlayerPacket> citizenHits = new ArrayList<>();

    @Unique
    private PlayerHitPlayerPacket lastBound;

    /**
     * Clears per-packet NPC hit state at the start of outer packet parsing.
     *
     * @param reader packet payload reader
     * @param connection client connection that sent the packet
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "parse(Lzombie/core/network/ByteBufferReader;Lzombie/network/IConnection;)V",
            at = @At("HEAD"),
            remap = false
    )
    private void citizens$resetParseState(ByteBufferReader reader, IConnection connection,
                                          CallbackInfo callback) {
        this.citizenHits.clear();
        this.lastBound = null;
    }

    /**
     * Parses one inner player hit and binds an unresolved player target to a visible citizen NPC.
     *
     * @param hit inner player hit instance being parsed
     * @param reader packet payload reader
     * @param connection client connection that sent the packet
     */
    @Redirect(
            method = "parse(Lzombie/core/network/ByteBufferReader;Lzombie/network/IConnection;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/hit/PlayerHit;parse("
                            + "Lzombie/core/network/ByteBufferReader;"
                            + "Lzombie/network/IConnection;)V"
            ),
            require = 1,
            allow = 1,
            remap = false
    )
    private void citizens$parseInnerHit(PlayerHit hit, ByteBufferReader reader, IConnection connection) {
        this.lastBound = null;
        hit.parse(reader, connection);
        if (!(hit instanceof PlayerHitPlayerPacket playerHit)
                || !(connection instanceof UdpConnection udpConnection)) {
            return;
        }
        CharacterID target = playerHit.target;
        if (target.getCharacter() != null) {
            return;
        }
        if (!(target instanceof CharacterIdAccessor accessor)) {
            return;
        }
        if (accessor.getType() != CharacterID.CharacterType.PLAYER) {
            return;
        }
        IsoPlayer visible = Main.visiblePlayer(target.getID(), udpConnection);
        if (visible == null) {
            return;
        }
        accessor.setCharacter(visible);
        this.lastBound = playerHit;
    }

    /**
     * Redirects target lookup so bound NPC entries are removed from vanilla processing and queued.
     *
     * @param hit inner player hit whose target is being resolved
     * @return null for a queued NPC hit, otherwise the original target
     */
    @Redirect(
            method = "parse(Lzombie/core/network/ByteBufferReader;Lzombie/network/IConnection;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/packets/hit/PlayerHit;getTarget()Lzombie/iso/IsoObject;"
            ),
            require = 1,
            allow = 1,
            remap = false
    )
    private IsoObject citizens$redirectGetTarget(PlayerHit hit) {
        if (hit == this.lastBound && hit instanceof PlayerHitPlayerPacket playerHit) {
            this.lastBound = null;
            if (!this.packets.isEmpty()) {
                this.packets.removeLast();
                this.citizenHits.add(playerHit);
            }
            return null;
        }
        return hit.getTarget();
    }

    /**
     * Processes queued NPC hits before vanilla server handling and cancels it only when no vanilla
     * packets remain.
     *
     * @param packetType packet type supplied by the network dispatcher
     * @param connection client connection that sent the packet
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;"
                    + "Lzombie/core/raknet/UdpConnection;)V",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private void citizens$processServer(PacketTypes.PacketType packetType, UdpConnection connection,
                                        CallbackInfo callback) {
        try {
            if (this.citizenHits.isEmpty()) {
                return;
            }
            if (connection != null) {
                CitizenHits.process(this.player.getPlayer(), connection, this.citizenHits);
            }
            if (this.packets.isEmpty()) {
                callback.cancel();
            }
        } finally {
            this.citizenHits.clear();
            this.lastBound = null;
        }
    }
}
