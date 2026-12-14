package com.avrix.api.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.iso.IsoDirections;
import zombie.network.GameClient;
import zombie.network.PacketTypes;
import zombie.network.TableNetworkUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * A command serialized outside the game's connection buffer, ready for one or more recipients.
 */
final class CommandPacket {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandPacket.class);
    // Both command directions use UdpConnection's buffer and the RakNet peer's equally sized send buffer in 42.22.2.
    private static final int MAX_PACKET_BYTES = 1_000_000;

    private final ByteBuffer bytes;

    private CommandPacket(ByteBuffer bytes) {
        this.bytes = bytes;
    }

    static CommandPacket prepare(String module, String command, KahluaTable args, Integer playerIndex)
            throws IOException {
        // Packet marker, packet type ID, and table-present flag.
        Size size = new Size();
        size.add(Byte.BYTES + Short.BYTES + Byte.BYTES);
        if (playerIndex != null) {
            size.add(Byte.BYTES);
        }
        size.add(utfSize(module) + utfSize(command));
        KahluaTable table = args.isEmpty() ? null : copyTable(args, size, new IdentityHashMap<>());

        ByteBuffer buffer = ByteBuffer.allocate(size.capacity());
        ByteBufferWriter writer = new ByteBufferWriter(buffer);
        PacketTypes.PacketType.ClientCommand.doPacket(writer);
        if (playerIndex != null) {
            writer.putByte(playerIndex.intValue());
        }
        writer.putUTF(module);
        writer.putUTF(command);
        if (writer.putBoolean(table != null)) {
            TableNetworkUtils.save(table, writer);
        }
        return new CommandPacket(buffer.flip().asReadOnlyBuffer());
    }

    void send(UdpConnection connection) {
        PacketTypes.PacketType type = PacketTypes.PacketType.ClientCommand;
        ByteBufferWriter writer = connection.startPacket();
        boolean ended = false;
        try {
            writer.put(bytes.duplicate());
            if (GameClient.client && !connection
                    .validateRate(type, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
                    .isAccepted()) {
                return;
            }
            // In 42.22.2, UdpConnection releases its packet lock only at the end of endPacket.
            connection.endPacket(type.packetPriority, type.packetReliability, type.orderingChannel);
            ended = true;
        } finally {
            if (!ended) {
                connection.cancelPacket();
            }
        }
        if (type.isLogEnabled()) {
            LOGGER.debug("Sent packet '{}' on connection {}", type, connection.getConnectedGUID());
        }
    }

    private static KahluaTable copyTable(KahluaTable source, Size size, Map<KahluaTable, Boolean> ancestors) {
        if (ancestors.put(source, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("Network payload contains a cyclic table");
        }
        size.add(Integer.BYTES);
        Map<Object, Object> entries = new LinkedHashMap<>();
        KahluaTableIterator iterator = source.iterator();
        while (iterator.advance()) {
            Object key = iterator.getKey();
            Object value = iterator.getValue();
            if (!TableNetworkUtils.canSave(key, value)) {
                continue;
            }
            size.add(2 * Byte.BYTES);
            size.add(key instanceof String text ? utfSize(text) : Double.BYTES);
            switch (value) {
                case String text -> size.add(utfSize(text));
                case Double number -> size.add(Double.BYTES);
                case Boolean flag -> size.add(Byte.BYTES);
                case IsoDirections direction -> size.add(Byte.BYTES);
                case KahluaTable table -> value = copyTable(table, size, ancestors);
                // Native inventory items and object IDs have their own serialization contracts.
                default -> size.variable = true;
            }
            entries.put(key, value);
        }
        ancestors.remove(source);
        return new KahluaTableImpl(entries);
    }

    private static int utfSize(String text) {
        if (text.length() <= Short.MAX_VALUE) {
            int encodedLength = text.getBytes(StandardCharsets.UTF_8).length;
            if (encodedLength <= Short.MAX_VALUE) {
                return Short.BYTES + encodedLength;
            }
        }
        throw new IllegalArgumentException("Network UTF-8 string exceeds " + Short.MAX_VALUE + " bytes");
    }

    private static final class Size {
        private int bytes;
        private boolean variable;

        private void add(int count) {
            bytes += count;
            if (bytes > MAX_PACKET_BYTES) {
                throw new IllegalArgumentException("Network command exceeds " + MAX_PACKET_BYTES + " bytes");
            }
        }

        private int capacity() {
            return variable ? MAX_PACKET_BYTES : bytes;
        }
    }
}
