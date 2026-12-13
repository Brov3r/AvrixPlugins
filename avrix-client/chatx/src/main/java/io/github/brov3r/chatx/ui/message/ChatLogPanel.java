package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.lixui.theme.WidgetStyle;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.layout.VBox;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Scrollable chat history for one room.
 */
public final class ChatLogPanel extends ScrollPanel {
    private static final float PAGE_PADDING = 4;
    private static final float SCROLLBAR_SPACE = 10;

    private final ChatDisplaySettings settings;
    private final MessageActions actions;
    private final VBox page = new VBox();
    private final ChatBottomSpacer bottomSpacer = new ChatBottomSpacer();
    private final List<ChatEntry> messages = new ArrayList<>();
    private final List<ChatMessageRow> rows = new ArrayList<>();
    private final Runnable settingsListener = this::onSettingsChanged;
    private float previousMaxScroll;
    private float removedHeight;
    private float cachedNaturalHeight = -1;
    private float cachedNaturalWidth = -1;
    private boolean naturalHeightDirty = true;
    private long appendedCount;

    /**
     * Creates a room history populated with the supplied messages.
     * Private replies stay disabled for this constructor.
     *
     * @param messages messages to display
     * @param settings shared display settings
     */
    public ChatLogPanel(List<ChatEntry> messages, ChatDisplaySettings settings) {
        this(messages, settings, null, () -> false, null);
    }

    /**
     * Creates an empty room history with reply actions for its context menu.
     *
     * @param settings shared display settings
     * @param reply    consumer that starts a private reply, or {@code null} to disable replies
     * @param canReply supplier that reports whether private replies are currently available
     * @throws NullPointerException if {@code settings} or {@code canReply} is null
     */
    public ChatLogPanel(ChatDisplaySettings settings, Consumer<String> reply, BooleanSupplier canReply) {
        this(List.of(), settings, reply, canReply, null);
    }

    /**
     * Creates an empty room history with reply and web-link actions.
     *
     * @param settings shared display settings
     * @param reply    consumer that starts a private reply, or {@code null} to disable replies
     * @param canReply supplier that reports whether private replies are currently available
     * @param openLink consumer that opens a validated web link, or {@code null} to disable link opening
     * @throws NullPointerException if {@code settings} or {@code canReply} is null
     */
    public ChatLogPanel(ChatDisplaySettings settings, Consumer<String> reply, BooleanSupplier canReply,
                        Consumer<URI> openLink) {
        this(List.of(), settings, reply, canReply, openLink);
    }

    private ChatLogPanel(List<ChatEntry> messages, ChatDisplaySettings settings,
                         Consumer<String> reply, BooleanSupplier canReply, Consumer<URI> openLink) {
        this.settings = settings;
        actions = new MessageActions(reply, canReply, openLink);
        setHorizontalScrollBarVisible(false);
        setContentInsets(0, SCROLLBAR_SPACE, 0, 0);
        setScrollBarMargin(2);
        page.setPadding(PAGE_PADDING);
        page.setGap(settings.messageSpacing());
        page.add(bottomSpacer);
        for (ChatEntry message : messages) {
            addMessage(message);
        }
        setContent(page);
        settings.addListener(settingsListener);
        applyHistoryLimit();
    }

    /**
     * Leaves the window surface visible behind the message rows.
     *
     * @return null to omit the panel surface and border
     */
    @Override
    protected WidgetStyle surfaceStyle() {
        return null;
    }

    /**
     * Adds a message highlighted with explicit {@code @name} mentions and keeps the newest row visible.
     *
     * @param message message to append
     * @throws NullPointerException if {@code message} is null
     */
    public void addMessage(ChatEntry message) {
        addMessage(message, ChatMentions.EXPLICIT);
    }

