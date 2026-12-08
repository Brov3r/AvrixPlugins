package io.github.brov3r.chatx.ui.widget;

import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.layout.LayoutContainer;

import java.util.List;

/**
 * Fixed-row option list used by the chat level selector popup.
 */
final class LevelMenu extends LayoutContainer {
    private static final float PADDING = 0;
    private static final float GAP = 2;
    private static final float ROW_HEIGHT = 26;

    private final List<? extends Widget> options;

    /**
     * Creates a menu with fixed-height option rows.
     *
     * @param options option widgets in display order
     */
    LevelMenu(List<? extends Widget> options) {
        this.options = List.copyOf(options);
        for (Widget option : this.options) {
            add(option);
        }
    }

    /**
     * Returns the preferred content height for the popup.
     *
     * @return menu height in logical UI units
     */
    float preferredHeight() {
        int count = options.size();
        return PADDING * 2 + count * ROW_HEIGHT + Math.max(0, count - 1) * GAP;
    }

    /**
     * Measures the fixed-width option column.
     *
     * @param constraints available and required dimensions
     * @return menu size
     */
    @Override
    protected Size onMeasure(LayoutConstraints constraints) {
        return new Size(constraints.maxWidth(), preferredHeight());
    }

    /**
     * Places every option in an equal-height row.
     */
    @Override
    protected void onLayout() {
        float width = Math.max(0, bounds().width() - PADDING * 2);
        float y = PADDING;
        for (Widget option : options) {
            option.layout(new Rect(PADDING, y, width, ROW_HEIGHT));
            y += ROW_HEIGHT + GAP;
        }
    }
}
