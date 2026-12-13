package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.lixui.graphics.Color;
import com.lixui.text.Font;
import com.lixui.text.FontStyle;
import com.lixui.text.TextDecoration;
import com.lixui.text.TextShadow;
import com.lixui.widget.UiContext;
import com.lixui.widget.control.RichLabel;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/**
 * A rich chat line in the format {@code time • (level) prefix author suffix: text}.
 */
final class ChatMessageLine {
    private static final Color LINK_COLOR = Color.hex("#70C4FF");
    private static final Color LINK_HOVER_COLOR = Color.hex("#B4E5FF");
    private static final int LINK_CHUNK_CODEPOINTS = 12;
    private static final int[] NO_SPANS = new int[0];

    private final ChatEntry message;
    private final ChatDisplaySettings settings;
    private final ChatMentions mentions;
    private final RichLabel label = new RichLabel();
    private List<ChatMarkupParser.Run> runs = List.of();
    private List<ChatLinks.Link> links = List.of();
    private String plainText = "";
    private Color parsedTextColor;
    private int[] linkFirstSpan = NO_SPANS;
    private int[] linkLastSpan = NO_SPANS;
    private int spanIndex;
    private int hoveredLink = -1;
    private int parseCount;
    private float opacity = 1;
    private TextShadow shadow;
    private UiContext context;
    private boolean grouped;
    private boolean authorHovered;
    private int authorSpanIndex = -1;

    /**
     * Builds the rich text runs for one chat message.
     *
     * @param message  message to display
     * @param settings shared display settings
     */
    ChatMessageLine(ChatEntry message, ChatDisplaySettings settings) {
        this(message, settings, ChatMentions.EXPLICIT);
    }

    /**
     * Builds the rich text runs for one chat message with the supplied mention matcher.
     *
     * @param message  message to display
     * @param settings shared display settings
     * @param mentions mention matcher used to accent player names
     */
    ChatMessageLine(ChatEntry message, ChatDisplaySettings settings, ChatMentions mentions) {
        this.message = message;
        this.settings = settings;
        this.mentions = mentions;
        label.setWrap(true);
        label.setGrow(1);
        refreshRuns();
    }

    /**
     * Returns the widget that renders this line.
     *
     * @return rich label widget
     */
    RichLabel widget() {
        return label;
    }

    /**
     * Returns the mention matcher used by this line.
     *
     * @return mention matcher shared with the owning row
     */
    ChatMentions mentions() {
        return mentions;
    }

    /**
     * Applies the selected font after the label joins a widget tree.
     */
    private void applyFont() {
        Font font = ChatFonts.resolve(context, settings.fontSize());
        if (font != null) {
            label.setFont(font);
        }
    }

    /**
     * Rebuilds the runs after a display preference changes.
     */
    void refresh(UiContext context) {
        this.context = context;
        refreshRuns();
    }

    /**
     * Attaches the line to a widget context, reusing parsed runs when the markup has no game-dependent tags
     * and the default text color is unchanged.
     *
     * @param context rendering context of the message row
     */
    void attach(UiContext context) {
        this.context = context;
        String markup = message.text();
        if (settings.textColor().equals(parsedTextColor) && (markup == null || markup.indexOf('<') < 0)) {
            applyFont();
            rebuildSpans();
            return;
        }
        refreshRuns();
    }

    /**
     * Updates the opacity applied to the text runs.
     *
     * @param opacity opacity in the {@code 0..1} range
     */
    void setOpacity(float opacity) {
        float next = Math.clamp(opacity, 0, 1);
        if (this.opacity == next) {
            return;
        }
        this.opacity = next;
        rebuildSpans();
    }

    int parseCount() {
        return parseCount;
    }

    /**
     * Returns the index of the author span in the label, or {@code -1} when no author is drawn.
     *
     * @return author span index for hint interaction, or {@code -1}
     */
    int authorSpanIndex() {
        return authorSpanIndex;
    }

    /**
     * Returns the body text of this line without markup or header decorations.
     *
     * @return plain body text
     */
    String plainText() {
        return plainText;
    }

    /**
     * Returns the number of links detected in the message body.
     *
     * @return link count, or zero when the body has no links
     */
    int linkCount() {
        return links.size();
    }

