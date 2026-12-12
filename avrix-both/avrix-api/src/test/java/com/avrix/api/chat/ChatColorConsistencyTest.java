package com.avrix.api.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatColorConsistencyTest {
    @Test
    void treatsNormalizedChannelsTheSameInParserBaseAndSpansWithoutChangingChatText() {
        assertThat(ChatTextParser.parse("<color:1,0,0>Alert</color>", "0,1,0"))
                .isEqualTo("<RGB:0,1,0><PUSHRGB:1,0,0>Alert<POPRGB>");
        assertThat(ChatText.colorTag("0,1,0")).contains("<RGB:0,0.004,0>");
    }
}
