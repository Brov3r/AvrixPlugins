package com.avrix.api.ui;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.lixui.render.Viewport;
import com.lixui.widget.WidgetManager;

/**
 * Tracks committed overlay transitions and render-thread viewport changes.
 */
final class OverlayLifecycle {
    enum State {
        /** The overlay is waiting for its initial viewport on the render thread. */
        WAITING,
        /** The manager and its viewport are ready. */
        AVAILABLE,
        /** The overlay is disabled until the display is recreated. */
        FAILED,
        /** The render loop has permanently closed the overlay. */
        CLOSED
    }

    private volatile State state = State.WAITING;
    private long generation;
    private Viewport viewport;

    State state() {
        return state;
    }

    synchronized Availability ready() {
        if (state != State.WAITING || viewport == null) {
            return null;
        }
        generation++;
        state = State.AVAILABLE;
        OverlayAvailabilityReason reason =
                generation == 1 ? OverlayAvailabilityReason.INITIALIZED : OverlayAvailabilityReason.RECREATED;
        return new Availability(true, reason, generation);
    }

    synchronized Availability unavailable(State next, OverlayAvailabilityReason reason) {
        if (state == State.CLOSED || state == next) {
            return null;
        }
        boolean wasAvailable = state == State.AVAILABLE;
        state = next;
        viewport = null;
        return wasAvailable ? new Availability(false, reason, generation) : null;
    }

    static boolean hasDrawableSize(int framebufferWidth, int framebufferHeight, int logicalWidth, int logicalHeight) {
        return framebufferWidth > 0 && framebufferHeight > 0 && logicalWidth > 0 && logicalHeight > 0;
    }

    Viewport applyViewport(
            WidgetManager manager, int framebufferWidth, int framebufferHeight, int logicalWidth, int logicalHeight
    ) {
        if (!hasDrawableSize(framebufferWidth, framebufferHeight, logicalWidth, logicalHeight)
                || matchesViewport(framebufferWidth, framebufferHeight, logicalWidth, logicalHeight)) {
            return null;
        }
        State previous = state;
        Viewport previousViewport = viewport;
        Viewport next = new Viewport(framebufferWidth, framebufferHeight, logicalWidth, logicalHeight);
        manager.resize(next);
        // A widget's context callback can retire the display before resize returns.
        if (state != previous || viewport != previousViewport) {
            return null;
        }
        viewport = next;
        return state == State.AVAILABLE ? next : null;
    }

    private boolean matchesViewport(int framebufferWidth, int framebufferHeight, int logicalWidth, int logicalHeight) {
        return viewport != null
                && viewport.framebufferWidth() == framebufferWidth
                && viewport.framebufferHeight() == framebufferHeight
                && viewport.logicalWidth() == logicalWidth
                && viewport.logicalHeight() == logicalHeight;
    }

    void publishResize(Viewport applied) {
        if (applied != null && state == State.AVAILABLE && viewport == applied) {
            EventManager.publish(AvrixEvents.OVERLAY_RESIZED, generation, applied);
        }
    }

    static void publishAvailability(Availability change) {
        if (change != null) {
            EventManager.publish(AvrixEvents.OVERLAY_AVAILABILITY_CHANGED,
                    change.available(), change.reason(), change.generation());
        }
    }

    record Availability(boolean available, OverlayAvailabilityReason reason, long generation) {
    }
}
