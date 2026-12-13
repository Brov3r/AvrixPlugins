package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.platform.Cursor;
import com.lixui.render.RenderManager;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.control.RichLabel;
import com.lixui.widget.layout.LayoutContainer;

import java.util.ArrayList;
import java.util.List;

/**
 * A single chat entry with a top-aligned role icon and wrapped rich text.
 */
final class ChatMessageRow extends LayoutContainer {
    private static final float ICON_SIZE = 16;
    private static final float ICON_GAP = 5;
    private static final float TEXT_INSET = 4;

    private final ChatDisplaySettings settings;
    private final ChatEntry message;
    private final ChatEntry.Role role;
    private final RoleIcon icon;
    private final ChatMessageLine line;
    private final RichLabel text;
    private final ChatHistoryOverlay history;
    private final Runnable settingsListener = this::refresh;
    private MessageActions actions;
    private InlineLink authorLink;
    private final List<InlineLink> links = new ArrayList<>();
    private boolean grouped;

    /**
     * Creates a row for one chat message.
     *
     * @param message  message to display
     * @param settings shared display settings
     */
    ChatMessageRow(ChatEntry message, ChatDisplaySettings settings) {
        this(message, settings, ChatMentions.EXPLICIT);
    }

    /**
     * Creates a row for one chat message with the supplied mention matcher.
     *
     * @param message  message to display
     * @param settings shared display settings
     * @param mentions mention matcher used to accent player names
     */
    ChatMessageRow(ChatEntry message, ChatDisplaySettings settings, ChatMentions mentions) {
        this(message, settings, mentions, null);
    }

    /**
     * Creates a row for one chat message with the supplied mention matcher and fade source.
     *
     * @param message  message to display
     * @param settings shared display settings
     * @param mentions mention matcher used to accent player names
     * @param history  overlay that supplies the per-frame fade, or {@code null} for an open log
     */
    ChatMessageRow(ChatEntry message, ChatDisplaySettings settings, ChatMentions mentions,
                   ChatHistoryOverlay history) {
        this.settings = settings;
        this.message = message;
        this.role = message.role();
        this.history = history;
        icon = new RoleIcon(message.role().iconName(), settings.roleColor(role));
        line = new ChatMessageLine(message, settings, mentions);
        text = line.widget();
        add(icon);
        add(text);
        refreshVisibility();
        refreshIconVisibility();
    }

    /**
     * Returns the widget that renders this row.
     *
     * @return this row
     */
    Widget widget() {
        return this;
    }

    /**
     * Returns the mention matcher used by this row.
     *
     * @return mention matcher shared with the rendered line
     */
    ChatMentions mentions() {
        return line.mentions();
    }

    /**
     * Resolves the interactive author or web link under a pointer position.
     * Only the rich label is refined: the single hit test pass picks the author span or the web
     * link that owns the span, and leaves every other hit untouched.
     *
     * @param x horizontal position relative to this row
     * @param y vertical position relative to this row
     * @return the deepest hit widget, or the resolved author or web link
     */
    @Override
    public Widget hitTest(float x, float y) {
        Widget hit = super.hitTest(x, y);
        if (hit != text || actions == null) {
            return hit;
        }
        boolean authorInteractive = authorLink != null && actions.canReplyTo(message);
        if (!authorInteractive && links.isEmpty()) {
            return hit;
        }
        float localX = x - text.bounds().x();
        float localY = y - text.bounds().y();
        int spanIndex = AuthorHitTest.spanAt(text, localX, localY);
        if (spanIndex < 0) {
            return hit;
        }
        if (spanIndex == line.authorSpanIndex() && authorInteractive) {
            return authorLink;
        }
        int linkIndex = line.linkAtSpan(spanIndex);
        if (linkIndex >= 0 && linkIndex < links.size()) {
            return links.get(linkIndex);
        }
        return hit;
    }

