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
    private float pointerX = -1;
    private float pointerY = -1;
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
                movePointer(press.x(), press.y());
                boolean consumed = dispatch(manager, press);
                buttons.press(press.button().ordinal(), consumed);
                yield consumed;
            }
            case PointerReleased release -> {
                movePointer(release.x(), release.y());
                boolean consumed = buttons.release(release.button().ordinal());
                if (consumed) {
                    dispatch(manager, release);
                }
                yield consumed;
            }
            case PointerScrolled scroll -> {
                movePointer(scroll.x(), scroll.y());
                yield dispatch(manager, scroll);
            }
            case KeyPressed press -> {
                boolean consumed = press.repeat() ? keys.overlayOwns(key) : hasFocus(manager);
                if (!press.repeat()) {
                    keys.press(key, consumed);
                }
                keyBeforeChar = true;
                followUpChar = consumed;
                if (consumed) {
                    dispatch(manager, press);
                }
                yield consumed;
            }
            case KeyReleased release -> {
                boolean consumed = keys.release(key);
                if (consumed) {
                    dispatch(manager, release);
                }
                yield consumed;
            }
            case CharTyped typed -> {
                boolean focused = hasFocus(manager);
                if (focused && (!keyBeforeChar || followUpChar)) {
                    dispatch(manager, typed);
                }
                yield focused || followUpChar;
            }
            case FocusChanged focus -> {
                windowFocused = focus.focused();
                keyBeforeChar = false;
                followUpChar = false;
                // GLFW sends the matching releases after focus loss.
                dispatch(manager, focus);
                yield false;
            }
            case PointerEntered entered -> {
                movePointer(entered.x(), entered.y());
                dispatch(manager, entered);
                yield false;
            }
            case PointerExited exited -> {
                movePointer(exited.x(), exited.y());
                dispatch(manager, exited);
                yield false;
            }
            case PointerMoved moved -> {
                movePointer(moved.x(), moved.y());
                dispatch(manager, moved);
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
            manager.handle(event);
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

    private void movePointer(float x, float y) {
        pointerX = x;
        pointerY = y;
    }

    void recordConsumption(WidgetManager manager, InputEvent event, boolean consumed) {
        if (dispatchManager == manager && dispatchEvent == event) {
            handled |= consumed;
        }
    }

    boolean hasFocus(WidgetManager manager) {
        return windowFocused && failure == null && manager != null && manager.focused() != null;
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
                || (windowFocused && manager != null && manager.blocksPointer(pointerX, pointerY));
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
        movePointer(-1, -1);
        failure = null;
    }
}
