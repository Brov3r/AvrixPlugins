package io.github.brov3r.chatx.event;

import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.ui.AvrixUi;
import io.github.brov3r.chatx.ui.ChatXWindow;
import org.lwjglx.input.Keyboard;
import zombie.core.Core;
import zombie.input.GameKeyboard;
import zombie.input.KeybindId;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Routes the vanilla chat key bindings to the ChatX window.
 */
public final class ChatHotkeyListener {
    private final ChatXWindow window;
    private final BooleanSupplier ready;

    /**
     * Creates a listener that handles keys during every game session.
     *
     * @param window chat window to toggle or switch
     * @throws NullPointerException if window is null
     */
    public ChatHotkeyListener(ChatXWindow window) {
        this(window, () -> true);
    }

    /**
     * Creates a listener that handles keys only while the chat session is ready.
     *
     * @param window chat window to toggle or switch
     * @param ready  predicate telling whether the chat session owns game input
     * @throws NullPointerException if an argument is null
     */
    public ChatHotkeyListener(ChatXWindow window, BooleanSupplier ready) {
        this.window = Objects.requireNonNull(window, "window");
        this.ready = Objects.requireNonNull(ready, "ready");
    }

    /**
     * Closes the open popup or the chat window when Escape goes down.
     * <p>
     * The press is consumed exactly once so the pause menu does not open afterwards.
     *
     * @param key pressed key code
     */
    @SubscribeEvent("OnKeyStartPressed")
    public void onKeyStartPressed(int key) {
        if (!ready.getAsBoolean()) {
            return;
        }
        if (key == Keyboard.KEY_ESCAPE && window.isOpen()) {
            GameKeyboard.eatKeyPress(key);
            AvrixUi.run(window::closePopupFromEscape);
        }
    }

    /**
     * Toggles the window with the game chat key and switches rooms with the chat-stream key.
     * <p>
     * The game delivers this event on key release, so Escape is only routed to the window here.
     *
     * @param key released key code
     */
    @SubscribeEvent("OnKeyPressed")
    public void onKeyPressed(int key) {
        if (!ready.getAsBoolean()) {
            return;
        }
        Core core = Core.getInstance();
        boolean captured = AvrixUi.isKeyboardCaptured();
        boolean visible = window.isOpen();
        if (!visible && !captured && (core.isKey(KeybindId.TOGGLE_CHAT, key)
                || core.isKey(KeybindId.ALT_TOGGLE_CHAT, key))) {
            AvrixUi.run(window::openFromHotkey);
            return;
        }
        if (visible && key == Keyboard.KEY_ESCAPE) {
            if (!captured) {
                AvrixUi.run(window::closePopupFromEscape);
            }
            return;
        }
        if (visible && core.isKey(KeybindId.TOGGLE_CHAT, key)) {
            if (!captured) {
                AvrixUi.run(window::closeFromHotkey);
            }
            return;
        }
        if (visible && core.isKey(KeybindId.ALT_TOGGLE_CHAT, key)) {
            if (!captured) {
                AvrixUi.run(window::focusComposerFromHotkey);
            }
            return;
        }
        if (visible && !captured && core.isKey(KeybindId.SWITCH_CHAT_STREAM, key)) {
            AvrixUi.run(window::switchChatLevel);
        }
    }
}
