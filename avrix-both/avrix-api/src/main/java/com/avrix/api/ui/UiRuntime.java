package com.avrix.api.ui;

import com.lixui.input.InputState;
import com.lixui.input.event.InputEvent;
import com.lixui.widget.WidgetManager;

/**
 * Connects the overlay to the client display and input mixins.
 */
public final class UiRuntime {
    private UiRuntime() {
    }

    /**
     * Applies the current display viewport and publishes overlay changes before the scheduler runs.
     *
     * @param window current GLFW window on the render thread
     */
    public static void prepareFrame(long window) {
        AvrixUi.prepareFrame(window);
    }

    /**
     * Drains movement and focus events before the host samples input.
     */
    public static void finishInput() {
        AvrixUi.finishInput();
    }

    /**
     * Routes events from the overlay adapter before it calls the host callback.
     *
     * @param input input queue owned by the originating GLFW adapter
     * @param key raw GLFW key for a keyboard callback, or {@code -1} for other callbacks
     * @return true if the callback's event belongs to the overlay
     */
    public static boolean routeInput(InputState input, int key) {
        return AvrixUi.routeInput(input, key);
    }

    /**
     * Publishes the outcome of LixUI dispatch to the originating window callback.
     *
     * @param manager manager that dispatched the event
     * @param event input event handled by LixUI
     * @param consumed whether a widget handled the event
     */
    public static void recordConsumption(WidgetManager manager, InputEvent event, boolean consumed) {
        AvrixUi.recordInputConsumption(manager, event, consumed);
    }

    /**
     * Tests ownership of a button before the native mouse state is sampled on the render thread.
     *
     * @param button GLFW mouse button index
     * @return true if the overlay owns this button until its release
     */
    public static boolean ownsButton(int button) {
        return AvrixUi.ownsButton(button);
    }

    /**
     * Tests ownership of a key before the native keyboard state is sampled on the render thread.
     *
     * @param key GLFW key code
     * @return true if the overlay owns this key until its release
     */
    public static boolean ownsKey(int key) {
        return AvrixUi.ownsKey(key);
    }

    /**
     * Reports whether to suppress native hover handling while preserving game-owned drags.
     *
     * @return true when the overlay blocks native hover handling
     */
    public static boolean blocksGameHover() {
        return AvrixUi.blocksGameHover();
    }
}
