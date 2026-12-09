package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * Scrollable chat history for one room.
 */
public final class ChatLogPanel extends ScrollPanel {
    private static final float PAGE_PADDING = 4;
    private static final float ROW_GAP = 3;
    private static final float SCROLLBAR_SPACE = 10;

    private final ChatDisplaySettings settings;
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

    /**
     * Creates a room history populated with the supplied messages.
     *
     * @param messages messages to display
     * @param settings shared display settings
     */
    public ChatLogPanel(List<ChatEntry> messages, ChatDisplaySettings settings) {
        this.settings = settings;
        setHorizontalScrollBarVisible(false);
        setContentInsets(0, SCROLLBAR_SPACE, 0, 0);
        setScrollBarMargin(2);
        page.setPadding(PAGE_PADDING);
        page.setGap(ROW_GAP);
        page.add(bottomSpacer);
        for (ChatEntry message : messages) {
            addMessage(message);
        }
        setContent(page);
        settings.addListener(settingsListener);
        applyHistoryLimit();
    }

    /**
     * Adds a message and keeps the newest row visible.
     *
     * @param message message to append
     */
    public void addMessage(ChatEntry message) {
        messages.add(message);
        ChatMessageRow row = new ChatMessageRow(message, settings);
        rows.add(row);
        page.add(row.widget());
        invalidateHeight();
        applyHistoryLimit();
    }

    /**
     * Removes every stored message and rendered row.
     */
    public void clear() {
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
     * Sizes the page to the viewport width and keeps the newest message visible.
     */
    @Override
    protected void onLayout() {
        if (!isVisible()) {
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
        applyHistoryLimit();
        invalidateHeight();
    }

    private void applyHistoryLimit() {
        int limit = settings.historyLimit();
        while (rows.size() > limit) {
            ChatMessageRow oldest = rows.remove(0);
            removedHeight += oldest.bounds().height() + ROW_GAP;
            messages.remove(0);
            page.remove(oldest.widget());
            invalidateHeight();
        }
    }

    private void invalidateHeight() {
        naturalHeightDirty = true;
    }
}