    /**
     * Reports whether two consecutive messages share one player header.
     * Only {@code PLAYER} and {@code ADMIN} messages group, and only when the author, level,
     * timestamp, recipient, prefix and suffix are all equal while the author and timestamp
     * are not blank. Server and radio messages never group.
     *
     * @param previous message stored before the candidate
     * @param current  message that may continue the previous one
     * @return true when the current message should be rendered without its own header
     */
    static boolean canGroup(ChatEntry previous, ChatEntry current) {
        if (previous == null || current == null) {
            return false;
        }
        ChatEntry.Role role = previous.role();
        if (role != current.role() || (role != ChatEntry.Role.PLAYER && role != ChatEntry.Role.ADMIN)) {
            return false;
        }
        if (previous.author().isBlank() || !previous.author().equals(current.author())) {
            return false;
        }
        if (previous.level() != current.level()) {
            return false;
        }
        if (previous.time().isBlank() || !previous.time().equals(current.time())) {
            return false;
        }
        return previous.recipient().equals(current.recipient())
                && previous.prefix().equals(current.prefix())
                && previous.suffix().equals(current.suffix());
    }

    /**
     * Recomputes grouping and radio visibility for every rendered row.
     *
     * @param messages stored messages in display order
     * @param rows     rendered rows for the messages, in the same order
     */
    static void refreshRows(List<ChatEntry> messages, List<ChatMessageRow> rows) {
        for (int index = 0; index < rows.size(); index++) {
            ChatMessageRow row = rows.get(index);
            row.refreshVisibility();
            ChatEntry previous = index == 0 ? null : messages.get(index - 1);
            row.setGrouped(previous != null && row.settings.groupMessages()
                    && canGroup(previous, row.message));
        }
    }

    /**
     * Applies whether this row continues the previous message header.
     *
     * @param grouped true to hide the header and role icon
     */
    void setGrouped(boolean grouped) {
        if (this.grouped == grouped) {
            return;
        }
        this.grouped = grouped;
        line.setGrouped(grouped);
        refreshIconVisibility();
    }

    /**
     * Attaches the context actions of the open log that owns this row.
     * A {@code null} action controller removes the context menu.
     *
     * @param actions actions shared by the owning log, or {@code null} for history rows
     */
    void setActions(MessageActions actions) {
        this.actions = actions;
        setContextMenuProvider(actions == null ? null
                : (owner, x, y) -> actions.menu(owner, message, line.plainText()));
        syncLinks();
    }

    /**
     * Updates the opacity applied to the icon and text.
     *
     * @param opacity opacity in the {@code 0..1} range
     */
    void setOpacity(float opacity) {
        icon.setOpacity(opacity);
        line.setOpacity(opacity);
    }

    /**
     * Applies the selected font when the row enters the widget tree.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        settings.addListener(settingsListener);
        refresh(true);
    }

    /**
     * Closes this row's context menu and stops receiving settings updates when it leaves the tree.
     */
    @Override
    protected void onDetached() {
        if (actions != null) {
            actions.closeFor(this);
        }
        settings.removeListener(settingsListener);
        super.onDetached();
    }

    /**
     * Reapplies the selected font after a context change.
     */
    @Override
    protected void onContextChanged() {
        super.onContextChanged();
        refresh();
    }

    /**
     * Applies the shared history fade before drawing the row and its children.
     *
     * @param renderer drawing manager for the current frame
     * @param frame    timing information for the current frame
     */
    @Override
    protected void onDraw(RenderManager renderer, FrameInfo frame) {
        if (history != null) {
            setOpacity(history.rowOpacity());
        }
        super.onDraw(renderer, frame);
    }

    /**
     * Measures the text against the width left after the icon.
     *
     * @param constraints available and required dimensions
     * @return row size
     */
    @Override
    protected Size onMeasure(LayoutConstraints constraints) {
        float width = Math.max(0, constraints.maxWidth());
        float textWidth = Math.max(0, width - leadingWidth());
        Size textSize = text.measure(LayoutConstraints.loose(textWidth, constraints.maxHeight()));
        float height = Math.max(textSize.height(), settings.showIcons() && !grouped ? ICON_SIZE : 0);
        return new Size(width, height);
    }

