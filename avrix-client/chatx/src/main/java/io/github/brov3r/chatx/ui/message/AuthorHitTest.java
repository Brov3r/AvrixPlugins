package io.github.brov3r.chatx.ui.message;

import com.lixui.text.Font;
import com.lixui.widget.control.RichLabel;

import java.util.List;
import java.util.function.ToDoubleBiFunction;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves the styled run under a local click position in a chat line.
 * The runs are laid out exactly like {@link RichLabel} wraps and draws them, so the hit box follows
 * the actual text lines, including a wrapped prefix, explicit newlines and runs of different fonts.
 */
final class AuthorHitTest {
    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("[\\p{javaWhitespace}&&[^\\r\\n]]+|\\P{javaWhitespace}+|\\n");
    private static final int UNDECIDED = Integer.MIN_VALUE;

    private AuthorHitTest() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Finds the non-space run under a click inside the label.
     *
     * @param label rendered chat line to test
     * @param x     click position relative to the label left edge
     * @param y     click position relative to the label top edge
     * @return index of the non-space run under the position, or -1 when nothing is hit
     */
    static int spanAt(RichLabel label, float x, float y) {
        if (label == null) {
            return -1;
        }
        Font inherited = label.font();
        if (inherited == null || x < 0 || y < 0
                || x >= label.bounds().width() || y >= label.bounds().height()) {
            return -1;
        }
        return spanAt(label.spans(), x, y, label.bounds().width(), inherited.lineHeight(),
                (span, text) -> fontOf(span, inherited).measure(text).width(),
                span -> fontOf(span, inherited).ascent(),
                span -> fontOf(span, inherited).lineHeight());
    }

    /**
     * Reports whether a click inside the label hits the author name.
     *
     * @param label           rendered chat line to test
     * @param authorSpanIndex index of the author run, or a negative value when the author is hidden
     * @param x               click position relative to the label left edge
     * @param y               click position relative to the label top edge
     * @return true when the position is inside a non-space author token on its text line
     */
    static boolean contains(RichLabel label, int authorSpanIndex, float x, float y) {
        if (authorSpanIndex < 0) {
            return false;
        }
        return spanAt(label, x, y) == authorSpanIndex;
    }

    /**
     * Reports whether a click hits the author run without touching a rendering context.
     *
     * @param spans           runs of the chat line in drawing order
     * @param authorSpanIndex index of the author run, or a negative value when the author is hidden
     * @param x               click position relative to the line left edge
     * @param y               click position relative to the line top edge
     * @param width           line width used for wrapping
     * @param lineHeight      height of a single text line
     * @param measure         width of a token under the inherited font
     * @return true when the position is inside a non-space author token on its text line
     */
    static boolean contains(List<RichLabel.Span> spans, int authorSpanIndex, float x, float y,
                            float width, float lineHeight, ToDoubleFunction<String> measure) {
        return contains(spans, authorSpanIndex, x, y, width, lineHeight,
                (span, text) -> measure.applyAsDouble(text), span -> 0);
    }

    /**
     * Reports whether a click hits the author run using font metrics of each run.
     * A run with a larger ascent on the same text line moves the author down, exactly as
     * {@link RichLabel} shifts the run when it draws the line baseline.
     *
     * @param spans           runs of the chat line in drawing order
     * @param authorSpanIndex index of the author run, or a negative value when the author is hidden
     * @param x               click position relative to the line left edge
     * @param y               click position relative to the line top edge
     * @param width           line width used for wrapping
     * @param lineHeight      height of a single text line
     * @param tokenWidth      width of a token measured with the font of its run
     * @param ascent          ascent of the font of a run
     * @return true when the position is inside a non-space author token on its text line
     */
    static boolean contains(List<RichLabel.Span> spans, int authorSpanIndex, float x, float y,
                            float width, float lineHeight,
                            ToDoubleBiFunction<RichLabel.Span, String> tokenWidth,
                            ToDoubleFunction<RichLabel.Span> ascent) {
        if (authorSpanIndex < 0 || authorSpanIndex >= spans.size()) {
            return false;
        }
        return spanAt(spans, x, y, width, lineHeight, tokenWidth, ascent,
                span -> lineHeight) == authorSpanIndex;
    }

