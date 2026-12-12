package com.avrix.api.mixins.server;

import com.avrix.api.events.FactionChanges;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.characters.Faction;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes.PacketType;
import zombie.network.packets.faction.FactionCreatePacket;

import java.util.ArrayList;

/**
 * Observes the exact registry addition made by {@link FactionCreatePacket}.
 */
@Mixin(value = FactionCreatePacket.class, remap = false)
public class FactionCreatePacketMixin {

    private FactionCreatePacketMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/ArrayList;add(Ljava/lang/Object;)Z"),
            require = 1,
            allow = 1
    )
    private boolean avrix$observeFactionCreation(
            ArrayList<Faction> registry, Object value, Operation<Boolean> original, PacketType type,
            UdpConnection connection
    ) {
        boolean added = original.call(registry, value);
        if (added && FactionChanges.hasListeners()) {
            Faction faction = (Faction) value;
            String owner = faction.getOwner();
            FactionChanges.created(faction, connection.hasPlayer(owner) ? owner : null);
        }
        return added;
    }
}
