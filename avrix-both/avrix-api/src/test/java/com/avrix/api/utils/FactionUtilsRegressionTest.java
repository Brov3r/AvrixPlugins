package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.MockedStatic;
import zombie.characters.Faction;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.core.random.RandAbstract;
import zombie.core.random.RandStandard;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.chat.ChatServer;
import zombie.network.packets.faction.FactionSyncPacket;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Isolated
class FactionUtilsRegressionTest {
    private boolean previousClient;
    private boolean previousServer;
    private UdpEngine previousEngine;
    private List<Faction> previousFactions;
    private Field randomField;
    private Field randomIdField;
    private Random previousRandom;
    private int previousRandomId;

    @BeforeEach
    void resetRegistry() throws ReflectiveOperationException {
        // Vanilla faction construction draws a tag color from the game's random generator.
        Field generator = RandAbstract.class.getDeclaredField("rand");
        generator.setAccessible(true);
        randomIdField = RandAbstract.class.getDeclaredField("id");
        randomIdField.setAccessible(true);
        previousRandom = (Random) generator.get(RandStandard.INSTANCE);
        previousRandomId = randomIdField.getInt(RandStandard.INSTANCE);
        randomField = generator;
        randomField.set(RandStandard.INSTANCE, new Random(0L));

        previousClient = GameClient.client;
        previousServer = GameServer.server;
        previousEngine = GameServer.udpEngine;
        previousFactions = new ArrayList<>(Faction.getFactions());
        GameClient.client = false;
        GameServer.server = false;
        Faction.getFactions().clear();
    }

    @AfterEach
    void restoreGameState() throws IllegalAccessException {
        try {
            if (previousFactions != null) {
                Faction.getFactions().clear();
                Faction.getFactions().addAll(previousFactions);
                GameClient.client = previousClient;
                GameServer.server = previousServer;
                GameServer.udpEngine = previousEngine;
            }
        } finally {
            if (randomField != null) {
                randomField.set(RandStandard.INSTANCE, previousRandom);
                randomIdField.setInt(RandStandard.INSTANCE, previousRandomId);
            }
        }
    }

    @Test
    void normalizedNamesCannotBeInTwoFactionsAsMembersOrOwners() {
        Faction first = FactionUtils.create("  Pioneers ", "  owner ");
        Faction second = FactionUtils.create("Scouts", "other");

        assertThat(first.getName()).isEqualTo("Pioneers");
        assertThat(first.getOwner()).isEqualTo("owner");
        assertThat(FactionUtils.addMember(first, "  guest ")).isTrue();
        assertThat(FactionUtils.getForPlayer(" guest ")).isSameAs(first);
        assertThat(FactionUtils.addMember(first, "guest")).isFalse();
        assertThat(FactionUtils.addMember(second, " guest ")).isFalse();
        assertThat(FactionUtils.create("Rangers", " owner ")).isNull();
        assertThat(FactionUtils.create("Rangers", "guest")).isNull();
        assertThat(FactionUtils.removeMember(first, " owner ")).isFalse();
        assertThat(FactionUtils.removeMember(first, " guest ")).isTrue();
        assertThat(FactionUtils.addMember(second, "guest")).isTrue();
    }

    @Test
    void multiplayerClientCannotMutateItsLocalFactionRegistry() {
        Faction faction = FactionUtils.create("Pioneers", "owner");
        assertThat(FactionUtils.addMember(faction, "guest")).isTrue();
        assertThat(FactionUtils.setTag(faction, "OLD")).isTrue();
        GameClient.client = true;

        assertThat(FactionUtils.create("Scouts", "other")).isNull();
        assertThat(FactionUtils.addMember(faction, "new")).isFalse();
        assertThat(FactionUtils.removeMember(faction, "guest")).isFalse();
        assertThat(FactionUtils.setTag(faction, null)).isFalse();
        assertThat(faction.getPlayers()).containsExactly("guest");
        assertThat(faction.getTag()).isEqualTo("OLD");
    }

    @Test
    void tagClearingChangesTheAuthoritativeTagAndEncodesAnExplicitEmptyTag() throws ReflectiveOperationException {
        Faction faction = FactionUtils.create("Pioneers", "owner");
        assertThat(FactionUtils.addMember(faction, "guest")).isTrue();
        assertThat(FactionUtils.setTag(faction, " OLD ")).isTrue();
        assertThat(FactionUtils.setTag(faction, "OLD")).isFalse();

        PacketType type = PacketType.FactionSync;
        ByteBuffer bytes = ByteBuffer.allocate(256);
        UdpConnection recipient = mock(UdpConnection.class);
        when(recipient.isFullyConnected()).thenReturn(true);
        when(recipient.getPacket(type)).thenReturn(new FactionSyncPacket());
        when(recipient.startPacket()).thenReturn(new ByteBufferWriter(bytes));
        UdpEngine engine = mock(UdpEngine.class);
        Field connections = UdpEngine.class.getField("connections");
        connections.setAccessible(true);
        connections.set(engine, List.of(recipient));
        GameServer.udpEngine = engine;
        GameServer.server = true;

        try (MockedStatic<ChatServer> chat = mockStatic(ChatServer.class)) {
            chat.when(ChatServer::isInited).thenReturn(false);
            assertThat(FactionUtils.setTag(faction, "  ")).isTrue();
            verify(recipient).endPacket(type.packetPriority, type.packetReliability, type.orderingChannel);
            assertThat(FactionUtils.setTag(faction, null)).isFalse();
        }

        verify(recipient).startPacket();
        verify(recipient, never()).cancelPacket();
        ByteBufferReader reader = new ByteBufferReader(bytes.flip());
        assertThat(Byte.toUnsignedInt(reader.getByte())).isEqualTo(134);
        assertThat(reader.getShort()).isEqualTo(type.getId());
        assertThat(reader.getUTF()).isEqualTo("Pioneers");
        assertThat(reader.getUTF()).isEqualTo("owner");
        assertThat(reader.getShort()).isEqualTo((short) 1);
        assertThat(reader.getUTF()).isEqualTo("guest");
        assertThat(reader.getBoolean()).isTrue();
        assertThat(reader.getUTF()).isEmpty();
        assertThat(bytes.remaining()).isEqualTo(Integer.BYTES);
        assertThat(faction.getTag()).isNull();
        assertThat(Faction.getFactions()).containsExactly(faction);
    }
}
