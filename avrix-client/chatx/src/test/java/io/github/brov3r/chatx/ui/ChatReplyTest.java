package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatReplyTest {

    @Test
    void requiresAVisibleActiveSessionWithTheMainRoom() {
        List<ChatEntry.Level> levels = List.of(ChatEntry.Level.SAY, ChatEntry.Level.WHISPER);

        assertThat(ChatXWindow.canReplyPrivately(true, true, true, levels)).isTrue();
        assertThat(ChatXWindow.canReplyPrivately(false, true, true, levels)).isFalse();
        assertThat(ChatXWindow.canReplyPrivately(true, false, true, levels)).isFalse();
        assertThat(ChatXWindow.canReplyPrivately(true, true, false, levels)).isFalse();
    }

    @Test
    void requiresTheWhisperLevelInTheSavedMainRoomLevels() {
        assertThat(ChatXWindow.canReplyPrivately(true, true, true,
                List.of(ChatEntry.Level.WHISPER))).isTrue();
        assertThat(ChatXWindow.canReplyPrivately(true, true, true,
                List.of(ChatEntry.Level.SAY, ChatEntry.Level.ALL))).isFalse();
        assertThat(ChatXWindow.canReplyPrivately(true, true, true, List.of())).isFalse();
        assertThat(ChatXWindow.canReplyPrivately(true, true, true, null)).isFalse();
    }
}