    /**
     * Returns the target of a detected link.
     *
     * @param linkIndex zero-based link index below {@link #linkCount()}
     * @return link target
     * @throws IndexOutOfBoundsException when the index is outside the detected links
     */
    URI linkTarget(int linkIndex) {
        return links.get(linkIndex).target();
    }

    /**
     * Returns the link that owns a label span.
     *
     * @param spanIndex zero-based span index in the label
     * @return zero-based link index, or {@code -1} when the span is not a link
     */
    int linkAtSpan(int spanIndex) {
        if (spanIndex < 0) {
            return -1;
        }
        for (int linkIndex = 0; linkIndex < linkFirstSpan.length; linkIndex++) {
            if (linkFirstSpan[linkIndex] >= 0 && spanIndex >= linkFirstSpan[linkIndex]
                    && spanIndex <= linkLastSpan[linkIndex]) {
                return linkIndex;
            }
        }
        return -1;
    }

    /**
     * Highlights one link without reparsing the message.
     *
     * @param linkIndex zero-based link index, or {@code -1} to clear the hover
     */
    void setHoveredLink(int linkIndex) {
        int next = linkIndex >= 0 && linkIndex < links.size() ? linkIndex : -1;
        if (hoveredLink == next) {
            return;
        }
        hoveredLink = next;
        rebuildSpans();
    }

    /**
     * Underlines or restores the author span when it is available.
     *
     * @param hovered true while the pointer is over the author name
     */
    void setAuthorHovered(boolean hovered) {
        boolean next = hovered && !grouped && authorSpanIndex >= 0;
        if (authorHovered == next) {
            return;
        }
        authorHovered = next;
        rebuildSpans();
    }

    /**
     * Toggles the compact grouped layout that draws only the message body.
     *
     * @param grouped true to hide the header with time, level and author
     */
    void setGrouped(boolean grouped) {
        if (this.grouped == grouped) {
            return;
        }
        this.grouped = grouped;
        authorHovered = false;
        rebuildSpans();
    }

    private void refreshRuns() {
        parsedTextColor = settings.textColor();
        List<ChatMarkupParser.Run> parsed = ChatMarkupParser.parse(message.text(), parsedTextColor);
        String text = ChatMentions.plainText(parsed);
        if (!plainText.equals(text)) {
            plainText = text;
            links = ChatLinks.find(text);
            hoveredLink = -1;
            if (linkFirstSpan.length != links.size()) {
                linkFirstSpan = new int[links.size()];
                linkLastSpan = new int[links.size()];
            }
        }
        runs = mentions.highlightNames(parsed, text, links);
        parseCount++;
        applyFont();
        rebuildSpans();
    }

    private void rebuildSpans() {
        label.clear();
        shadow = new TextShadow(1, 1, Color.BLACK.withAlpha(settings.shadowOpacity() * opacity));
        authorSpanIndex = -1;
        spanIndex = 0;
        Arrays.fill(linkFirstSpan, -1);
        Arrays.fill(linkLastSpan, -1);
        if (!grouped) {
            addHeader();
        }
        addBody();
    }

    /**
     * Adds the message body, splitting runs at link boundaries.
     */
    private void addBody() {
        int offset = 0;
        int linkCursor = 0;
        for (ChatMarkupParser.Run run : runs) {
            String value = run.text();
            int runStart = offset;
            int runEnd = offset + value.length();
            offset = runEnd;
            if (value.isEmpty()) {
                continue;
            }
            Font runFont = run.size() == null ? null : ChatFonts.resolve(context, run.size());
            if (run.symbol()) {
                runFont = ChatFonts.resolveSymbol(context,
                        run.size() == null ? settings.fontSize() : run.size());
                addRun(value, run.color(), FontStyle.REGULAR, runFont, -1);
                continue;
            }
            int cursor = runStart;
            while (cursor < runEnd) {
                while (linkCursor < links.size() && links.get(linkCursor).end() <= cursor) {
                    linkCursor++;
                }
                int linkIndex = -1;
                int segmentEnd = runEnd;
                if (linkCursor < links.size()) {
                    ChatLinks.Link link = links.get(linkCursor);
                    if (link.start() <= cursor) {
                        linkIndex = linkCursor;
                        segmentEnd = Math.min(runEnd, link.end());
                    } else {
                        segmentEnd = Math.min(runEnd, link.start());
                    }
                }
                String segment = value.substring(cursor - runStart, segmentEnd - runStart);
                if (linkIndex >= 0) {
                    addLink(segment, runFont, linkIndex);
                } else {
                    addRun(segment, run.color(), FontStyle.REGULAR, runFont, -1);
                }
                cursor = segmentEnd;
            }
        }
    }

