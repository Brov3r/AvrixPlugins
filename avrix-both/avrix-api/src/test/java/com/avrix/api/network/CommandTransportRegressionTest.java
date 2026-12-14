package com.avrix.api.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import zombie.characters.IsoPlayer;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.TableNetworkUtils;
import zombie.network.anticheats.Result;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.anyByte;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies command framing and buffer ownership through the public channel send methods.
 */
class CommandTransportRegressionTest {

    private static final int CAPACITY = 1_000_000;
    private boolean previousClient;
    private boolean previousServer;
    private UdpConnection previousConnection;
    private UdpEngine previousEngine;
    private IsoPlayer previousPlayer;

    @BeforeEach
    void setUp() {
        previousClient = GameClient.client;
        previousServer = GameServer.server;
        previousConnection = GameClient.connection;
        previousEngine = GameServer.udpEngine;
        previousPlayer = IsoPlayer.getInstance();
        GameClient.client = false;
        GameServer.server = true;
    }

    @AfterEach
    void tearDown() {
        GameClient.client = previousClient;
        GameServer.server = previousServer;
        GameClient.connection = previousConnection;
        GameServer.udpEngine = previousEngine;
        IsoPlayer.setInstance(previousPlayer);
        NetworkManager.unregister("m");
    }

    @Test
    void checksUtf8BytesInNestedKeysAndValuesBeforeAcquiringTheGameBuffer() throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(CAPACITY);
        UdpConnection target = connection(buffer);
        NetworkChannel channel = NetworkManager.channel("m");
        String boundary = "🌲".repeat(8191) + "éa";

        assertThat(channel.sendToClient(target, "c", Map.of("nested", Map.of(boundary + "a", true)))).isFalse();
        assertThat(channel.sendToClient(target, "c", Map.of("nested", Map.of("leaf", boundary + "a")))).isFalse();
        verify(target, never()).startPacket();
        verify(target, never()).cancelPacket();

