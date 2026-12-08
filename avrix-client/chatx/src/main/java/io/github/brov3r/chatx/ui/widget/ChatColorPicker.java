package io.github.brov3r.chatx.ui.widget;

import com.lixui.graphics.Color;
import com.lixui.theme.WidgetState;
import com.lixui.widget.control.ColorPicker;

/**
 * Color picker whose field and popup fields do not draw focus outlines.
 */
public final class ChatColorPicker extends ColorPicker {

    /**
     * Creates a color picker with the supplied initial color.
     *
     * @param color initial color
     */
    public ChatColorPicker(Color color) {
        super(color);
        UiSupport.disableFocusOutlines(popup());
    }

    /**
     * Uses the normal field border while focused so the picker does not show a focus ring.
     *
     * @return the resolved widget state without focus highlighting
     */
    @Override
    protected WidgetState state() {
        WidgetState state = super.state();
        return state == WidgetState.FOCUSED ? WidgetState.NORMAL : state;
    }
}
