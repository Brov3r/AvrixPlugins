package io.github.brov3r.chatx.event;

import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.ui.AvrixUi;
import io.github.brov3r.chatx.ui.ChatXWindow;
import org.lwjglx.input.Keyboard;
import zombie.core.Core;
import zombie.input.GameKeyboard;
import zombie.input.KeybindId;

/**
 * Routes the vanilla chat key bindings to the ChatX window.
 */
public final class ChatHotkeyListener {
    private final ChatXWindow window;

    /**
     * Creates a listener bound to the chat window.
     *
     * @param window chat window to toggle or switch
     */
    public ChatHotkeyListener(ChatXWindow window) {
        this.window = window;
    }

    /**
     * Closes the chat as soon as Escape goes down and consumes the release so the pause menu does not open.
     *
     * @param key pressed key code
     */
    @SubscribeEvent(DefaultEvents.ON_KEY_START_PRESSED)
    public void onKeyStartPressed(int key) {
        if (key == Keyboard.KEY_ESCAPE && window.isOpen()) {
            GameKeyboard.eatKeyPress(key);
            AvrixUi.run(window.hasOpenPopup() ? window::closePopupFromEscape : window::closeFromEscape);
        }
    }

    /**
     * Toggles the window with the game chat key and switches rooms with the chat-stream key.
     *
     * @param key pressed key code
     */
    @SubscribeEvent(DefaultEvents.ON_KEY_PRESSED)
    public void onKeyPressed(int key) {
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
                GameKeyboard.eatKeyPress(key);
                AvrixUi.run(window.hasOpenPopup() ? window::closePopupFromEscape : window::closeFromEscape);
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
