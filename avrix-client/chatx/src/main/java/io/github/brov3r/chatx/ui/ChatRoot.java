package io.github.brov3r.chatx.ui;

import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.layout.LayoutContainer;

/**
 * Root layout that keeps the composer pinned to the bottom while the room tabs fill the rest.
 */
final class ChatRoot extends LayoutContainer {
    private final Widget rooms;
    private final Widget inputBar;

    /**
     * Creates the root layout.
     *
     * @param rooms    room tab panel
     * @param inputBar composer row
     */
    ChatRoot(Widget rooms, Widget inputBar) {
        this.rooms = rooms;
        this.inputBar = inputBar;
        add(rooms);
        add(inputBar);
    }

    /**
     * Reports the available content area.
     *
     * @param constraints available and required dimensions
     * @return content size
     */
    @Override
    protected Size onMeasure(LayoutConstraints constraints) {
        return new Size(constraints.maxWidth(), constraints.maxHeight());
    }

    /**
     * Gives the composer its natural height and the remaining space to the room panel.
     */
    @Override
    protected void onLayout() {
        float width = Math.max(0, bounds().width());
        float height = Math.max(0, bounds().height());
        float inputHeight = Math.min(height, inputBar.measure(
                LayoutConstraints.loose(width, height)).height());
        float chatHeight = Math.max(0, height - inputHeight);
        rooms.layout(new Rect(0, 0, width, chatHeight));
        inputBar.layout(new Rect(0, chatHeight, width, inputHeight));
    }
}
