package io.github.brov3r.richmessages.text;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class TextChunkerTest {

    @Test
    void splitsOnLineTagsAndRealNewlines() {
        List<String> chunks = TextChunker.split("first<LINE>second\nthird\r\nfourth", 100);

        assertThat(chunks).containsExactly("first", "second", "third", "fourth");
    }

    @Test
    void keepsEveryChunkBelowTheUtf8ByteLimit() {
        String cyrillic = "Привет".repeat(2000);

        List<String> chunks = TextChunker.split(cyrillic, 1000);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk ->
                assertThat(chunk.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(1000));
        assertThat(String.join("", chunks)).isEqualTo(cyrillic);
    }

    @Test
    void doesNotSplitInsideMarkupTagsWhenPossible() {
        String text = "<COLOR:#FFAA00>" + "x".repeat(500) + "</COLOR>";

        List<String> chunks = TextChunker.split(text, 100);

        assertThat(chunks).allSatisfy(chunk -> {
            long opening = chunk.chars().filter(character -> character == '<').count();
            long closing = chunk.chars().filter(character -> character == '>').count();
            assertThat(opening).isEqualTo(closing);
        });
    }

    @Test
    void returnsNoChunksForEmptyText() {
        assertThat(TextChunker.split(null, 100)).isEmpty();
        assertThat(TextChunker.split("", 100)).isEmpty();
        assertThat(TextChunker.split("<LINE>", 100)).isEmpty();
    }

    @Test
    void rejectsByteLimitsThatCannotHoldOneCodePoint() {
        assertThatIllegalArgumentException().isThrownBy(() -> TextChunker.split("text", 3));
    }
}
