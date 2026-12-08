package io.github.brov3r.chatx.ui.widget;

import com.lixui.graphics.Color;
import com.lixui.theme.WidgetState;
import com.lixui.theme.WidgetStyle;
import com.lixui.widget.Widget;
import com.lixui.widget.control.Button;
import com.lixui.widget.control.CheckBox;
import com.lixui.widget.control.NumberStepper;
import com.lixui.widget.control.SegmentedButton;

/**
 * Applies shared visual and audio behavior to a widget tree.
 */
public final class UiSupport {

    private UiSupport() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Disables focus outlines and assigns vanilla UI click sounds.
     *
     * @param root widget tree root
     */
    public static void configure(Widget root) {
        disableFocusOutlines(root);
        applySounds(root);
    }

    /**
     * Applies an opacity multiplier to a widget style.
     *
     * @param style   base style
     * @param opacity opacity in the {@code 0..1} range
     * @return translucent style, or the original style when fully opaque
     */
    public static WidgetStyle translucent(WidgetStyle style, float opacity) {
        if (style == null || opacity >= 1) {
            return style;
        }
        return new WidgetStyle(
                fade(style.background(WidgetState.NORMAL), opacity),
                fade(style.background(WidgetState.HOVERED), opacity),
                fade(style.background(WidgetState.PRESSED), opacity),
                fade(style.background(WidgetState.DISABLED), opacity),
                style.text(WidgetState.NORMAL),
                style.text(WidgetState.DISABLED),
                style.border(WidgetState.NORMAL),
                style.border(WidgetState.FOCUSED),
                style.cornerRadius(),
                style.padding(),
                style.borderWidth());
    }

    private static Color fade(Color color, float opacity) {
        return color.withAlpha(color.a() * opacity);
    }

    /**
     * Disables focus outlines on a widget and every descendant.
     *
     * @param widget widget tree root
     */
    public static void disableFocusOutlines(Widget widget) {
        widget.setFocusOutlineEnabled(false);
        for (Widget child : widget.children()) {
            disableFocusOutlines(child);
        }
    }

    private static void applySounds(Widget widget) {
        if (widget instanceof CheckBox) {
            widget.setSoundPlayer(GameSounds::toggleTickBox);
        } else if (widget instanceof NumberStepper) {
            widget.setSoundPlayer(GameSounds::click);
        } else if (widget instanceof SegmentedButton) {
            widget.setSoundPlayer(GameSounds::click);
        } else if (widget instanceof Button) {
            widget.setSoundPlayer(GameSounds::click);
        }
        for (Widget child : widget.children()) {
            applySounds(child);
        }
    }
}
