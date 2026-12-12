package com.avrix.api.network;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketSetting;
import zombie.network.PacketTypes;

import java.nio.ByteBuffer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Dispatches {@link AvrixEvents#PACKET_RECEIVED} from the native packet receive mixin.
 */
public final class PacketReceiveDispatcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(PacketReceiveDispatcher.class);

    private PacketReceiveDispatcher() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Publishes a packet received event when listeners are registered.
     *
     * @param type       native packet type
     * @param side       receiving side
     * @param connection server-side connection, or {@code null} on the client
     * @param reader     native packet payload reader
     */
    public static void dispatch(
            PacketTypes.PacketType type,
            NetworkSide side,
            UdpConnection connection,
            ByteBufferReader reader
    ) {
        Runnable publication = prepare(type, side, connection, reader);
        if (publication != null) {
            publication.run();
        }
    }

    /**
     * Runs the client loading handler and publishes the original payload if loading consumed the packet.
     *
     * @param type native packet type
     * @param reader native packet payload reader
     * @param handle native loading call
     * @return whether the native loading call handled the packet
     */
    public static boolean dispatchClientLoading(
            PacketTypes.PacketType type, ByteBufferReader reader, BooleanSupplier handle
    ) {
        if ((type.handlingType & PacketSetting.HandlingType.ClientLoading) == 0) {
            return handle.getAsBoolean();
        }
        Runnable publication = prepare(type, NetworkSide.CLIENT, null, reader);
        boolean handled = handle.getAsBoolean();
        if (handled && publication != null) {
            publication.run();
        }
        return handled;
    }

    private static Runnable prepare(
            PacketTypes.PacketType type, NetworkSide side, UdpConnection connection, ByteBufferReader reader
    ) {
        if (type == null || side == null || reader == null) {
            return null;
        }
        Consumer<Supplier<?>> publish = EventManager.preparePerListenerPublish(AvrixEvents.PACKET_RECEIVED);
        if (publish == null) {
            return null;
        }

        ByteBuffer snapshot;
        try {
            ByteBuffer source = reader.bb.duplicate();
            int position = source.position();
            source.position(0);
            snapshot = ByteBuffer.allocate(source.limit()).order(reader.bb.order());
            snapshot.put(source).flip().position(position);
        } catch (RuntimeException ex) {
            LOGGER.error("Failed to snapshot packet received event for '{}'", type, ex);
            return null;
        }

        return () -> publish.accept(() -> new PacketReceivedEvent(
                type, side, connection, new ByteBufferReader(snapshot.asReadOnlyBuffer().order(snapshot.order()))
        ));
    }
}
