package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.widget.UiSupport;

import com.lixui.geometry.Rect;
import com.lixui.theme.WidgetStyle;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * Background-free copy of the chat history that stays readable and fades out after the window closes.
 */
public final class ChatHistoryOverlay extends ScrollPanel {
    private static final float PAGE_PADDING = 4;
    private static final float ROW_GAP = 3;
    private static final float MAX_FADE_SECONDS = 1.2f;

    private final ChatDisplaySettings settings;
    private final VBox body = new VBox();
    private final ChatBottomSpacer bottomSpacer = new ChatBottomSpacer();
    private final List<ChatMessageRow> rows = new ArrayList<>();
    private final List<ChatEntry> shownMessages = new ArrayList<>();
    private final Runnable settingsListener = this::onSettingsChanged;
    private float remainingSeconds;
    private float fadeSeconds;
    private float cachedNaturalHeight = -1;
    private float cachedNaturalWidth = -1;
    private boolean naturalHeightDirty = true;

    /**
     * Leaves the game visible behind the fading message rows.
     * @return null to omit the panel surface and border
     */
    @Override
    public WidgetStyle surfaceStyle() {
        return null;
    }

    /**
     * Creates a hidden history overlay.
     *
     * @param settings shared display settings
     */
    public ChatHistoryOverlay(ChatDisplaySettings settings) {
        this.settings = settings;
        setHorizontalScrollBarVisible(false);
        setVerticalScrollBarVisible(false);
        setScrollBarMargin(2);
        setAlwaysOnTop(true);
        setVisible(false);
        body.setPadding(PAGE_PADDING);
        body.setGap(ROW_GAP);
        body.add(bottomSpacer);
        setContent(body);
        settings.addListener(settingsListener);
        UiSupport.configure(this);
    }

    /**
     * Rebuilds the overlay with the supplied messages and restarts the fade timer.
     *
     * @param messages       messages to display
     * @param area           screen area occupied by the overlay
     * @param visibleSeconds time in seconds before the overlay disappears
     */
    public void showMessages(List<ChatEntry> messages, Rect area, float visibleSeconds) {
        if (messages.isEmpty()) {
            hide();
            return;
        }
        int dropped = droppedPrefixCount(messages);
        if (dropped >= 0) {
            int overlap = shownMessages.size() - dropped;
            for (int i = 0; i < dropped; i++) {
                removeOldestRow();
            }
            for (int i = overlap; i < messages.size(); i++) {
                addRow(messages.get(i));
                shownMessages.add(messages.get(i));
            }
            if (dropped > 0 || messages.size() > overlap) {
                invalidateHeight();
            }
            applyHistoryLimit();
        } else {
            rebuild(messages);
        }
        show(area, visibleSeconds);
    }

    /**
     * Places the overlay over the supplied area and starts the hold timer.
     *
     * @param area           screen area occupied by the overlay
     * @param visibleSeconds time in seconds before the overlay starts fading
     */
    public void show(Rect area, float visibleSeconds) {
        if (visibleSeconds <= 0 || rows.isEmpty()) {
            setVisible(false);
            return;
        }
        remainingSeconds = visibleSeconds;
        fadeSeconds = Math.min(MAX_FADE_SECONDS, Math.max(0.2f, visibleSeconds * 0.25f));
        setBounds(area);
        setOpacity(1);
        setVisible(true);
    }

    /**
     * Hides the fading history immediately.
     */
    public void hide() {
        remainingSeconds = 0;
        setOpacity(0);
        setVisible(false);
    }

    /**
     * Removes every rendered history row.
     */
    public void clear() {
        for (ChatMessageRow row : rows) {
            body.remove(row.widget());
        }
        rows.clear();
        shownMessages.clear();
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
     * Sizes the history to the viewport and keeps the newest row visible.
     */
    @Override
    protected void onLayout() {
        if (!isVisible()) {
            return;
        }
        float width = Math.max(0, bounds().width());
        float height = Math.max(0, bounds().height());
        if (naturalHeightDirty || cachedNaturalWidth != width) {
            cachedNaturalHeight = body.measure(new LayoutConstraints(0, width, 0, Float.MAX_VALUE)).height();
            cachedNaturalWidth = width;
            naturalHeightDirty = false;
        }
        float bodyHeight = Math.max(height, cachedNaturalHeight);
        if (body.size().width() != width || body.size().height() != bodyHeight) {
            body.setSize(width, bodyHeight);
        }
        super.onLayout();
        float bottom = Math.max(0, bodyHeight - height);
        if (scrollY() != bottom) {
            setScroll(0, bottom);
        }
    }

    /**
     * Keeps the fading history transparent to pointer input.
     *
     * @param x horizontal coordinate relative to the widget
     * @param y vertical coordinate relative to the widget
     * @return always null
     */
    @Override
    public Widget hitTest(float x, float y) {
        return null;
    }

    /**
     * Invalidates the cached height when the overlay enters the widget tree.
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
     * Holds the history fully opaque, then fades it out smoothly.
     *
     * @param frame timing information for the current frame
     */
    @Override
    public void onUpdate(FrameInfo frame) {
        if (!isVisible()) {
            return;
        }
        remainingSeconds -= frame.deltaSeconds();
        if (remainingSeconds <= 0) {
            setVisible(false);
            return;
        }
        float opacity = remainingSeconds > fadeSeconds
                ? 1
                : Math.clamp(remainingSeconds / fadeSeconds, 0, 1);
        setOpacity(opacity);
    }

    private void applyHistoryLimit() {
        int limit = settings.historyLimit();
        while (rows.size() > limit) {
            removeOldestRow();
        }
    }

    private void removeOldestRow() {
        ChatMessageRow oldest = rows.remove(0);
        shownMessages.remove(0);
        body.remove(oldest.widget());
        invalidateHeight();
    }

    private int droppedPrefixCount(List<ChatEntry> messages) {
        int maxDrop = Math.min(shownMessages.size(), messages.size());
        for (int dropped = 0; dropped <= maxDrop; dropped++) {
            int overlap = shownMessages.size() - dropped;
            if (messages.size() >= overlap
                    && messages.subList(0, overlap).equals(shownMessages.subList(dropped, shownMessages.size()))) {
                return dropped;
            }
        }
        return -1;
    }

    private void rebuild(List<ChatEntry> messages) {
        for (ChatMessageRow row : rows) {
            body.remove(row.widget());
        }
        rows.clear();
        shownMessages.clear();
        for (ChatEntry message : messages) {
            addRow(message);
            shownMessages.add(message);
        }
        applyHistoryLimit();
        invalidateHeight();
    }

    private void addRow(ChatEntry message) {
        ChatMessageRow row = new ChatMessageRow(message, settings);
        rows.add(row);
        body.add(row.widget());
        invalidateHeight();
    }

    private void onSettingsChanged() {
        applyHistoryLimit();
        invalidateHeight();
    }

    private void invalidateHeight() {
        naturalHeightDirty = true;
    }

    private void setOpacity(float opacity) {
        float scaled = opacity * settings.historyOpacity();
        for (ChatMessageRow row : rows) {
            row.setOpacity(scaled);
        }
    }
}
