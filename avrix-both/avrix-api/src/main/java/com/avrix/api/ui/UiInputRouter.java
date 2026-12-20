package com.avrix.api.ui;

import com.lixui.input.InputState;
import com.lixui.input.event.CharTyped;
import com.lixui.input.event.FocusChanged;
import com.lixui.input.event.InputEvent;
import com.lixui.input.event.KeyPressed;
import com.lixui.input.event.KeyReleased;
import com.lixui.input.event.PointerEntered;
import com.lixui.input.event.PointerExited;
import com.lixui.input.event.PointerMoved;
import com.lixui.input.event.PointerPressed;
import com.lixui.input.event.PointerReleased;
import com.lixui.input.event.PointerScrolled;
import com.lixui.input.event.TextComposition;
import com.lixui.widget.WidgetManager;

/**
 * Routes window events before the host callback or the game's input snapshot can see them.
 */
final class UiInputRouter {
    private final GestureOwnership buttons = new GestureOwnership();
    private final GestureOwnership keys = new GestureOwnership();
    private WidgetManager dispatchManager;
    private InputEvent dispatchEvent;
    private boolean handled;
    private boolean windowFocused;
    private boolean keyBeforeChar;
    private boolean followUpChar;
    private Throwable failure;

    boolean drain(InputState input, WidgetManager manager, int key) {
        boolean consumed = false;
        InputEvent event;
        while ((event = input.poll()) != null) {
            consumed = handle(manager, event, key);
        }
        return consumed;
    }

    private boolean handle(WidgetManager manager, InputEvent event, int key) {
        return switch (event) {
            case PointerPressed press -> {
                boolean consumed = dispatch(manager, press);
                buttons.press(press.button().ordinal(), consumed);
                yield consumed;
            }
            case PointerReleased release -> {
                boolean consumed = buttons.release(release.button().ordinal());
                // LixUI must clear its ownership record even when the game owns the gesture.
                dispatch(manager, release);
                yield consumed;
            }
            case PointerScrolled scroll -> dispatch(manager, scroll);
            case KeyPressed press -> {
                boolean consumed;
                if (press.repeat()) {
                    consumed = keys.overlayOwns(key);
                    if (consumed) {
                        dispatch(manager, press);
                    }
                } else {
                    consumed = dispatch(manager, press);
                    keys.press(key, consumed);
                }
                keyBeforeChar = true;
                followUpChar = consumed;
                yield consumed;
            }
            case KeyReleased release -> {
                boolean consumed = keys.release(key);
                dispatch(manager, release);
                yield consumed;
            }
            case CharTyped _, TextComposition _ -> {
                if (keyBeforeChar && !followUpChar) {
                    yield hasFocus(manager);
                }
                yield (windowFocused && dispatch(manager, event)) || followUpChar;
            }
            case FocusChanged focus -> {
                windowFocused = focus.focused();
                keyBeforeChar = false;
                followUpChar = false;
                // GLFW sends the matching releases after focus loss.
                dispatch(manager, focus);
                yield false;
            }
            case PointerEntered _, PointerExited _, PointerMoved _ -> {
                dispatch(manager, event);
                yield false;
            }
        };
    }

    private boolean dispatch(WidgetManager manager, InputEvent event) {
        if (manager == null || failure != null) {
            return false;
        }
        WidgetManager previousManager = dispatchManager;
        InputEvent previousEvent = dispatchEvent;
        boolean previousHandled = handled;
        dispatchManager = manager;
        dispatchEvent = event;
        handled = false;
        boolean result;
        try {
            handled = manager.processInput(event);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (RuntimeException | Error exception) {
            // Closing the adapter while its GLFW callback is on the stack would be unsafe.
            failure = exception;
        } finally {
            dispatchManager = previousManager;
            dispatchEvent = previousEvent;
            result = handled;
            handled = previousHandled;
        }
        return result;
    }

    // Keep the partial hit result if a widget throws before processInput can return.
    void recordConsumption(WidgetManager manager, InputEvent event, boolean consumed) {
        if (dispatchManager == manager && dispatchEvent == event) {
            handled |= consumed;
        }
    }

    boolean hasFocus(WidgetManager manager) {
        return windowFocused && failure == null && manager != null && manager.wantsKeyboard();
    }

    boolean ownsButton(int button) {
        return buttons.overlayOwns(button);
    }

    void rememberGameButton(int button) {
        buttons.press(button, false);
    }

    boolean ownsKey(int key) {
        return keys.overlayOwns(key);
    }

    boolean keepsAdapter() {
        return buttons.hasOverlayGesture() || keys.hasOverlayGesture();
    }

    boolean blocksGameHover(boolean overOverlay) {
        return overOverlay && !buttons.hasGameGesture();
    }

    boolean blocksPointer(WidgetManager manager) {
        return buttons.hasOverlayGesture()
                || (windowFocused && manager != null && manager.wantsMouse());
    }

    void finishPoll() {
        keyBeforeChar = false;
        followUpChar = false;
    }

    Throwable takeFailure() {
        Throwable result = failure;
        failure = null;
        return result;
    }

    void reset() {
        buttons.clear();
        keys.clear();
        windowFocused = false;
        finishPoll();
        failure = null;
    }
}
