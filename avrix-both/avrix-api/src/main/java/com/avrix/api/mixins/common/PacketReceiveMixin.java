package com.avrix.api.mixins.common;

import com.avrix.api.events.FactionChanges;
import com.avrix.api.events.SafehouseChanges;
import com.avrix.api.network.NetworkSide;
import com.avrix.api.network.PacketReceiveDispatcher;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.fields.FactionId;
import zombie.network.fields.SafeHouseTitle;
import zombie.network.fields.SafehouseID;
import zombie.network.packets.INetworkPacket;

/**
 * Publishes native packet observations from {@link PacketTypes.PacketType}, including packets
 * consumed during client loading.
 */
@Mixin(PacketTypes.PacketType.class)
public class PacketReceiveMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private PacketReceiveMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Publishes a server-side packet received event.
     *
     * @param reader        packet payload reader
     * @param connection    sending client connection
     * @param arrivalTimeMs packet arrival timestamp in milliseconds
     * @param callback      injection callback provided by the mixin framework
     */
    @Inject(
            method = "onServerPacket(Lzombie/core/network/ByteBufferReader;"
                    + "Lzombie/core/raknet/UdpConnection;J)V",
            at = @At("HEAD")
    )
    private void onServerPacketReceived(
            ByteBufferReader reader, UdpConnection connection, long arrivalTimeMs, CallbackInfo callback
    ) {
        PacketReceiveDispatcher.dispatch(
                (PacketTypes.PacketType) (Object) this,
                NetworkSide.SERVER,
                connection,
                reader
        );
    }

    /**
     * Publishes a client-side packet received event.
     *
     * @param reader   packet payload reader
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "onClientPacket(Lzombie/core/network/ByteBufferReader;)V",
            at = @At("HEAD")
    )
    private void onClientPacketReceived(ByteBufferReader reader, CallbackInfo callback) {
        PacketReceiveDispatcher.dispatch(
                (PacketTypes.PacketType) (Object) this,
                NetworkSide.CLIENT,
                null,
                reader
        );
    }

    @WrapMethod(method = "onClientLoadingPacket(Lzombie/core/network/ByteBufferReader;)Z")
    private boolean onClientLoadingPacketReceived(ByteBufferReader reader, Operation<Boolean> original) {
        return PacketReceiveDispatcher.dispatchClientLoading(
                (PacketTypes.PacketType) (Object) this, reader, () -> original.call(reader)
        );
    }

    @WrapOperation(
            method = "onServerPacket(Lzombie/core/network/ByteBufferReader;"
                    + "Lzombie/core/raknet/UdpConnection;J)V",
            at = @At(value = "INVOKE", target = "Lzombie/network/packets/INetworkPacket;"
                    + "processServer(Lzombie/network/PacketTypes$PacketType;Lzombie/core/raknet/UdpConnection;)V"),
            require = 1,
            allow = 1
    )
    private void avrix$observeGroupOperation(
            INetworkPacket packet, PacketTypes.PacketType type, UdpConnection connection, Operation<Void> original
    ) {
        // Avoid generating an enum switch helper class for the transformed mixin.
        switch (type.name()) {
            case "SafehouseClaim", "SafezoneClaim" -> {
                String actor = SafehouseChanges.hasListeners()
                        ? ((SafeHouseTitle) packet).getUsername() : null;
                try (SafehouseChanges.Operation change = SafehouseChanges.creating(actor)) {
                    original.call(packet, type, connection);
                }
            }
            case "SafehouseAccept", "SafehouseChangeMember", "SafehouseChangeOwner",
                    "SafehouseChangeTitle", "SafehouseRelease" -> {
                try (SafehouseChanges.Operation change =
                             SafehouseChanges.hasListeners()
                                     ? SafehouseChanges.changing(((SafehouseID) packet).getSafehouse(), null) : null) {
                    original.call(packet, type, connection);
                }
            }
            case "FactionAccept", "FactionRemoveMember", "FactionChangeOwner", "FactionChangeTitle",
                    "FactionChangeTag", "FactionDisband" -> {
                try (FactionChanges.Operation change =
                             FactionChanges.hasListeners()
                                     ? FactionChanges.changing(((FactionId) packet).getFaction(), null) : null) {
                    original.call(packet, type, connection);
                }
            }
            default -> original.call(packet, type, connection);
        }
    }
}
