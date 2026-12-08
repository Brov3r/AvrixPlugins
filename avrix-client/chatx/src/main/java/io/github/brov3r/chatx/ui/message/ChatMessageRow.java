package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.layout.LayoutContainer;

/**
 * A single chat entry with a top-aligned role icon and wrapped rich text.
 */
final class ChatMessageRow extends LayoutContainer {
    private static final float ICON_SIZE = 16;
    private static final float ICON_GAP = 5;
    private static final float TEXT_INSET = 4;

    private final ChatDisplaySettings settings;
    private final ChatEntry.Role role;
    private final RoleIcon icon;
    private final ChatMessageLine line;
    private final Widget text;
    private final Runnable settingsListener = this::refresh;

    /**
     * Creates a row for one chat message.
     *
     * @param message  message to display
     * @param settings shared display settings
     */
    ChatMessageRow(ChatEntry message, ChatDisplaySettings settings) {
        this.settings = settings;
        this.role = message.role();
        icon = new RoleIcon(message.role().iconName(), settings.roleColor(role));
        line = new ChatMessageLine(message, settings);
        text = line.widget();
        add(icon);
        add(text);
        refresh();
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
        refresh();
    }

    /** Stops receiving settings updates when the row leaves the widget tree. */
    @Override
    protected void onDetached() {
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
        float height = Math.max(textSize.height(), settings.showIcons() ? ICON_SIZE : 0);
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
        if (settings.showIcons()) {
            float firstLine = text.font() == null ? ICON_SIZE : text.font().lineHeight();
            icon.layout(new Rect(0, Math.max(0, (firstLine - ICON_SIZE) / 2), ICON_SIZE, ICON_SIZE));
        }
        text.layout(new Rect(leading, 0, textWidth, textSize.height()));
    }

    private float leadingWidth() {
        return settings.showIcons() ? ICON_SIZE + ICON_GAP : TEXT_INSET;
    }

    private void refresh() {
        icon.setVisible(settings.showIcons());
        icon.setTint(settings.roleColor(role));
        line.refresh(context());
    }
}
