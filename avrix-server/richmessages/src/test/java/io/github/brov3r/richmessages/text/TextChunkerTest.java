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

    @Test
    void keepsAFittingTagWholeAfterAnAlmostFullChunk() {
        String almostFull = "a".repeat(TextChunker.MAX_MESSAGE_BYTES - 2);

        List<String> chunks = TextChunker.split(
                almostFull + "<RGB:1,0,0>Y", TextChunker.MAX_MESSAGE_BYTES);

        assertThat(chunks).containsExactly(almostFull, "<RGB:1,0,0>Y");
    }

    @Test
    void treatsAnUnclosedTagMarkerAsPlainText() {
        List<String> chunks = TextChunker.split("abcd<efgh", 4);

        assertThat(chunks).containsExactly("abcd", "<efg", "h");
    }

    @Test
    void keepsSurrogatePairsIntactWhenSplitting() {
        String emoji = "\uD83D\uDE00";
        String text = "x" + emoji.repeat(3);

        List<String> chunks = TextChunker.split(text, 5);

        assertThat(chunks).containsExactly("x" + emoji, emoji, emoji);
        assertThat(String.join("", chunks)).isEqualTo(text);
    }

    @Test
    void repeatsNestedNativeColorStateOnEveryContinuationChunk() {
        String prefix = "<RGB:1,1,1><PUSHRGB:1,0,0>";
        String text = prefix + "a".repeat(20);

        List<String> chunks = TextChunker.split(text, 30);

        assertThat(chunks).hasSize(5);
        assertThat(chunks.getFirst()).isEqualTo(prefix + "aaaa");
        assertThat(chunks.subList(1, chunks.size())).allSatisfy(chunk -> {
            assertThat(chunk).startsWith(prefix).endsWith("aaaa");
            assertThat(chunk.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(30);
        });
    }

    @Test
    void carriesNestedColorStateAcrossLineAndByteBoundaries() {
        String text = "<RGB:1,1,1>a<PUSHRGB:1,0,0>b<LINE>c<POPRGB>d";

        List<String> chunks = TextChunker.split(text, 100);

        assertThat(chunks).containsExactly(
                "<RGB:1,1,1>a<PUSHRGB:1,0,0>b",
                "<RGB:1,1,1><PUSHRGB:1,0,0>c<POPRGB>d");
    }

    @Test
    void skipsFormattingOnlyChunks() {
        assertThat(TextChunker.split("<RGB:1,1,1><PUSHRGB:1,0,0>", 100)).isEmpty();
    }

    @Test
    void skipsAColorPrefixThatLeavesNoRoomForText() {
        List<String> chunks = TextChunker.split("<RGB:1,1,1>abcdefghij", 11);

        assertThat(chunks).containsExactly("abcdefghij");
    }

    @Test
    void carriesColorStateAcrossRealNewlines() {
        List<String> chunks = TextChunker.split("<RGB:1,0,0>a\nb", 100);

        assertThat(chunks).containsExactly("<RGB:1,0,0>a", "<RGB:1,0,0>b");
    }

    @Test
    void doesNotEmitWhitespaceOnlyChunksAroundLineTags() {
        List<String> chunks = TextChunker.split("<RGB:1,1,1>A <LINE> <LINE> B", 100);

        assertThat(chunks).containsExactly(
                "<RGB:1,1,1>A ",
                "<RGB:1,1,1> B");
    }

    @Test
    void popRestoresThePushBaseAfterAnRgbOverride() {
        String text = "<RGB:1,1,1><PUSHRGB:1,0,0><PUSHRGB:0,1,0>A<RGB:0,0,1>B<LINE>C<POPRGB>D<LINE>E";

        List<String> chunks = TextChunker.split(text, 100);

        assertThat(chunks).containsExactly(
                "<RGB:1,1,1><PUSHRGB:1,0,0><PUSHRGB:0,1,0>A<RGB:0,0,1>B",
                "<RGB:1,1,1><PUSHRGB:1,0,0><PUSHRGB:0,0,1>C<POPRGB>D",
                "<RGB:1,1,1><PUSHRGB:1,0,0>E");
    }

    @Test
    void replacesTheBasePrefixWithHighlights() {
        List<String> chunks = TextChunker.split("<GHC>good<BHC><LINE>bad", 100);

        assertThat(chunks).containsExactly("<GHC>good<BHC>", "<BHC>bad");
    }

    @Test
    void keepsHighlightReplacementInsideTheActivePushScope() {
        String text = "<GHC><PUSHRGB:1,0,0>A<BHC>B<GHC>C<LINE>D<POPRGB>E<LINE>F";

        List<String> chunks = TextChunker.split(text, 100);

        assertThat(chunks).containsExactly(
                "<GHC><PUSHRGB:1,0,0>A<BHC>B<GHC>C",
                "<GHC><PUSHRGB:1,0,0><GHC>D<POPRGB>E",
                "<GHC>F");
    }

    @Test
    void fallsBackToTheActiveColorWhenThePrefixExceedsTheLimit() {
        String deepPrefix = "<RGB:1,1,1>" + "<PUSHRGB:1,0,0>".repeat(546);
        String text = deepPrefix + "visible" + "a".repeat(20_000);

        List<String> chunks = TextChunker.split(text, TextChunker.MAX_MESSAGE_BYTES);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.getBytes(StandardCharsets.UTF_8).length)
                    .isLessThanOrEqualTo(TextChunker.MAX_MESSAGE_BYTES);
            assertThat(chunk).startsWith("<RGB:1,0,0>");
        });
        assertThat(chunks.getFirst()).contains("visible");
    }
}
