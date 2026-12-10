package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.chat.ChatSender;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatXWindowTest {

    @Test
    void slashCommandsAreNotBlockedOrDelayedByChatSlowMode() {
        long now = 1_000L;
        long next = 5_000L;

        assertThat(ChatXWindow.shouldBlockForSlowMode(true, ChatSender.isChatMessage("/help"), now, next))
                .isFalse();
        assertThat(ChatXWindow.nextSlowModeTime(true, ChatSender.isChatMessage("/help"), now, 3_000L, next))
                .isEqualTo(next);

        assertThat(ChatXWindow.shouldBlockForSlowMode(true, ChatSender.isChatMessage("hello"), now, next))
                .isTrue();
        assertThat(ChatXWindow.nextSlowModeTime(true, ChatSender.isChatMessage("hello"), now, 3_000L, next))
                .isEqualTo(now + 3_000L);

        assertThat(ChatSender.isChatMessage("/say hi")).isTrue();
        assertThat(ChatXWindow.shouldBlockForSlowMode(true, ChatSender.isChatMessage("/say hi"), now, next))
                .isTrue();
        assertThat(ChatXWindow.nextSlowModeTime(
                true, ChatSender.isChatMessage("/say hi"), now, 3_000L, next))
                .isEqualTo(now + 3_000L);
    }
}
