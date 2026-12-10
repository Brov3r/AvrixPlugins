package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.chat.ChatServer;

import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ChatMessageUtilsTest {

    private ChatServer chatServer;
    private boolean previousServer;
    private boolean previousInited;
    private Object previousInstance;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousServer = GameServer.server;
        previousInited = ChatServer.isInited();
        previousInstance = instanceField().get(null);

        chatServer = mock(ChatServer.class);
        GameServer.server = true;
        instanceField().set(null, chatServer);
        initedField().set(null, true);
    }

    @AfterEach
    void tearDown() throws ReflectiveOperationException {
        GameServer.server = previousServer;
        instanceField().set(null, previousInstance);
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

        assertThat(ChatMessageUtils.broadcastAlert(" Avrix ", "  hi  ")).isTrue();
        verify(chatServer).sendServerAlertMessageToServerChat("Avrix", "hi");

        assertThat(ChatMessageUtils.sendAdminMessage("  report  ")).isTrue();
        verify(chatServer).sendMessageToAdminChat("report");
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
}