    /**
     * Places the icon on the first line and wraps the text beside it.
     */
    @Override
    protected void onLayout() {
        float width = Math.max(0, bounds().width());
        float height = Math.max(0, bounds().height());
        float leading = leadingWidth();
        float textWidth = Math.max(0, width - leading);
        Size textSize = text.measure(LayoutConstraints.loose(textWidth, height));
        if (settings.showIcons() && !grouped) {
            float firstLine = text.font() == null ? ICON_SIZE : text.font().lineHeight();
            icon.layout(new Rect(0, Math.max(0, (firstLine - ICON_SIZE) / 2), ICON_SIZE, ICON_SIZE));
        }
        text.layout(new Rect(leading, 0, textWidth, textSize.height()));
        Rect textBounds = text.bounds();
        if (authorLink != null) {
            authorLink.layout(textBounds);
        }
        for (InlineLink link : links) {
            link.layout(textBounds);
        }
    }

    private float leadingWidth() {
        return settings.showIcons() ? ICON_SIZE + ICON_GAP : TEXT_INSET;
    }

    /**
     * Shows radio rows only while radio messages are enabled.
     */
    void refreshVisibility() {
        setVisible(role != ChatEntry.Role.RADIO || settings.showRadio());
    }

    private void refresh() {
        refresh(false);
    }

    private void refresh(boolean attaching) {
        refreshVisibility();
        refreshIconVisibility();
        icon.setTint(settings.roleColor(role));
        if (attaching) {
            line.attach(context());
        } else {
            line.refresh(context());
        }
        syncLinks();
    }

    private void syncLinks() {
        boolean authorEnabled = actions != null
                && (role == ChatEntry.Role.PLAYER || role == ChatEntry.Role.ADMIN)
                && !message.author().isBlank();
        if (authorEnabled && authorLink == null) {
            authorLink = new InlineLink(-1);
            add(authorLink);
        } else if (!authorEnabled && authorLink != null) {
            remove(authorLink);
            authorLink = null;
            line.setAuthorHovered(false);
        }

        int linkCount = actions != null && actions.canOpenLinks() ? line.linkCount() : 0;
        boolean removed = false;
        while (links.size() > linkCount) {
            remove(links.removeLast());
            removed = true;
        }
        while (links.size() < linkCount) {
            InlineLink link = new InlineLink(links.size());
            links.add(link);
            add(link);
        }
        if (removed) {
            line.setHoveredLink(-1);
        }
    }

    private void refreshIconVisibility() {
        icon.setVisible(settings.showIcons() && !grouped);
    }

    /**
     * Invisible hit area over the author name or a web link of an interactive row.
     */
    private final class InlineLink extends Widget {
        private final int index;

        /**
         * Creates a hit area for the author name or one web link.
         *
         * @param index {@code -1} for the author name, otherwise the web link index
         */
        private InlineLink(int index) {
            this.index = index;
        }

        /**
         * Leaves link selection to the owning row.
         *
         * @param x horizontal position relative to this link
         * @param y vertical position relative to this link
         * @return always null
         */
        @Override
        public Widget hitTest(float x, float y) {
            return null;
        }

        /**
         * Requests the pointing-hand cursor over the interactive text.
         *
         * @return the pointing-hand cursor
         */
        @Override
        public Cursor cursor() {
            return Cursor.POINTER;
        }

        /**
         * Highlights the author name or web link under the pointer.
         */
        @Override
        protected void onPointerEnter() {
            updateHighlight(true);
        }

        /**
         * Clears the highlight when the pointer leaves the author name or web link.
         */
        @Override
        protected void onPointerExit() {
            updateHighlight(false);
        }

        /**
         * Replies to the author or opens the web link when the left button is clicked.
         *
         * @param x         horizontal position relative to this link
         * @param y         vertical position relative to this link
         * @param button    pressed mouse button
         * @param modifiers active keyboard modifiers
         * @return true when the click started a reply or opened the link; otherwise the inherited result
         */
        @Override
        protected boolean onClick(float x, float y, MouseButton button, Modifiers modifiers) {
            if (button == MouseButton.LEFT && actions != null
                    && (index < 0 ? actions.replyTo(message)
                    : actions.openLink(line.linkTarget(index)))) {
                return true;
            }
            return super.onClick(x, y, button, modifiers);
        }

        private void updateHighlight(boolean hovered) {
            if (index < 0) {
                line.setAuthorHovered(hovered);
            } else {
                line.setHoveredLink(hovered ? index : -1);
            }
        }
    }
}
