package com.avrix.api.network;

import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;

import java.util.Objects;

/**
 * Event describing a native Project Zomboid packet received by the client or server.
 * <p>
 * Ordinary packets are observed as they enter the game handler, before native checks. Client loading
 * packets are observed only after the loading handler reports success. In both cases each subscription
 * receives its own cursor into a read-only snapshot taken before the game handler reads the bytes.
 *
 * @param type       native packet type
 * @param side       side that received the packet
 * @param connection server-side connection, or {@code null} on the client
 * @param payload    subscription's packet payload reader
 */
public record PacketReceivedEvent(
        PacketTypes.PacketType type,
        NetworkSide side,
        UdpConnection connection,
        ByteBufferReader payload
) {

    /**
     * Validates the packet event.
     *
     * @param type       native packet type
     * @param side       receiving side
     * @param connection server-side connection
     * @param payload    packet payload reader
     */
    public PacketReceivedEvent {
        Objects.requireNonNull(type, "Packet type cannot be null");
        Objects.requireNonNull(side, "Network side cannot be null");
        Objects.requireNonNull(payload, "Packet payload cannot be null");
    }
}
