package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.lixui.graphics.Color;
import com.lixui.text.Font;
import com.lixui.text.FontStyle;
import com.lixui.text.TextDecoration;
import com.lixui.text.TextShadow;
import com.lixui.widget.Widget;
import com.lixui.widget.UiContext;
import com.lixui.widget.control.RichLabel;

import java.util.List;

/**
 * A rich chat line in the format {@code time • (level) prefix author suffix: text}.
 */
final class ChatMessageLine {
    private final ChatEntry message;
    private final ChatDisplaySettings settings;
    private final RichLabel label = new RichLabel();
    private List<ChatMarkupParser.Run> runs = List.of();
    private int parseCount;
    private float opacity = 1;
    private UiContext context;

    /**
     * Builds the rich text runs for one chat message.
     *
     * @param message  message to display
     * @param settings shared display settings
     */
    ChatMessageLine(ChatEntry message, ChatDisplaySettings settings) {
        this.message = message;
        this.settings = settings;
        label.setWrap(true);
        label.setGrow(1);
        refreshRuns();
    }

    /**
     * Returns the widget that renders this line.
     *
     * @return rich label widget
     */
    Widget widget() {
        return label;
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

    private void refreshRuns() {
        runs = ChatMarkupParser.parse(message.text(), settings.textColor());
        parseCount++;
        rebuildSpans();
    }

    private void rebuildSpans() {
        label.clear();
        applyFont();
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
            addRun(message.author(), settings.roleColor(message.role()), FontStyle.BOLD);
            if (!server && settings.showSuffixes() && !message.suffix().isEmpty()) {
                addRun(" " + message.suffix(), settings.suffixColor());
            }
            addRun(": ", settings.textColor());
        }
        for (ChatMarkupParser.Run run : runs) {
            Font runFont = run.size() == null ? null : ChatFonts.resolve(context, run.size());
            if (run.symbol()) {
                runFont = ChatFonts.resolveSymbol(context, run.size() == null ? settings.fontSize() : run.size());
            }
            addRun(run.text(), run.color(), FontStyle.REGULAR, runFont);
        }
    }

    private void addRun(String text, Color color) {
        addRun(text, color, FontStyle.REGULAR);
    }

    private void addRun(String text, Color color, FontStyle style) {
        addRun(text, color, style, null);
    }

    private void addRun(String text, Color color, FontStyle style, Font font) {
        TextShadow shadow = new TextShadow(1, 1,
                Color.hex("#000000").withAlpha(settings.shadowOpacity() * opacity));
        label.add(new RichLabel.Span(text, scaled(color), font, style,
                TextDecoration.NONE, shadow));
    }

    private Color scaled(Color color) {
        return color == null ? null : color.withAlpha(color.a() * opacity);
    }
}
