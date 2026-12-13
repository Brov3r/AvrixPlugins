package io.github.brov3r.chatx.chat;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandMetadata;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ChatSenderTest {
    @Test
    void registeredCustomPrefixCommandsBypassChatClassificationWithoutExecuting() {
        AtomicInteger executions = new AtomicInteger();
        Command command = context -> {
            executions.incrementAndGet();
            return "pong";
        };
        CommandManager.register(command, CommandMetadata.builder()
                .name("chatxping")
                .prefix("!")
                .aliases("chatxp")
                .build());
        try {
            assertThat(ChatSender.isChatMessage("!chatxping")).isFalse();
            assertThat(ChatSender.isChatMessage("!chatxping hello")).isFalse();
            assertThat(ChatSender.isChatMessage("!chatxp")).isFalse();
            assertThat(ChatSender.isChatMessage("!unknown")).isTrue();
            assertThat(ChatSender.isChatMessage("chatxping")).isTrue();
            assertThat(executions.get()).isZero();
        } finally {
            CommandManager.unregister(command);
        }

        assertThat(ChatSender.isChatMessage("!chatxping")).isTrue();
        assertThat(ChatSender.isChatMessage("!chatxp")).isTrue();
        assertThat(ChatSender.sendCommand("!chatxping")).isFalse();
        assertThat(ChatSender.sendCommand("!unknown")).isFalse();
        assertThat(ChatSender.sendCommand("")).isFalse();
    }

    @Test
    void whisperTargetIsRejectedForBlankOrLocalUsernameIgnoringCase() {
        assertThat(ChatSender.isWhisperTargetDeliverable("BROV3R", "brov3r")).isFalse();
        assertThat(ChatSender.isWhisperTargetDeliverable("", "brov3r")).isFalse();
        assertThat(ChatSender.isWhisperTargetDeliverable("friend", "brov3r")).isTrue();
    }
}
