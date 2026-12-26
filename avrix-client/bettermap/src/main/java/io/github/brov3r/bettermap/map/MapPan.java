package io.github.brov3r.bettermap.map;

/**
 * Buffers semantic screen-space pan input and applies it smoothly over render frames.
 */
final class MapPan {
    private static final double KEEP_TIME_SECONDS = 0.014;
    private static final double MAX_REMAINDER_PIXELS = 6.0;
    private static final double MIN_REMAINDER_PIXELS = 0.1;

    private boolean dragged;
    private double pendingX;
    private double pendingY;

    /**
     * Creates an idle pan smoother with no pending offset.
     */
    MapPan() {
    }

    /**
     * Adds a screen-space pan delta in pixels to the pending offset.
     *
     * @param dx horizontal pointer delta in pixels
     * @param dy vertical pointer delta in pixels
     */
    void add(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) {
            return;
        }
        dragged |= dx != 0.0 || dy != 0.0;
        pendingX += dx;
        pendingY += dy;
    }

    /**
     * Advances the pending pan by one render frame, applying most of it immediately and retaining a short tail.
     *
     * @param camera camera to pan
     * @param deltaSeconds elapsed frame time in seconds; zero or invalid values finish the pending pan
     */
    void advance(MapCamera camera, double deltaSeconds) {
        if (!hasPending()) {
            return;
        }
        if (!Double.isFinite(deltaSeconds) || deltaSeconds <= 0.0) {
            finish(camera);
            return;
        }
        double keep = Math.exp(-deltaSeconds / KEEP_TIME_SECONDS);
        double remainX = pendingX * keep;
        double remainY = pendingY * keep;
        double length = Math.hypot(remainX, remainY);
        if (length < MIN_REMAINDER_PIXELS) {
            finish(camera);
            return;
        }
        if (length > MAX_REMAINDER_PIXELS) {
            double scale = MAX_REMAINDER_PIXELS / length;
            remainX *= scale;
            remainY *= scale;
        }
        double moveX = pendingX - remainX;
        double moveY = pendingY - remainY;
        pendingX = remainX;
        pendingY = remainY;
        if (moveX != 0.0 || moveY != 0.0) {
            camera.pan(moveX, moveY);
        }
    }

    /**
     * Applies the remaining pending pan offset exactly and clears it.
     *
     * @param camera camera to pan
     */
    void finish(MapCamera camera) {
        double moveX = pendingX;
        double moveY = pendingY;
        pendingX = 0.0;
        pendingY = 0.0;
        if (moveX != 0.0 || moveY != 0.0) {
            camera.pan(moveX, moveY);
        }
    }

    /**
     * Discards the pending pan and clears the drag state for the next press.
     */
    void reset() {
        dragged = false;
        pendingX = 0.0;
        pendingY = 0.0;
    }

    // A drag can finish smoothing or return to its origin before the UI dispatches the click.
    boolean dragged() {
        return dragged;
    }

    /**
     * Reports whether a non-zero pending pan offset remains.
     *
     * @return true when pending pan input still has to be applied
     */
    boolean hasPending() {
        return pendingX != 0.0 || pendingY != 0.0;
    }
}
