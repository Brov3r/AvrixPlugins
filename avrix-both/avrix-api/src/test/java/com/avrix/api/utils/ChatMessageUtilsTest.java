package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatMessage;
import zombie.chat.ChatUtility;
import zombie.chat.defaultChats.ServerChat;
import zombie.core.logger.ZLogger;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.chat.ChatServer;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatMessageUtilsTest {

    private static final int SERVER_CHAT_ID = 42;
    private static final short RECIPIENT_ID = 7;

    private ChatServer chatServer;
    private TestServerChat vanillaChat;
    private UdpEngine engine;
    private final List<IsoPlayer> addedPlayers = new ArrayList<>();
    private boolean previousServer;
    private boolean previousClient;
    private boolean previousInited;
    private Object previousInstance;
    private Object previousServerChat;
    private Object previousLogger;
    private UdpEngine previousEngine;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousInited = ChatServer.isInited();
        previousInstance = instanceField().get(null);
        previousServerChat = staticField("serverChat").get(null);
        previousLogger = staticField("logger").get(null);
        previousEngine = GameServer.udpEngine;

        chatServer = mock(ChatServer.class);
        vanillaChat = new TestServerChat();
        engine = mock(UdpEngine.class);
        GameServer.server = true;
        GameClient.client = false;
        GameServer.udpEngine = engine;
        instanceField().set(null, chatServer);
        staticField("serverChat").set(null, vanillaChat);
        staticField("logger").set(null, mock(ZLogger.class));
        initedField().set(null, true);
        doCallRealMethod().when(chatServer).sendServerAlertMessageToServerChat(anyString());
        doCallRealMethod().when(chatServer).sendMessageToServerChat(any(UdpConnection.class), anyString());
    }

    @AfterEach
    void tearDown() throws ReflectiveOperationException {
        for (IsoPlayer player : addedPlayers) {
            GameServer.Players.remove(player);
            GameServer.PlayerToAddressMap.remove(player);
        }
        GameServer.server = previousServer;
        GameClient.client = previousClient;
        GameServer.udpEngine = previousEngine;
        instanceField().set(null, previousInstance);
        staticField("serverChat").set(null, previousServerChat);
        staticField("logger").set(null, previousLogger);
        initedField().set(null, previousInited);
    }

    @Test
    void reportsChatUnavailableOutsideTheServer() {
        GameServer.server = false;

        assertThat(ChatMessageUtils.isAvailable()).isFalse();
        assertThat(ChatMessageUtils.broadcast("hello")).isFalse();
        assertThat(ChatMessageUtils.broadcastAlert("hello")).isFalse();
        assertThat(ChatMessageUtils.broadcastAlert("Avrix", "hello")).isFalse();
        assertThat(ChatMessageUtils.sendAdminMessage("hello")).isFalse();
        assertThat(ChatMessageUtils.sendMessage((IsoPlayer) null, "hello")).isFalse();
        assertThat(ChatMessageUtils.sendMessage((UdpConnection) null, "hello")).isFalse();
        assertThat(ChatMessageUtils.broadcast((IsoPlayer) null, "hello")).isFalse();
        assertThat(ChatMessageUtils.sendAdminMessage((IsoPlayer) null, "hello")).isFalse();
    }

    @Test
    void rejectsBlankMessagesAndAuthors() {
        assertThat(ChatMessageUtils.broadcast(" ")).isFalse();
        assertThat(ChatMessageUtils.broadcast(null)).isFalse();
        assertThat(ChatMessageUtils.broadcastAlert("", "hello")).isFalse();
        assertThat(ChatMessageUtils.broadcastAlert("   ", "hello")).isFalse();
        assertThat(ChatMessageUtils.broadcastAlert((String) null, "hello")).isFalse();
        assertThat(ChatMessageUtils.broadcastAlert("Avrix", " ")).isFalse();
        assertThat(ChatMessageUtils.sendAdminMessage(null)).isFalse();
        assertThat(ChatMessageUtils.sendAdminMessage("  ")).isFalse();
    }

    @Test
    void sendsStrippedMessagesWhenChatIsAvailable() {
        assertThat(ChatMessageUtils.broadcast("  hello  ")).isTrue();
        verify(chatServer).sendMessageToServerChat("hello");

        Recipient recipient = connectRecipient(RECIPIENT_ID, "Receiver");
        vanillaChat.addRecipient(RECIPIENT_ID);
        try (MockedStatic<ChatUtility> players = mockStatic(ChatUtility.class)) {
            players.when(() -> ChatUtility.findPlayer(RECIPIENT_ID)).thenReturn(recipient.player());

            assertThat(ChatMessageUtils.broadcastAlert(" Avrix ", "  hi  ")).isTrue();
            assertServerPacket(recipient, "[Avrix] hi", true);
            players.verify(() -> ChatUtility.findPlayer("Avrix"), never());
        }

        assertThat(ChatMessageUtils.sendAdminMessage("  report  ")).isTrue();
        verify(chatServer).sendMessageToAdminChat("report");
    }

    @Test
    void namedAlertReachesTheMatchingPlayerAndKeepsLineBreaks() {
        Recipient recipient = connectRecipient(RECIPIENT_ID, "Avrix");
        vanillaChat.addRecipient(RECIPIENT_ID);
        try (MockedStatic<ChatUtility> players = mockStatic(ChatUtility.class)) {
            players.when(() -> ChatUtility.findPlayer(RECIPIENT_ID)).thenReturn(recipient.player());
            players.when(() -> ChatUtility.findPlayer("Avrix")).thenReturn(recipient.player());

            assertThat(ChatMessageUtils.broadcastAlert(" Avrix ", "\n  first\r\nsecond  \n")).isTrue();
            assertServerPacket(recipient, "[Avrix] first\r\nsecond", true);
            players.verify(() -> ChatUtility.findPlayer("Avrix"), never());
        }
    }

    @Test
    void rejectsAddressedMessagesBeforeChatInitializationOrMembership() throws ReflectiveOperationException {
        Recipient recipient = connectRecipient(RECIPIENT_ID, "Receiver");
        assertThat(ChatMessageUtils.sendMessage("Missing", "hi")).isFalse();
        assertThat(ChatMessageUtils.sendMessage("Receiver", "hi")).isFalse();

        vanillaChat.addRecipient(RECIPIENT_ID);
        initedField().set(null, false);

        assertThat(ChatMessageUtils.sendMessage(recipient.connection(), "hi")).isFalse();
        verify(recipient.connection(), never()).startPacket();
    }

    @Test
    void sendsAddressedMessagesOnlyToAnActiveReadyRecipient() {
        Recipient recipient = connectRecipient(RECIPIENT_ID, "Receiver");
        Recipient other = connectRecipient((short) 8, "Other");
        vanillaChat.addRecipient(RECIPIENT_ID);
        vanillaChat.addRecipient((short) 8);

        when(recipient.connection().isFullyConnected()).thenReturn(false);
        assertThat(ChatMessageUtils.sendMessage(recipient.player(), "hi")).isFalse();
        when(recipient.connection().isFullyConnected()).thenReturn(true);
        assertThat(ChatMessageUtils.sendMessage(" receiver ", "  hi  ")).isTrue();

        when(engine.getActiveConnection(RECIPIENT_ID)).thenReturn(null);
        assertThat(ChatMessageUtils.sendMessage(recipient.connection(), "hi")).isFalse();

        assertServerPacket(recipient, "hi", false);
        verify(other.connection(), never()).startPacket();
    }

    private Recipient connectRecipient(short id, String username) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(username);
        when(player.getOnlineID()).thenReturn(id);
        GameServer.Players.add(player);
        GameServer.PlayerToAddressMap.put(player, (long) id);
        addedPlayers.add(player);

        ByteBuffer packet = ByteBuffer.allocate(256);
        UdpConnection connection = mock(UdpConnection.class);
        connection.playerIds = new short[]{id, -1, -1, -1};
        when(connection.getConnectedGUID()).thenReturn((long) id);
        when(connection.isFullyConnected()).thenReturn(true);
        when(connection.startPacket()).thenReturn(new ByteBufferWriter(packet));
        when(engine.getActiveConnection(id)).thenReturn(connection);
        return new Recipient(player, connection, packet);
    }

    private void assertServerPacket(Recipient recipient, String expectedText, boolean alert) {
        PacketType type = PacketType.ChatMessageToPlayer;
        verify(recipient.connection()).endPacket(type.packetPriority, type.packetReliability, type.orderingChannel);

        ByteBufferReader reader = new ByteBufferReader(recipient.packet().asReadOnlyBuffer().flip());
        assertThat(Byte.toUnsignedInt(reader.getByte())).isEqualTo(134);
        assertThat(reader.getShort()).isEqualTo(type.getId());
        assertThat(reader.getInt()).isEqualTo(SERVER_CHAT_ID);
        ChatMessage message = vanillaChat.unpackMessage(reader);
        assertThat(message.isServerAuthor()).isTrue();
        assertThat(message.getAuthor()).isEqualTo("Server");
        assertThat(message.isServerAlert()).isEqualTo(alert);
        assertThat(message.getText()).isEqualTo(expectedText);
        assertThat(message.getTextWithPrefix()).contains("[Server]:").endsWith(expectedText);
        assertThat(reader.bb.hasRemaining()).isFalse();
    }

    private static Field instanceField() throws NoSuchFieldException {
        return staticField("instance");
    }

    private static Field initedField() throws NoSuchFieldException {
        return staticField("inited");
    }

    private static Field staticField(String name) throws NoSuchFieldException {
        Field field = ChatServer.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private record Recipient(IsoPlayer player, UdpConnection connection, ByteBuffer packet) {
    }

    private static final class TestServerChat extends ServerChat {
        private TestServerChat() {
            super(SERVER_CHAT_ID, null);
        }

        private void addRecipient(short id) {
            members.add(id);
        }

        /**
         * Supplies the test title without loading game translations.
         *
         * @return the English server chat title
         */
        @Override
        protected String getTitle() {
            return "Server";
        }
    }
}
