package io.github.brov3r.chatx.ui.widget;

import com.lixui.graphics.Color;
import com.lixui.theme.WidgetStyle;
import com.lixui.widget.IconSet;
import com.lixui.widget.UiContext;
import com.lixui.widget.control.Button;

/**
 * A compact icon-only button that loads a bundled LixUI icon.
 */
public final class IconButton extends Button {
    private final IconSet icons;
    private final float logicalIconSize;
    private final boolean primary;
    private final boolean ghost;

    /**
     * Creates an icon button.
     *
     * @param iconName        bundled icon resource name
     * @param logicalIconSize icon edge length in logical UI units
     * @param primary         whether the button uses the theme primary action style
     */
    public IconButton(String iconName, float logicalIconSize, boolean primary) {
        this(iconName, logicalIconSize, primary, false);
    }

    /**
     * Creates an icon button with an optional transparent ghost surface.
     *
     * @param iconName        bundled icon resource name
     * @param logicalIconSize icon edge length in logical UI units
     * @param primary         whether the button uses the theme primary action style
     * @param ghost           true to draw only the icon with no button surface or border
     */
    public IconButton(String iconName, float logicalIconSize, boolean primary, boolean ghost) {
        this.icons = new IconSet(iconName);
        this.logicalIconSize = logicalIconSize;
        this.primary = primary;
        this.ghost = ghost;
        setIconSize(logicalIconSize);
        setFocusOutlineEnabled(false);
    }

    /**
     * Loads the icon when the button enters the widget tree.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        reloadIcon();
        if (ghost && context() != null) {
            setIconTint(context().theme().textMuted(), context().theme().primary(),
                    context().theme().primary(), context().theme().textMuted().withAlpha(0.4f));
        }
    }

    /**
     * Reloads the icon after a theme or scale change.
     */
    @Override
    protected void onContextChanged() {
        super.onContextChanged();
        reloadIcon();
    }

    /**
     * Releases the icon when the button leaves the widget tree.
     */
    @Override
    protected void onDetached() {
        super.onDetached();
        icons.release(context());
    }

    /**
     * Uses the primary style for the send action and the regular control style otherwise.
     *
     * @return resolved button style
     */
    @Override
    protected WidgetStyle defaultStyle() {
        if (context() == null) {
            return null;
        }
        if (ghost) {
            return ghostStyle(context());
        }
        return primary ? context().theme().primaryStyle() : context().theme().controlStyle();
    }

    private static WidgetStyle ghostStyle(UiContext context) {
        WidgetStyle base = context.theme().controlStyle();
        return new WidgetStyle(Color.TRANSPARENT, Color.TRANSPARENT, Color.TRANSPARENT, Color.TRANSPARENT,
                context.theme().textMuted(), context.theme().textMuted(), Color.TRANSPARENT,
                Color.TRANSPARENT, base.cornerRadius(), 1, 0);
    }

    private void reloadIcon() {
        UiContext context = context();
        if (context == null) {
            return;
        }
        int pixelSize = Math.max(1, Math.round(logicalIconSize * context.density()));
        if (icons.matches(context, pixelSize)) {
            return;
        }
        icons.reload(context, pixelSize);
        setIcon(icons.get(0));
    }
}
