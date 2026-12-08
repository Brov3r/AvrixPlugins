package io.github.brov3r.chatx.ui.message;

import com.lixui.graphics.Color;
import com.lixui.render.ImageStyle;
import com.lixui.render.RenderManager;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.control.Image;

/**
 * A role icon that fades together with its message row.
 */
final class RoleIcon extends Image {
    private static final float ICON_SIZE = 16;
    private float opacity = 1;

    /**
     * Creates a fixed-size role icon with the supplied tint.
     *
     * @param icon bundled icon resource name
     * @param tint icon tint
     */
    RoleIcon(String icon, Color tint) {
        setIcon(icon);
        setTint(tint);
        setImageStyle(ImageStyle.CONTAIN);
        setAutoSize(false);
        setSize(ICON_SIZE, ICON_SIZE);
    }

    /**
     * Updates the opacity applied while drawing this icon.
     *
     * @param opacity opacity in the {@code 0..1} range
     */
    void setOpacity(float opacity) {
        this.opacity = Math.clamp(opacity, 0, 1);
    }

    /**
     * Draws the icon with the current opacity.
     *
     * @param renderer drawing manager for the current frame
     * @param frame    timing information for the current frame
     */
    @Override
    protected void onDraw(RenderManager renderer, FrameInfo frame) {
        if (opacity <= 0) {
            return;
        }
        renderer.withOpacity(opacity, () -> super.onDraw(renderer, frame));
    }
}