        assertThat(channel.sendToClient(target, "c", Map.of("nested", Map.of(boundary, boundary)))).isTrue();
        ByteBufferReader reader = new ByteBufferReader(buffer.flip());
        assertThat(reader.getByte() & 255).isEqualTo(134);
        assertThat(reader.getShort()).isEqualTo(PacketTypes.PacketType.ClientCommand.getId());
        assertThat(reader.getUTF()).isEqualTo("m");
        assertThat(reader.getUTF()).isEqualTo("c");
        assertThat(reader.getBoolean()).isTrue();
        KahluaTable decoded = J2SEPlatform.getInstance().newTable();
        TableNetworkUtils.load(decoded, reader);
        assertThat(NetworkPayload.fromTable(decoded)).containsEntry("nested", Map.of(boundary, boundary));
        assertThat(reader.remaining()).isZero();
    }

    @Test
    void countsTheClientPlayerSlotInTheFullPacketLimit() {
        Map<String, String> payload = new LinkedHashMap<>();
        for (int i = 0; i < 30; i++) {
            payload.put(Integer.toString(10 + i), "a".repeat(32767));
        }
        payload.put("40", "a".repeat(16728));

        NetworkChannel channel = NetworkManager.channel("m");
        ByteBuffer serverBuffer = ByteBuffer.allocate(CAPACITY);
        UdpConnection target = connection(serverBuffer);
        assertThat(channel.sendToClient(target, "c", payload)).isTrue();
        assertThat(serverBuffer.position()).isEqualTo(CAPACITY);

        GameServer.server = false;
        GameClient.client = true;
        IsoPlayer player = mock(IsoPlayer.class);
        player.playerIndex = 2;
        IsoPlayer.setInstance(player);
        ByteBuffer clientBuffer = ByteBuffer.allocate(CAPACITY);
        UdpConnection server = connection(clientBuffer);
        GameClient.connection = server;

        assertThat(channel.sendToServer("c", payload)).isFalse();
        verify(server, never()).startPacket();
        verify(server, never()).cancelPacket();

        payload.put("40", "a".repeat(16727));
        assertThat(channel.sendToServer("c", payload)).isTrue();
        assertThat(clientBuffer.position()).isEqualTo(CAPACITY);
        assertThat(clientBuffer.get(3)).isEqualTo((byte) 2);
    }

    @Test
    void dropsClientPacketsRejectedByTheRateLimit() {
        GameServer.server = false;
        GameClient.client = true;
        IsoPlayer player = mock(IsoPlayer.class);
        player.playerIndex = 2;
        IsoPlayer.setInstance(player);
        UdpConnection server = connection(ByteBuffer.allocate(CAPACITY));
        when(server.validateRate(any(), anyLong())).thenReturn(Result.REJECT);
        GameClient.connection = server;

        assertThat(NetworkManager.channel("m").sendToServer("c", Map.of("value", true))).isTrue();
        verify(server).validateRate(any(), anyLong());
        verify(server).cancelPacket();
        verify(server, never()).endPacket(anyInt(), anyInt(), anyByte());
    }

    @Test
    void rejectsAnOversizedBroadcastBeforeOpeningAnyRecipientBuffer() throws ReflectiveOperationException {
        UdpConnection recipient = connection(ByteBuffer.allocate(CAPACITY));
        when(recipient.isFullyConnected()).thenReturn(true);
        when(recipient.isRelevantTo(4, 5)).thenReturn(true);
        setRecipients(recipient);
        NetworkChannel channel = NetworkManager.channel("m");
        Map<String, List<String>> oversized = Map.of("nested", Collections.nCopies(31, "a".repeat(32767)));

        assertThat(channel.broadcast("c", oversized)).isFalse();
        assertThat(channel.broadcastRelative("c", 4, 5, oversized)).isFalse();
        verify(recipient, never()).startPacket();
        verify(recipient, never()).cancelPacket();
    }

    @Test
    void excludesTheConnectionAndAliasesForMapAndMaximumSizeBinaryBroadcasts()
            throws ReflectiveOperationException {
        UdpConnection excluded = mock(UdpConnection.class);
        UdpConnection alias = mock(UdpConnection.class);
        UdpConnection pending = mock(UdpConnection.class);
        UdpConnection recipient = connection(ByteBuffer.allocate(CAPACITY));
        for (UdpConnection connected : List.of(excluded, alias, recipient)) {
            when(connected.isFullyConnected()).thenReturn(true);
        }
        when(excluded.getConnectedGUID()).thenReturn(10L);
        when(alias.getConnectedGUID()).thenReturn(10L);
        when(recipient.getConnectedGUID()).thenReturn(11L);
        setRecipients(excluded, alias, pending, recipient);
        NetworkChannel channel = NetworkManager.channel("m");

        assertThat(channel.broadcast(excluded, "c", Map.of("value", true))).isTrue();
        assertThat(channel.broadcast(excluded, "c", new byte[NetworkManager.MAX_BINARY_PAYLOAD_BYTES])).isTrue();
        verify(excluded, never()).startPacket();
        verify(alias, never()).startPacket();
        verify(pending, never()).startPacket();
        verify(recipient, times(2)).endPacket(anyInt(), anyInt(), anyByte());
        verify(recipient, never()).cancelPacket();
    }

    @Test
    void onlyCancelsPacketsThatThisSendOpened() {
        NetworkChannel channel = NetworkManager.channel("m");
        Map<String, Boolean> payload = Map.of("value", true);
        UdpConnection failedStart = mock(UdpConnection.class);
        when(failedStart.startPacket()).thenThrow(new IllegalStateException("Writer unavailable"));

        assertThat(channel.sendToClient(failedStart, "c", payload)).isFalse();
        verify(failedStart, never()).cancelPacket();

        UdpConnection failedEnd = connection(ByteBuffer.allocate(64));
        doThrow(new IllegalStateException("Transport unavailable"))
                .when(failedEnd).endPacket(anyInt(), anyInt(), anyByte());

        assertThat(channel.sendToClient(failedEnd, "c", payload)).isFalse();
        verify(failedEnd).cancelPacket();
    }

    private static UdpConnection connection(ByteBuffer buffer) {
        UdpConnection connection = mock(UdpConnection.class);
        ByteBufferWriter writer = new ByteBufferWriter(buffer);
        when(connection.startPacket()).thenAnswer(invocation -> {
            writer.clear();
            return writer;
        });
        when(connection.validateRate(any(), anyLong())).thenReturn(Result.ACCEPT);
        return connection;
    }

    private static void setRecipients(UdpConnection... recipients) throws ReflectiveOperationException {
        UdpEngine engine = mock(UdpEngine.class);
        Field connections = UdpEngine.class.getField("connections");
        connections.setAccessible(true);
        connections.set(engine, new ArrayList<>(List.of(recipients)));
        GameServer.udpEngine = engine;
    }
}
