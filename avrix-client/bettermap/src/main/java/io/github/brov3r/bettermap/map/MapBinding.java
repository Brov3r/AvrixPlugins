package io.github.brov3r.bettermap.map;

import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import org.lwjgl.glfw.GLFW;
import org.lwjglx.input.KeyCodes;
import zombie.core.Core;
import zombie.input.KeybindId;

/**
 * Immutable snapshot of the vanilla map key binding translated to LixUI keys.
 *
 * @param primary primary key, or {@link Key#UNKNOWN} when unbound or unsupported
 * @param secondary secondary key, or {@link Key#UNKNOWN} when unbound or unsupported
 * @param shift whether the binding requires Shift
 * @param ctrl whether the binding requires Control
 * @param alt whether the binding requires Alt
 */
record MapBinding(Key primary, Key secondary, boolean shift, boolean ctrl, boolean alt) {
    /**
     * Captures the current vanilla map key binding.
     * Must be called on the game thread.
     *
     * @return snapshot of the current map key binding
     */
    static MapBinding capture() {
        Core.KeyBinding binding = Core.getInstance().getKeyBinding(KeybindId.MAP);
        return new MapBinding(toKey(binding.keyValue()), toKey(binding.altKey()),
                binding.shift(), binding.ctrl(), binding.alt());
    }

    /**
     * Reports whether a pressed key and modifiers match this binding.
     *
     * @param key pressed LixUI key
     * @param modifiers modifiers held with the key
     * @return true when the key is bound and the modifier state matches; always false for unknown keys
     */
    boolean matches(Key key, Modifiers modifiers) {
        if (key == null || key == Key.UNKNOWN || modifiers == null) {
            return false;
        }
        if (key != primary && key != secondary) {
            return false;
        }
        return modifiers.shift() == shift && modifiers.control() == ctrl && modifiers.alt() == alt;
    }

    private static Key toKey(int legacy) {
        if (legacy <= 0 || legacy >= 10000) {
            return Key.UNKNOWN;
        }
        int glfw = KeyCodes.toGlfwKey(legacy);
        if (glfw >= GLFW.GLFW_KEY_A && glfw <= GLFW.GLFW_KEY_Z) {
            return keyFrom(Key.A, glfw - GLFW.GLFW_KEY_A);
        }
        if (glfw >= GLFW.GLFW_KEY_0 && glfw <= GLFW.GLFW_KEY_9) {
            return keyFrom(Key.DIGIT_0, glfw - GLFW.GLFW_KEY_0);
        }
        if (glfw >= GLFW.GLFW_KEY_F1 && glfw <= GLFW.GLFW_KEY_F25) {
            return keyFrom(Key.F1, glfw - GLFW.GLFW_KEY_F1);
        }
        if (glfw >= GLFW.GLFW_KEY_KP_0 && glfw <= GLFW.GLFW_KEY_KP_EQUAL) {
            return keyFrom(Key.KEYPAD_0, glfw - GLFW.GLFW_KEY_KP_0);
        }
        return switch (glfw) {
            case GLFW.GLFW_KEY_SPACE -> Key.SPACE;
            case GLFW.GLFW_KEY_ESCAPE -> Key.ESCAPE;
            case GLFW.GLFW_KEY_ENTER -> Key.ENTER;
            case GLFW.GLFW_KEY_TAB -> Key.TAB;
            case GLFW.GLFW_KEY_BACKSPACE -> Key.BACKSPACE;
            case GLFW.GLFW_KEY_DELETE -> Key.DELETE;
            case GLFW.GLFW_KEY_INSERT -> Key.INSERT;
            case GLFW.GLFW_KEY_LEFT -> Key.LEFT;
            case GLFW.GLFW_KEY_RIGHT -> Key.RIGHT;
            case GLFW.GLFW_KEY_UP -> Key.UP;
            case GLFW.GLFW_KEY_DOWN -> Key.DOWN;
            case GLFW.GLFW_KEY_HOME -> Key.HOME;
            case GLFW.GLFW_KEY_END -> Key.END;
            case GLFW.GLFW_KEY_PAGE_UP -> Key.PAGE_UP;
            case GLFW.GLFW_KEY_PAGE_DOWN -> Key.PAGE_DOWN;
            case GLFW.GLFW_KEY_LEFT_SHIFT -> Key.SHIFT_LEFT;
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> Key.SHIFT_RIGHT;
            case GLFW.GLFW_KEY_LEFT_CONTROL -> Key.CONTROL_LEFT;
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> Key.CONTROL_RIGHT;
            case GLFW.GLFW_KEY_LEFT_ALT -> Key.ALT_LEFT;
            case GLFW.GLFW_KEY_RIGHT_ALT -> Key.ALT_RIGHT;
            case GLFW.GLFW_KEY_LEFT_SUPER -> Key.SUPER_LEFT;
            case GLFW.GLFW_KEY_RIGHT_SUPER -> Key.SUPER_RIGHT;
            case GLFW.GLFW_KEY_CAPS_LOCK -> Key.CAPS_LOCK;
            case GLFW.GLFW_KEY_SCROLL_LOCK -> Key.SCROLL_LOCK;
            case GLFW.GLFW_KEY_NUM_LOCK -> Key.NUM_LOCK;
            case GLFW.GLFW_KEY_PRINT_SCREEN -> Key.PRINT_SCREEN;
            case GLFW.GLFW_KEY_PAUSE -> Key.PAUSE;
            case GLFW.GLFW_KEY_MENU -> Key.MENU;
            case GLFW.GLFW_KEY_MINUS -> Key.MINUS;
            case GLFW.GLFW_KEY_EQUAL -> Key.EQUAL;
            case GLFW.GLFW_KEY_LEFT_BRACKET -> Key.LEFT_BRACKET;
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> Key.RIGHT_BRACKET;
            case GLFW.GLFW_KEY_BACKSLASH -> Key.BACKSLASH;
            case GLFW.GLFW_KEY_SEMICOLON -> Key.SEMICOLON;
            case GLFW.GLFW_KEY_APOSTROPHE -> Key.APOSTROPHE;
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> Key.GRAVE;
            case GLFW.GLFW_KEY_COMMA -> Key.COMMA;
            case GLFW.GLFW_KEY_PERIOD -> Key.PERIOD;
            case GLFW.GLFW_KEY_SLASH -> Key.SLASH;
            case GLFW.GLFW_KEY_WORLD_1 -> Key.WORLD_1;
            case GLFW.GLFW_KEY_WORLD_2 -> Key.WORLD_2;
            default -> Key.UNKNOWN;
        };
    }

    private static Key keyFrom(Key base, int offset) {
        return Key.values()[base.ordinal() + offset];
    }
}
