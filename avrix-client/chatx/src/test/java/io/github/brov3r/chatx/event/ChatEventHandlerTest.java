package io.github.brov3r.chatx.event;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import org.junit.jupiter.api.Test;
import zombie.network.chat.ChatType;

import static org.assertj.core.api.Assertions.assertThat;

class ChatEventHandlerTest {
    @Test
    void serverMessagesUseTheServerRole() {
        assertThat(ChatEventHandler.roleFor(true, ChatType.general))
                .isEqualTo(ChatEntry.Role.SERVER);
    }

    @Test
    void adminChatUsesTheAdminRole() {
        assertThat(ChatEventHandler.roleFor(false, ChatType.admin))
                .isEqualTo(ChatEntry.Role.ADMIN);
    }

    @Test
    void regularMessagesUseThePlayerRole() {
        assertThat(ChatEventHandler.roleFor(false, ChatType.general))
                .isEqualTo(ChatEntry.Role.PLAYER);
        assertThat(ChatEventHandler.roleFor(false, ChatType.say))
                .isEqualTo(ChatEntry.Role.PLAYER);
    }

    @Test
    void radioMessagesUseTheRadioRole() {
        assertThat(ChatEventHandler.roleFor(false, ChatType.radio))
                .isEqualTo(ChatEntry.Role.RADIO);
        assertThat(ChatEventHandler.roleFor(true, ChatType.radio))
                .isEqualTo(ChatEntry.Role.RADIO);
    }

    @Test
    void serverChatTypeKeepsTheRealAuthorAndUsesTheServerRole() {
        assertThat(ChatEventHandler.isServerMessage(false, ChatType.server)).isTrue();
        assertThat(ChatEventHandler.roleFor(false, ChatType.server)).isEqualTo(ChatEntry.Role.SERVER);
        assertThat(ChatEventHandler.authorFor(false, ChatType.server, "Alice")).isEqualTo("Alice");
    }

    @Test
    void chatTypesMapToDisplayLevels() {
        assertThat(ChatEventHandler.levelFor(ChatType.general)).isEqualTo(ChatEntry.Level.ALL);
        assertThat(ChatEventHandler.levelFor(ChatType.server)).isEqualTo(ChatEntry.Level.ALL);
        assertThat(ChatEventHandler.levelFor(ChatType.admin)).isEqualTo(ChatEntry.Level.ADMIN);
        assertThat(ChatEventHandler.levelFor(ChatType.safehouse)).isEqualTo(ChatEntry.Level.SAFEHOUSE);
        assertThat(ChatEventHandler.levelFor(ChatType.faction)).isEqualTo(ChatEntry.Level.FACTION);
        assertThat(ChatEventHandler.levelFor(ChatType.whisper)).isEqualTo(ChatEntry.Level.WHISPER);
        assertThat(ChatEventHandler.levelFor(ChatType.say)).isEqualTo(ChatEntry.Level.SAY);
        assertThat(ChatEventHandler.levelFor(ChatType.shout)).isEqualTo(ChatEntry.Level.YELL);
        assertThat(ChatEventHandler.levelFor(ChatType.radio)).isEqualTo(ChatEntry.Level.SAY);
        assertThat(ChatEventHandler.levelFor(ChatType.notDefined)).isEqualTo(ChatEntry.Level.SAY);
    }
}
