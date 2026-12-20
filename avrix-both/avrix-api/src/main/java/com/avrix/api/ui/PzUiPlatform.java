package com.avrix.api.ui;

import com.lixui.geometry.Rect;
import com.lixui.glfw.GlfwPlatform;
import com.lixui.platform.Cursor;
import com.lixui.platform.CustomCursor;
import com.lixui.platform.UiPlatform;
import org.lwjglx.opengl.Display;
import zombie.input.Mouse;

import java.util.Objects;

/**
 * Delegates native UI operations to LixUI while preserving the game cursor between interactions.
 */
final class PzUiPlatform implements UiPlatform {
    private GlfwPlatform platform;
    private long window;
    private boolean cursorChanged;

    /**
     * Reads the clipboard of the active game window.
     *
     * @return clipboard text, or an empty string when unavailable
     */
    @Override
    public String clipboardText() {
        GlfwPlatform current = currentPlatform();
        return current == null ? "" : current.clipboardText();
    }

    /**
     * Copies text to the clipboard when a game window is available.
     *
     * @param text text to copy
     * @throws NullPointerException if the text is null
     * @throws IllegalArgumentException if the text contains an embedded NUL
     */
    @Override
    public void setClipboardText(String text) {
        Objects.requireNonNull(text, "text");
        GlfwPlatform current = currentPlatform();
        if (current != null) {
            current.setClipboardText(text);
        }
    }

    /**
     * Positions the input method candidate window near the active editor.
     *
     * @param bounds logical caret rectangle
     * @throws NullPointerException if the rectangle is null
     */
    @Override
    public void setTextInputArea(Rect bounds) {
        Objects.requireNonNull(bounds, "bounds");
        GlfwPlatform current = currentPlatform();
        if (current != null) {
            current.setTextInputArea(bounds);
        }
    }

    /**
     * Selects a standard cursor or restores the game's cursor.
     *
     * @param cursor requested pointer shape
     * @throws NullPointerException if the cursor is null
     */
    @Override
    public void setCursor(Cursor cursor) {
        Objects.requireNonNull(cursor, "cursor");
        if (cursor == Cursor.DEFAULT) {
            restoreCursor();
            return;
        }
        GlfwPlatform current = currentPlatform();
        if (current != null) {
            current.setCursor(cursor);
            cursorChanged = true;
        }
    }

    /**
     * Selects a custom pointer on the current game window.
     *
     * @param cursor image and hotspot in physical pixels
     * @throws NullPointerException if the cursor is null
     * @throws IllegalStateException if GLFW cannot create the cursor
     */
    @Override
    public void setCustomCursor(CustomCursor cursor) {
        Objects.requireNonNull(cursor, "cursor");
        GlfwPlatform current = currentPlatform();
        if (current != null) {
            current.setCustomCursor(cursor);
            cursorChanged = true;
        }
    }

    private GlfwPlatform currentPlatform() {
        long current = Display.getWindow();
        if (current == 0L) {
            return null;
        }
        if (platform == null) {
            platform = GlfwPlatform.install(current);
            window = current;
        }
        return window == current ? platform : null;
    }

    void restoreCursor() {
        if (cursorChanged && Display.isCreated() && window == Display.getWindow()) {
            platform.setCursor(Cursor.DEFAULT);
            Mouse.initCustomCursor();
            cursorChanged = false;
        }
    }

    void close(boolean liveWindow) {
        try {
            // GlfwPlatform.close resets the native cursor and must never touch a destroyed window.
            if (liveWindow && platform != null && window == Display.getWindow()) {
                platform.close();
                Mouse.initCustomCursor();
            }
        } finally {
            platform = null;
            window = 0L;
            cursorChanged = false;
        }
    }
}