    /**
     * Adds a message highlighted with the supplied mention snapshot and keeps the newest row visible.
     *
     * <p>The snapshot is stored on the created row, so its highlighting survives the mentioned
     * player leaving and stays bound to this exact message after the history is trimmed.
     *
     * @param message  message to append
     * @param mentions mention matcher captured for this message
     * @throws NullPointerException if {@code message} or {@code mentions} is null
     */
    public void addMessage(ChatEntry message, ChatMentions mentions) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(mentions, "mentions");
        ChatEntry previous = messages.isEmpty() ? null : messages.getLast();
        ChatMessageRow row = new ChatMessageRow(message, settings, mentions);
        row.setActions(actions);
        row.setGrouped(previous != null && settings.groupMessages()
                && ChatMessageRow.canGroup(previous, message));
        messages.add(message);
        rows.add(row);
        appendedCount++;
        page.add(row.widget());
        invalidateHeight();
        applyHistoryLimit();
    }

    /**
     * Returns the mention snapshot stored for the message at the given display position.
     *
     * @param index zero-based position among the stored messages
     * @return mention matcher that belongs to that message row
     * @throws IndexOutOfBoundsException if no message exists at the position
     */
    ChatMentions mentionsAt(int index) {
        return rows.get(index).mentions();
    }

    /**
     * Returns how many messages this log has appended since construction.
     *
     * <p>The counter never resets, not even after {@link #clear()}, so the history overlay can tell
     * messages that survived a trim apart from messages that were cleared and added again.
     *
     * @return total number of appended messages
     */
    long appendedCount() {
        return appendedCount;
    }

    /**
     * Returns the number of messages currently stored in this log.
     *
     * @return current message count
     */
    int messageCount() {
        return messages.size();
    }

    /**
     * Returns the stored message at the given display position.
     *
     * @param index zero-based position among the stored messages
     * @return message stored at that position
     * @throws IndexOutOfBoundsException if no message exists at the position
     */
    ChatEntry messageAt(int index) {
        return messages.get(index);
    }

    /**
     * Removes every stored message and rendered row.
     */
    public void clear() {
        actions.close();
        for (ChatMessageRow row : rows) {
            page.remove(row.widget());
        }
        rows.clear();
        messages.clear();
        invalidateHeight();
    }

    /**
     * Stops listening to display changes and removes every rendered row.
     */
    public void dispose() {
        settings.removeListener(settingsListener);
        clear();
    }

    /**
     * Returns the stored messages.
     *
     * @return immutable message snapshot
     */
    public List<ChatEntry> messages() {
        return List.copyOf(messages);
    }

    /**
     * Reports whether a message context menu owned by this log is open.
     *
     * @return true while the message menu is open
     */
    public boolean isMessageMenuOpen() {
        return actions.isOpen();
    }

    /**
     * Closes the message context menu owned by this log.
     */
    public void closeMessageMenu() {
        actions.close();
    }

    /**
     * Invalidates the cached height when the room enters the widget tree.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        invalidateHeight();
    }

    /**
     * Invalidates the cached height after the font scale changes.
     */
    @Override
    protected void onContextChanged() {
        super.onContextChanged();
        invalidateHeight();
    }

    /**
     * Closes the message menu before the log leaves the widget tree.
     */
    @Override
    protected void onDetached() {
        actions.close();
        super.onDetached();
    }

    /**
     * Sizes the page to the viewport width and keeps the newest message visible.
     */
    @Override
    protected void onLayout() {
        if (!isVisible()) {
            actions.close();
            return;
        }
        float width = Math.max(0, bounds().width() - contentInsetRight());
        float height = Math.max(0, bounds().height());
        float previousScroll = scrollY();
        boolean atBottom = previousScroll >= previousMaxScroll - 1;
        if (naturalHeightDirty || cachedNaturalWidth != width) {
            cachedNaturalHeight = page.measure(new LayoutConstraints(0, width, 0, Float.MAX_VALUE)).height();
            cachedNaturalWidth = width;
            naturalHeightDirty = false;
        }
        float pageHeight = Math.max(height, cachedNaturalHeight);
        boolean changed = page.size().width() != width || page.size().height() != pageHeight;
        if (changed) {
            page.setSize(width, pageHeight);
        }
        super.onLayout();
        float maxScroll = Math.max(0, pageHeight - height);
        if (atBottom && maxScroll != previousMaxScroll) {
            setScroll(0, maxScroll);
        } else if (!atBottom && removedHeight > 0) {
            setScroll(0, Math.max(0, previousScroll - removedHeight));
        }
        previousMaxScroll = maxScroll;
        removedHeight = 0;
    }

    private void onSettingsChanged() {
        page.setGap(settings.messageSpacing());
        ChatMessageRow.refreshRows(messages, rows);
        applyHistoryLimit();
        invalidateHeight();
    }

    private void applyHistoryLimit() {
        int limit = settings.historyLimit();
        boolean removedHead = false;
        while (rows.size() > limit) {
            ChatMessageRow oldest = rows.remove(0);
            if (oldest.isVisible()) {
                removedHeight += oldest.bounds().height() + page.gap();
            }
            messages.remove(0);
            page.remove(oldest.widget());
            invalidateHeight();
            removedHead = true;
        }
        if (removedHead && !rows.isEmpty()) {
            rows.get(0).setGrouped(false);
        }
    }

    private void invalidateHeight() {
        naturalHeightDirty = true;
    }
}