    /**
     * Finds the non-space run under a position using the metrics of each run.
     * Line breaks, wrapping and vertical shifts follow {@link RichLabel}: a position is matched only
     * against the line it belongs to, so scanning stops as soon as that line is complete.
     *
     * @param spans             runs of the chat line in drawing order
     * @param x                 click position relative to the line left edge
     * @param y                 click position relative to the line top edge
     * @param width             line width used for wrapping
     * @param defaultLineHeight height of a line without any visible token
     * @param tokenWidth        width of a token measured with the font of its run
     * @param ascent            ascent of the font of a run
     * @param height            line height of the font of a run
     * @return index of the non-space run under the position, or -1 when nothing is hit
     */
    static int spanAt(List<RichLabel.Span> spans, float x, float y, float width,
                      float defaultLineHeight,
                      ToDoubleBiFunction<RichLabel.Span, String> tokenWidth,
                      ToDoubleFunction<RichLabel.Span> ascent,
                      ToDoubleFunction<RichLabel.Span> height) {
        if (spans == null || x < 0 || y < 0 || x >= width) {
            return -1;
        }
        float lineTop = 0;
        float offset = 0;
        boolean lineEmpty = true;
        double pendingAscent = 0;
        double pendingHeight = 0;
        double lineAscent = 0;
        double lineHeight = 0;
        int hitIndex = -1;
        double hitAscent = 0;
        double hitHeight = 0;
        Matcher matcher = TOKEN_PATTERN.matcher("");
        for (int index = 0; index < spans.size(); index++) {
            RichLabel.Span span = spans.get(index);
            double spanAscent = ascent.applyAsDouble(span);
            double spanHeight = height.applyAsDouble(span);
            matcher.reset(span.text());
            while (matcher.find()) {
                String token = matcher.group();
                boolean newline = token.equals("\n");
                boolean whitespace = !newline && Character.isWhitespace(token.codePointAt(0));
                if (!newline && whitespace && lineEmpty) {
                    continue;
                }
                float tokenSize = newline ? 0 : (float) tokenWidth.applyAsDouble(span, token);
                if (newline || (!lineEmpty && offset + tokenSize > width)) {
                    int settled = settleLine(lineTop, lineEmpty, lineHeight, lineAscent,
                            hitIndex, hitAscent, hitHeight, y, defaultLineHeight);
                    if (settled != UNDECIDED) {
                        return settled;
                    }
                    lineTop += lineEmpty ? defaultLineHeight : (float) lineHeight;
                    offset = 0;
                    lineEmpty = true;
                    pendingAscent = 0;
                    pendingHeight = 0;
                    lineAscent = 0;
                    lineHeight = 0;
                    hitIndex = -1;
                    if (newline || whitespace) {
                        continue;
                    }
                }
                // Trailing whitespace is not drawn, so it only joins the metrics of a following run.
                pendingAscent = Math.max(pendingAscent, spanAscent);
                pendingHeight = Math.max(pendingHeight, spanHeight);
                if (!whitespace) {
                    lineAscent = pendingAscent;
                    lineHeight = pendingHeight;
                    if (hitIndex < 0 && x >= offset && x < offset + tokenSize) {
                        hitIndex = index;
                        hitAscent = spanAscent;
                        hitHeight = spanHeight;
                    }
                }
                offset += tokenSize;
                lineEmpty = false;
            }
        }
        int settled = settleLine(lineTop, lineEmpty, lineHeight, lineAscent,
                hitIndex, hitAscent, hitHeight, y, defaultLineHeight);
        return settled == UNDECIDED ? -1 : settled;
    }

    private static int settleLine(float lineTop, boolean lineEmpty, double lineHeight,
                                  double lineAscent, int hitIndex, double hitAscent,
                                  double hitHeight, float y, float defaultLineHeight) {
        if (hitIndex >= 0 && insideToken(lineTop, lineAscent, hitAscent, hitHeight, y)) {
            return hitIndex;
        }
        float lineSize = lineEmpty ? defaultLineHeight : (float) lineHeight;
        return y < lineTop + lineSize ? -1 : UNDECIDED;
    }

    private static boolean insideToken(float lineTop, double lineAscent, double tokenAscent,
                                       double tokenHeight, float y) {
        float top = lineTop + (float) (lineAscent - tokenAscent);
        return y >= top && y < top + tokenHeight;
    }

    private static Font fontOf(RichLabel.Span span, Font inherited) {
        return span.font() != null ? span.font() : inherited;
    }
}
