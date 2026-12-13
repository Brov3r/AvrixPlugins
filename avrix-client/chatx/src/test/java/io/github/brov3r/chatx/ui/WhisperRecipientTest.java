package io.github.brov3r.chatx.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WhisperRecipientTest {
    @Test
    void exactMatchWinsOverCaseInsensitiveCandidates() {
        assertThat(ChatXWindow.resolveRecipient("Bob", List.of("alice", "Bob", "bob")))
                .isEqualTo("Bob");
    }

    @Test
    void uniqueCaseInsensitiveMatchIsCanonicalized() {
        assertThat(ChatXWindow.resolveRecipient("aLiCe", List.of("Alice", "Bob")))
                .isEqualTo("Alice");
    }

    @Test
    void ambiguousCaseInsensitiveMatchIsRejected() {
        assertThat(ChatXWindow.resolveRecipient("BOB", List.of("Bob", "bob")))
                .isNull();
    }

    @Test
    void missingRecipientAndBlankNamesAreRejected() {
        assertThat(ChatXWindow.resolveRecipient("carol", List.of("Alice", "Bob")))
                .isNull();
        assertThat(ChatXWindow.resolveRecipient("Alice", List.of(" ", "Bob")))
                .isNull();
        assertThat(ChatXWindow.resolveRecipient(" ", List.of("Alice")))
                .isNull();
    }
}
