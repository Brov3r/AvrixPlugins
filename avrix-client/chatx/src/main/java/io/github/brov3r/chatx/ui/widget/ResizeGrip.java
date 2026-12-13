package io.github.brov3r.chatx.ui.widget;

import com.lixui.geometry.Point;
import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.platform.Cursor;
import com.lixui.render.RenderManager;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.Widget;
import com.lixui.widget.container.Window;

/**
 * Bottom-right grip that resizes the chat window while enforcing its minimum size.
 */
public final class ResizeGrip extends Widget {
    private static final float MARK_LENGTH = 5;

    private final Window window;
    private float startWidth;
    private float startHeight;
    private float pressCursorX;
    private float pressCursorY;

    /**
     * Creates a resize grip for the supplied window.
     *
     * @param window window to resize
     */
    public ResizeGrip(Window window) {
        this.window = window;
    }

    /**
     * Requests the diagonal resize cursor.
     *
     * @return resize cursor
     */
    @Override
    public Cursor cursor() {
        return Cursor.RESIZE_DIAGONAL;
    }

    /**
     * Draws the diagonal corner marks.
     *
     * @param renderer drawing manager for the current frame
     * @param frame    timing information for the current frame
     */
    @Override
    protected void onDraw(RenderManager renderer, FrameInfo frame) {
        if (context() == null) {
            return;
        }
        Color color = context().theme().textMuted().withAlpha(isHovered() ? 0.9f : 0.55f);
        Paint paint = Paint.solid(color);
        float size = Math.min(bounds().width(), bounds().height());
        for (int index = 1; index <= 3; index++) {
            float offset = index * MARK_LENGTH;
            renderer.strokeLine(new Point(Math.max(0, size - offset - 2), size - 2),
                    new Point(size - 2, Math.max(0, size - offset - 2)), 1, paint);
        }
    }

    /**
     * Captures the pointer and remembers the initial window size and cursor position.
     *
     * @param x         horizontal pointer position relative to the widget
     * @param y         vertical pointer position relative to the widget
     * @param button    pressed button
     * @param modifiers active modifiers
     * @return true when the press was consumed
     */
    @Override
    protected boolean onPointerPress(float x, float y, MouseButton button, Modifiers modifiers) {
        if (button != MouseButton.LEFT) {
            return false;
        }
        startResize(x, y);
        capturePointer(button);
        return true;
    }

    /**
     * Resizes the window while keeping its minimum dimensions.
     *
     * @param x         horizontal pointer position relative to the widget
     * @param y         vertical pointer position relative to the widget
     * @param button    dragged button
     * @param modifiers active modifiers
     * @return true when the drag was consumed
     */
    @Override
    protected boolean onDrag(float x, float y, MouseButton button, Modifiers modifiers) {
        if (button != MouseButton.LEFT) {
            return false;
        }
        resizeTo(x, y);
        return true;
    }

    /**
     * Records the starting window size and the cursor position in viewport coordinates.
     * The absolute position keeps the gesture stable when the window is moved by clamping while
     * the pointer is dragged.
     *
     * @param x horizontal pointer position relative to the widget
     * @param y vertical pointer position relative to the widget
     */
    void startResize(float x, float y) {
        startWidth = window.bounds().width();
        startHeight = window.bounds().height();
        Point origin = absolutePosition();
        pressCursorX = origin.x() + x;
        pressCursorY = origin.y() + y;
    }

    /**
     * Applies the cursor displacement from the press to the starting window size.
     * Dimensions never drop below the window minimum.
     *
     * @param x horizontal pointer position relative to the widget
     * @param y vertical pointer position relative to the widget
     */
    void resizeTo(float x, float y) {
        Point origin = absolutePosition();
        float width = Math.max(window.minimumWidth(), startWidth + origin.x() + x - pressCursorX);
        float height = Math.max(window.minimumHeight(), startHeight + origin.y() + y - pressCursorY);
        window.setSize(width, height);
    }

    /**
     * Keeps the grip transparent outside its bounds.
     *
     * @param x horizontal coordinate relative to the widget
     * @param y vertical coordinate relative to the widget
     * @return this grip when the point is inside, otherwise null
     */
    @Override
    public Widget hitTest(float x, float y) {
        return contains(x, y) ? this : null;
    }
}