    /**
     * Adds a link fragment in chunks small enough for the label to wrap long addresses.
     *
     * @param text      fragment of the link on the current run
     * @param font      font inherited from the run
     * @param linkIndex index of the link in the detected link list
     */
    private void addLink(String text, Font font, int linkIndex) {
        Color color = hoveredLink == linkIndex ? LINK_HOVER_COLOR : LINK_COLOR;
        int index = 0;
        while (index < text.length()) {
            int end = index;
            for (int codePoints = 0; codePoints < LINK_CHUNK_CODEPOINTS && end < text.length(); codePoints++) {
                end += Character.charCount(text.codePointAt(end));
            }
            addRun(text.substring(index, end), color, FontStyle.REGULAR, font, linkIndex);
            index = end;
        }
    }

    /**
     * Adds the time, level, prefix, author and suffix decoration before the message body.
     */
    private void addHeader() {
        boolean server = message.role() == ChatEntry.Role.SERVER;
        boolean radio = message.role() == ChatEntry.Role.RADIO;
        if (settings.showTime()) {
            addRun(message.time(), settings.timeColor());
            addRun("  •  ", settings.timeColor());
        }
        if (!server && !radio) {
            if (settings.showLevel()) {
                Color levelColor = settings.levelColor(message.level());
                String levelLabel = message.level().label();
                if (message.level() == ChatEntry.Level.WHISPER && !message.recipient().isEmpty()) {
                    levelLabel += " • " + message.recipient();
                }
                addRun("(", levelColor);
                addRun(levelLabel, levelColor);
                addRun(") ", levelColor);
            }
            if (settings.showPrefixes() && !message.prefix().isEmpty()) {
                addRun(message.prefix() + " ", settings.prefixColor());
            }
        }
        if (radio) {
            addRun(message.author().isEmpty() ? ChatLocale.tr("author.radio") : message.author(),
                    settings.roleColor(message.role()), FontStyle.BOLD);
            addRun(": ", settings.textColor());
        } else if (!server || settings.showServerAuthor()) {
            if (message.role() == ChatEntry.Role.PLAYER || message.role() == ChatEntry.Role.ADMIN) {
                authorSpanIndex = spanIndex;
            }
            addRun(message.author(), settings.roleColor(message.role()), FontStyle.BOLD);
            if (!server && settings.showSuffixes() && !message.suffix().isEmpty()) {
                addRun(" " + message.suffix(), settings.suffixColor());
            }
            addRun(": ", settings.textColor());
        }
    }

    private void addRun(String text, Color color) {
        addRun(text, color, FontStyle.REGULAR, null, -1);
    }

    private void addRun(String text, Color color, FontStyle style) {
        addRun(text, color, style, null, -1);
    }

    private void addRun(String text, Color color, FontStyle style, Font font, int linkIndex) {
        boolean link = linkIndex >= 0;
        boolean author = !link && authorHovered && !grouped && spanIndex == authorSpanIndex;
        TextDecoration decoration = link || author ? TextDecoration.UNDERLINE : TextDecoration.NONE;
        label.add(new RichLabel.Span(text, scaled(color), font, style, decoration, shadow));
        if (link) {
            if (linkFirstSpan[linkIndex] < 0) {
                linkFirstSpan[linkIndex] = spanIndex;
            }
            linkLastSpan[linkIndex] = spanIndex;
        }
        spanIndex++;
    }

    private Color scaled(Color color) {
        if (color == null || opacity == 1) {
            return color;
        }
        return color.withAlpha(color.a() * opacity);
    }
}
