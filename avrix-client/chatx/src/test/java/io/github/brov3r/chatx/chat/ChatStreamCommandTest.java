package io.github.brov3r.chatx.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatStreamCommandTest {
    @Test
    void whisperAliasesLeaveQuotedRecipientsAndMessageIntact() {
        String text = "/W\t\"Jane Doe\" hello";
        assertThat(ChatStreamCommand.match(text)).isEqualTo(ChatStreamCommand.WHISPER);
        assertThat(ChatStreamCommand.WHISPER.payload(text)).isEqualTo("\"Jane Doe\" hello");
    }

    @Test
    void serverCommandsAreNotMatchedByChatAliasPrefixes() {
        assertThat(ChatStreamCommand.match("/additem Bob Base.Hammer")).isNull();
        assertThat(ChatStreamCommand.match("/help")).isNull();
        assertThat(ChatStreamCommand.match("/say")).isEqualTo(ChatStreamCommand.SAY);
        assertThat(ChatStreamCommand.SAY.payload("/say")).isEmpty();
    }
}
