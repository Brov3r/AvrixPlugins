package io.github.brov3r.chatx.ui.widget;

import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.widget.control.Input;

/**
 * Text input that plays the vanilla UI click sound when focused by the pointer.
 */
public final class SoundInput extends Input {
    private Runnable escapeAction;
    private Runnable previousAction;
    private Runnable nextAction;

    /**
     * Creates an empty input with a click sound.
     */
    public SoundInput() {
        setSoundPlayer(GameSounds::click);
    }

    /**
     * Assigns the action invoked when Escape is pressed.
     *
     * @param escapeAction escape callback, or null to clear it
     */
    public void setOnEscape(Runnable escapeAction) {
        this.escapeAction = escapeAction;
    }

    /**
     * Assigns the actions invoked by unmodified Up and Down key presses.
     *
     * @param previous action for the Up key, or null to disable it
     * @param next     action for the Down key, or null to disable it
     */
    public void setHistoryActions(Runnable previous, Runnable next) {
        this.previousAction = previous;
        this.nextAction = next;
    }

    /**
     * Navigates the composer history and closes the chat window on Escape.
     *
     * @param key       pressed key
     * @param modifiers active modifiers
     * @param repeat    whether this is a key repeat
     * @return true when the key was consumed
     */
    @Override
    protected boolean onKeyPressed(Key key, Modifiers modifiers, boolean repeat) {
        if (isEnabled() && Modifiers.NONE.equals(modifiers)) {
            if (key == Key.UP && previousAction != null) {
                previousAction.run();
                return true;
            }
            if (key == Key.DOWN && nextAction != null) {
                nextAction.run();
                return true;
            }
        }
        if (key == Key.ESCAPE && escapeAction != null) {
            if (!repeat) {
                escapeAction.run();
            }
            return true;
        }
        return super.onKeyPressed(key, modifiers, repeat);
    }

    /**
     * Plays a click sound when the field is pressed with the left button.
     *
     * @param x         horizontal pointer position relative to the widget
     * @param y         vertical pointer position relative to the widget
     * @param button    pressed button
     * @param modifiers active modifiers
     * @return true when the field consumed the press
     */
    @Override
    protected boolean onPointerPress(float x, float y, MouseButton button, Modifiers modifiers) {
        boolean handled = super.onPointerPress(x, y, button, modifiers);
        if (handled && button == MouseButton.LEFT) {
            playSound();
        }
        return handled;
    }
}
