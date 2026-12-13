package io.github.brov3r.chatx.ui.message;

import com.lixui.widget.control.RichLabel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.ToDoubleFunction;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorHitTestTest {
    private static final float CHARACTER_WIDTH = 5;
    private static final float LINE_HEIGHT = 10;
    private static final float WIDE = 200;
    private static final float AUTHOR_ASCENT = 8;
    private static final float LARGE_ASCENT = 16;

    @Test
    void clickHitsOnlyTheAuthorSpanInsideBounds() {
        List<RichLabel.Span> spans = List.of(span("12:00"), span("  •  "), span("(SAY) "),
                span("[P] "), span("Alice"), span(" hello"));

        assertThat(hit(spans, 4, 100, 5)).isTrue();
        assertThat(hit(spans, 4, 124.9f, 9.9f)).isTrue();
        assertThat(hit(spans, 4, 10, 5)).isFalse();
        assertThat(hit(spans, 4, 30, 5)).isFalse();
        assertThat(hit(spans, 4, 125, 5)).isFalse();
        assertThat(hit(spans, 4, 130, 5)).isFalse();
        assertThat(hit(spans, 4, 10, 10)).isFalse();
        assertThat(hit(spans, 4, WIDE, 5)).isFalse();
    }

    @Test
    void wrappedPrefixDropsWhitespaceAndKeepsAuthorOnTheNextLine() {
        List<RichLabel.Span> spans = List.of(span("ABCDEFGHIJ"), span(" "), span("Alice"));

        assertThat(hit(spans, 2, 10, 5, 52)).isFalse();
        assertThat(hit(spans, 2, 10, 10, 52)).isTrue();
        assertThat(hit(spans, 2, 10, 20, 52)).isFalse();
        assertThat(hit(spans, 2, 26, 10, 52)).isFalse();
    }

    @Test
    void multiWordAuthorHitsWordsButNotTheGapBetweenThem() {
        List<RichLabel.Span> spans = List.of(span("> "), span("Alice Smith"));

        assertThat(hit(spans, 1, 12, 5)).isTrue();
        assertThat(hit(spans, 1, 37, 5)).isFalse();
        assertThat(hit(spans, 1, 42, 5)).isTrue();
        assertThat(hit(spans, 1, 65, 5)).isFalse();
    }

    @Test
    void groupedAuthorNeverMatches() {
        List<RichLabel.Span> spans = List.of(span("12:00 "), span("Alice"), span(": hi"));

        assertThat(hit(spans, -1, 35, 5)).isFalse();
    }

    @Test
    void separateSpansWithTheSameTextAreNotConfused() {
        List<RichLabel.Span> spans = List.of(span("Alice "), span("Alice"), span(": hi"));

        assertThat(hit(spans, 1, 10, 5)).isFalse();
        assertThat(hit(spans, 1, 32, 5)).isTrue();
        assertThat(hit(spans, 1, 55, 5)).isFalse();
    }

    @Test
    void largerBodyRunOnTheSameLineShiftsTheAuthorDown() {
        RichLabel.Span body = span(" BODY");
        List<RichLabel.Span> spans = List.of(span("12:00 "), span("Alice"), body);

        assertThat(hit(spans, 1, 32, 5, WIDE, largeAscent(body))).isFalse();
        assertThat(hit(spans, 1, 32, 8, WIDE, largeAscent(body))).isTrue();
        assertThat(hit(spans, 1, 32, 13, WIDE, largeAscent(body))).isTrue();
        assertThat(hit(spans, 1, 32, 18, WIDE, largeAscent(body))).isFalse();
    }

    @Test
    void wrappedLargerBodyRunKeepsTheAuthorOnItsLine() {
        RichLabel.Span body = span("BODY");
        List<RichLabel.Span> spans = List.of(span("Alice "), body);

        assertThat(hit(spans, 0, 10, 5, 45, largeAscent(body))).isTrue();
        assertThat(hit(spans, 0, 10, 10, 45, largeAscent(body))).isFalse();
    }

    @Test
    void largeWhitespaceRunShiftsTheAuthorOnlyWhenTheLineContinues() {
        RichLabel.Span largeSpace = span(" ");
        List<RichLabel.Span> spans = List.of(span("Alice"), largeSpace, span("BODY"));
        ToDoubleFunction<RichLabel.Span> ascent = largeAscent(largeSpace);

        assertThat(hit(spans, 0, 10, 5, WIDE, ascent)).isFalse();
        assertThat(hit(spans, 0, 10, 13, WIDE, ascent)).isTrue();
        assertThat(hit(spans, 0, 10, 5, 45, ascent)).isTrue();
        assertThat(hit(spans, 0, 10, 13, 45, ascent)).isFalse();
    }

    @Test
    void twoLinksAreHitIndependentlyAndTheGapIsNot() {
        List<RichLabel.Span> spans = List.of(span("Alice "), span("http://a"), span(" "), span("http://b"));

        assertThat(spanUnder(spans, 30, 5, WIDE)).isEqualTo(1);
        assertThat(spanUnder(spans, 69, 5, WIDE)).isEqualTo(1);
        assertThat(spanUnder(spans, 72, 5, WIDE)).isEqualTo(-1);
        assertThat(spanUnder(spans, 75, 5, WIDE)).isEqualTo(3);
        assertThat(spanUnder(spans, 114, 5, WIDE)).isEqualTo(3);
        assertThat(spanUnder(spans, 115, 5, WIDE)).isEqualTo(-1);
    }

    @Test
    void positionsWithoutATokenReturnNoRun() {
        List<RichLabel.Span> spans = List.of(span("Alice"), span(" "));

        assertThat(spanUnder(spans, 20, 5, WIDE)).isEqualTo(0);
        assertThat(spanUnder(spans, 25, 5, WIDE)).isEqualTo(-1);
        assertThat(spanUnder(spans, 100, 5, WIDE)).isEqualTo(-1);
        assertThat(spanUnder(spans, 20, 10, WIDE)).isEqualTo(-1);
        assertThat(spanUnder(spans, -1, 5, WIDE)).isEqualTo(-1);
    }

    @Test
    void punctuationInsideATokenBelongsToItsHitBox() {
        List<RichLabel.Span> spans = List.of(span("Alice: "), span("http://a.com,"));

        assertThat(spanUnder(spans, 27, 5, WIDE)).isEqualTo(0);
        assertThat(spanUnder(spans, 40, 5, WIDE)).isEqualTo(1);
        assertThat(spanUnder(spans, 99, 5, WIDE)).isEqualTo(1);
        assertThat(spanUnder(spans, 100, 5, WIDE)).isEqualTo(-1);
    }

    @Test
    void tallerFirstLineMovesTheWholeSecondLineDown() {
        RichLabel.Span title = span("Title");
        RichLabel.Span body = span("body");
        List<RichLabel.Span> spans = List.of(title, span("\n"), body);
        ToDoubleFunction<RichLabel.Span> ascent = span -> span == title ? 20 : AUTHOR_ASCENT;
        ToDoubleFunction<RichLabel.Span> height = span -> span == title ? 24 : LINE_HEIGHT;

        assertThat(spanUnder(spans, 5, 23, WIDE, ascent, height)).isEqualTo(0);
        assertThat(spanUnder(spans, 5, 24, WIDE, ascent, height)).isEqualTo(2);
        assertThat(spanUnder(spans, 5, 33, WIDE, ascent, height)).isEqualTo(2);
        assertThat(spanUnder(spans, 5, 34, WIDE, ascent, height)).isEqualTo(-1);
    }

    @Test
    void wrappedLinkIsHitOnItsOwnLine() {
        List<RichLabel.Span> spans = List.of(span("Alice "), span("http://example"));

        assertThat(spanUnder(spans, 20, 9, 60)).isEqualTo(0);
        assertThat(spanUnder(spans, 20, 10, 60)).isEqualTo(1);
        assertThat(spanUnder(spans, 20, 19, 60)).isEqualTo(1);
        assertThat(spanUnder(spans, 20, 20, 60)).isEqualTo(-1);
    }

    @Test
    void nonBreakingSpaceKeepsTheGluedWordOnOneToken() {
        List<RichLabel.Span> spans = List.of(span("aa\u00A0bb"), span(" "), span("LINK"));

        assertThat(spanUnder(spans, 10, 5, 20)).isEqualTo(0);
        assertThat(spanUnder(spans, 10, 10, 20)).isEqualTo(2);
        assertThat(spanUnder(spans, 10, 19, 20)).isEqualTo(2);
        assertThat(spanUnder(spans, 10, 20, 20)).isEqualTo(-1);
    }

    @Test
    void explicitEmptyLineKeepsTheDefaultHeight() {
        List<RichLabel.Span> spans = List.of(span("Alice"), span("\n\n"), span("BODY"));

        assertThat(spanUnder(spans, 5, 5, WIDE)).isEqualTo(0);
        assertThat(spanUnder(spans, 5, 10, WIDE)).isEqualTo(-1);
        assertThat(spanUnder(spans, 5, 15, WIDE)).isEqualTo(-1);
        assertThat(spanUnder(spans, 5, 20, WIDE)).isEqualTo(2);
        assertThat(spanUnder(spans, 5, 29, WIDE)).isEqualTo(2);
        assertThat(spanUnder(spans, 5, 30, WIDE)).isEqualTo(-1);
    }

    private static RichLabel.Span span(String text) {
        return new RichLabel.Span(text, null);
    }

    private static ToDoubleFunction<RichLabel.Span> largeAscent(RichLabel.Span large) {
        return span -> span == large ? LARGE_ASCENT : AUTHOR_ASCENT;
    }

    private static boolean hit(List<RichLabel.Span> spans, int index, float x, float y) {
        return hit(spans, index, x, y, WIDE);
    }

    private static boolean hit(List<RichLabel.Span> spans, int index, float x, float y, float width) {
        return AuthorHitTest.contains(spans, index, x, y, width, LINE_HEIGHT,
                text -> text.length() * CHARACTER_WIDTH);
    }

    private static boolean hit(List<RichLabel.Span> spans, int index, float x, float y, float width,
                               ToDoubleFunction<RichLabel.Span> ascent) {
        return AuthorHitTest.contains(spans, index, x, y, width, LINE_HEIGHT,
                (span, text) -> text.length() * CHARACTER_WIDTH, ascent);
    }

    private static int spanUnder(List<RichLabel.Span> spans, float x, float y, float width) {
        return spanUnder(spans, x, y, width, span -> AUTHOR_ASCENT, span -> LINE_HEIGHT);
    }

    private static int spanUnder(List<RichLabel.Span> spans, float x, float y, float width,
                                 ToDoubleFunction<RichLabel.Span> ascent,
                                 ToDoubleFunction<RichLabel.Span> height) {
        return AuthorHitTest.spanAt(spans, x, y, width, LINE_HEIGHT,
                (span, text) -> text.length() * CHARACTER_WIDTH, ascent, height);
    }
}
