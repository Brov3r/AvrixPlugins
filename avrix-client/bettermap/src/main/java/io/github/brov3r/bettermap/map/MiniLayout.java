package io.github.brov3r.bettermap.map;

/**
 * Pure minimap layout model for position, size, shape and live camera follow preferences.
 */
final class MiniLayout {
    private static final float MARGIN = 24f;
    private static final float BOTTOM_RESERVE = 58f;
    private static final float AUTO_SIZE_FRACTION = 0.4f;
    private static final float AUTO_MIN_SIZE = 190f;
    private static final float AUTO_MAX_SIZE = 360f;
    private static final double DEFAULT_SCALE = 0.62;
    private static final double MAX_AUTO_SPEED_KPH = 120.0;
    private static final double AUTO_ZOOM_SPEED_RANGE = 0.45;
    private static final double TURN_OFFSET = Math.PI / 2.0;

    private final boolean preview;
    private double x;
    private double y;
    private float size;
    private boolean round;
    private boolean follow;
    private boolean rotate;
    private boolean autoZoom;
    private double scale;
    private double angle;
    private float lastResolvedSize;

    static MapScene.Person smooth(MapScene.Person from, MapScene.Person to, double seconds) {
        if (from == null || from.equals(to) || !Double.isFinite(seconds) || seconds >= 0.25) {
            return to;
        }
        double dx = to.point().x() - from.point().x();
        double dy = to.point().y() - from.point().y();
        if (dx * dx + dy * dy > 45 * 45) {
            return to;
        }
        double amount = -Math.expm1(-24 * Math.max(seconds, 0));
        double turn = to.heading() - from.heading();
        turn = Math.atan2(Math.sin(turn), Math.cos(turn));
        if (Math.abs(dx) + Math.abs(dy) + Math.abs(turn) + Math.abs(to.speedKph() - from.speedKph()) < 0.0001) {
            return to;
        }
        MapScene.Point point = new MapScene.Point(from.point().x() + dx * amount, from.point().y() + dy * amount);
        return new MapScene.Person(to.name(), point, from.heading() + turn * amount, true,
                from.speedKph() + (to.speedKph() - from.speedKph()) * amount);
    }

    /**
     * Creates a layout with default minimap preferences for the requested mode.
     *
     * @param preview true to anchor the initial position at the top right, false for the bottom right
     */
    MiniLayout(boolean preview) {
        this.preview = preview;
        reset();
    }

    /**
     * Returns the current pixel bounds of the minimap for the supplied viewport size.
     *
     * @param width viewport width in pixels
     * @param height viewport height in pixels
     * @return pixel bounds that stay inside the available area
     */
    Box bounds(float width, float height) {
        Frame frame = frame(width, height);
        float resolved = resolveSize(frame, width, height);
        lastResolvedSize = resolved;
        return box(frame, resolved);
    }

    /**
     * Moves the minimap to the requested top-left position, clamped to the available area.
     *
     * @param left requested left edge in pixels
     * @param top requested top edge in pixels
     * @param width viewport width in pixels
     * @param height viewport height in pixels
     */
    void move(float left, float top, float width, float height) {
        if (!Float.isFinite(left) || !Float.isFinite(top)) {
            return;
        }
        Frame frame = frame(width, height);
        float resolved = resolveSize(frame, width, height);
        float travelX = Math.max(0f, frame.availableWidth() - resolved);
        float travelY = Math.max(0f, frame.availableHeight() - resolved);
        if (travelX > 0f) {
            x = clamp01((left - frame.margin()) / (double) travelX);
        }
        if (travelY > 0f) {
            y = clamp01((top - frame.margin()) / (double) travelY);
        }
        lastResolvedSize = resolved;
    }

    /**
     * Resizes the minimap while keeping its top-left corner stable and clamping it to the viewport.
     *
     * @param desiredSize requested edge length in pixels, or zero for automatic sizing
     * @param width viewport width in pixels
     * @param height viewport height in pixels
     */
    void resize(float desiredSize, float width, float height) {
        if (!Float.isFinite(desiredSize)) {
            return;
        }
        Frame frame = frame(width, height);
        float currentSize = resolveSize(frame, width, height);
        Box current = box(frame, currentSize);
        float requested = Math.max(0f, desiredSize);
        float storedSize;
        float nextSize;
        if (requested == 0f) {
            storedSize = 0f;
            nextSize = Math.min(autoSize(width, height), frame.maxSize());
        } else {
            nextSize = Math.min(requested, frame.maxSize());
            storedSize = nextSize;
        }
        float travelX = Math.max(0f, frame.availableWidth() - nextSize);
        float travelY = Math.max(0f, frame.availableHeight() - nextSize);
        if (travelX > 0f) {
            x = clamp01((current.x() - frame.margin()) / (double) travelX);
        }
        if (travelY > 0f) {
            y = clamp01((current.y() - frame.margin()) / (double) travelY);
        }
        size = storedSize;
        lastResolvedSize = nextSize;
    }

    /**
     * Resets position, size, shape, tracking flags and manual camera values to their defaults.
     */
    void reset() {
        x = 1.0;
        y = preview ? 0.0 : 1.0;
        size = 0f;
        round = true;
        follow = true;
        rotate = false;
        autoZoom = false;
        scale = DEFAULT_SCALE;
        angle = 0.0;
        lastResolvedSize = 0f;
    }

    /**
     * Returns an immutable snapshot of the current layout preferences.
     *
     * @return current layout state
     */
    State state() {
        return new State(x, y, size, round, follow, rotate, autoZoom, scale, angle);
    }

    /**
     * Restores a previously captured layout state.
     *
     * @param restored state snapshot to apply
     * @throws IllegalArgumentException if the state is null, contains non-finite values,
     *         or has a negative size or non-positive scale
     */
    void restore(State restored) {
        if (restored == null) {
            throw new IllegalArgumentException("State must not be null");
        }
        requireFinite(restored.x(), "x");
        requireFinite(restored.y(), "y");
        requireFinite(restored.size(), "size");
        requireFinite(restored.scale(), "scale");
        requireFinite(restored.angle(), "angle");
        if (restored.size() < 0f) {
            throw new IllegalArgumentException("Size must not be negative: " + restored.size());
        }
        if (restored.scale() <= 0.0) {
            throw new IllegalArgumentException("Scale must be positive: " + restored.scale());
        }
        x = clamp01(restored.x());
        y = clamp01(restored.y());
        size = restored.size();
        round = restored.round();
        follow = restored.follow();
        rotate = restored.rotate();
        autoZoom = restored.autoZoom();
        scale = restored.scale();
        angle = restored.angle();
        lastResolvedSize = 0f;
    }

    /**
     * Toggles between circular and square minimap masking.
     */
    void toggleRound() {
        round = !round;
    }

    /**
     * Toggles camera following of the player position.
     */
    void toggleFollow() {
        follow = !follow;
    }

    /**
     * Keeps a manually panned view in place until the player enables follow again.
     *
     * @param camera minimap camera to pan
     * @param dx horizontal pointer movement in pixels
     * @param dy vertical pointer movement in pixels
     */
    void pan(MapCamera camera, double dx, double dy) {
        if (dx != 0.0 || dy != 0.0) {
            camera.pan(dx, dy);
            follow = false;
        }
    }

    /**
     * Toggles heading-up camera rotation.
     */
    void toggleRotate() {
        rotate = !rotate;
    }

    /**
     * Toggles speed-based automatic zoom.
     */
    void toggleAutoZoom() {
        autoZoom = !autoZoom;
    }

    /**
     * Sets the manual camera scale and disables automatic zoom.
     *
     * @param manualScale finite positive scale in pixels per world unit
     * @throws IllegalArgumentException if the scale is not finite and positive
     */
    void manualZoom(double manualScale) {
        if (!Double.isFinite(manualScale) || manualScale <= 0.0) {
            throw new IllegalArgumentException("Scale must be finite and positive: " + manualScale);
        }
        scale = manualScale;
        autoZoom = false;
    }

    /**
     * Sets the manual camera rotation angle and disables heading-up rotation.
     *
     * @param manualAngle finite rotation angle in radians
     * @throws IllegalArgumentException if the angle is not finite
     */
    void manualRotation(double manualAngle) {
        if (!Double.isFinite(manualAngle)) {
            throw new IllegalArgumentException("Angle must be finite: " + manualAngle);
        }
        angle = manualAngle;
        rotate = false;
    }

    /**
     * Applies follow, heading-up rotation and zoom preferences to the supplied camera.
     *
     * @param camera camera to update
     * @param point player map position used for following, or null to skip following
     * @param heading player heading in radians from east
     * @param speedKph player speed in kilometers per hour, treated by absolute value
     * @param dragging true while the user is panning the minimap, which suspends recentering
     * @throws IllegalArgumentException if the camera is null
     */
    void apply(MapCamera camera, MapScene.Point point, double heading, double speedKph, boolean dragging) {
        if (camera == null) {
            throw new IllegalArgumentException("Camera must not be null");
        }
        if (follow && !dragging && point != null
                && Double.isFinite(point.x()) && Double.isFinite(point.y())) {
            camera.center(point.x(), point.y());
        }
        if (rotate && Double.isFinite(heading)) {
            camera.setAngle(-TURN_OFFSET - heading);
        } else {
            camera.setAngle(angle);
        }
        if (autoZoom && Double.isFinite(speedKph)) {
            camera.setScale(autoZoomScale(zoomSize(), Math.abs(speedKph)));
        } else {
            camera.setScale(scale);
        }
    }

    private static Frame frame(float width, float height) {
        float safeWidth = sanitizeDimension(width);
        float safeHeight = sanitizeDimension(height);
        float maxHeight = Math.max(0f, safeHeight - BOTTOM_RESERVE);
        float fitBase = Math.min(safeWidth, maxHeight);
        float margin = Math.min(MARGIN, fitBase / 4f);
        float availableWidth = Math.max(0f, safeWidth - 2f * margin);
        float availableHeight = Math.max(0f, maxHeight - 2f * margin);
        float maxSize = Math.min(availableWidth, availableHeight);
        return new Frame(margin, availableWidth, availableHeight, maxSize);
    }

    private Box box(Frame frame, float resolvedSize) {
        float travelX = Math.max(0f, frame.availableWidth() - resolvedSize);
        float travelY = Math.max(0f, frame.availableHeight() - resolvedSize);
        float left = frame.margin() + (float) x * travelX;
        float top = frame.margin() + (float) y * travelY;
        return new Box(left, top, resolvedSize);
    }

    private float resolveSize(Frame frame, float width, float height) {
        float desired = size <= 0f ? autoSize(width, height) : size;
        return Math.max(0f, Math.min(desired, frame.maxSize()));
    }

    private static float autoSize(float width, float height) {
        float smaller = Math.min(sanitizeDimension(width), sanitizeDimension(height));
        float desired = smaller * AUTO_SIZE_FRACTION;
        return Math.max(AUTO_MIN_SIZE, Math.min(AUTO_MAX_SIZE, desired));
    }

    private float zoomSize() {
        if (lastResolvedSize > 0f) {
            return lastResolvedSize;
        }
        if (size > 0f) {
            return size;
        }
        return AUTO_MAX_SIZE;
    }

    private static double autoZoomScale(float minimapSize, double speedKph) {
        double speed = Math.min(speedKph, MAX_AUTO_SPEED_KPH) / MAX_AUTO_SPEED_KPH;
        double eased = speed * speed * (3.0 - 2.0 * speed);
        double base = DEFAULT_SCALE * (minimapSize / AUTO_MAX_SIZE);
        return base * (1.0 - AUTO_ZOOM_SPEED_RANGE * eased);
    }

    private static float sanitizeDimension(float value) {
        if (!Float.isFinite(value) || value <= 0f) {
            return 0f;
        }
        return value;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }

    /**
     * Pixel bounds of the minimap in viewport coordinates.
     *
     * @param x left edge in pixels
     * @param y top edge in pixels
     * @param size edge length in pixels
     */
    record Box(float x, float y, float size) {
        boolean acceptsPointer(float px, float py, boolean circular, boolean controlsVisible) {
            if (!(size > 0f && px >= x && px < x + size && py >= y && py < y + size)) {
                return false;
            }
            // Once revealed, the corner handles must be reachable across the circular cutout.
            if (!circular || controlsVisible) {
                return true;
            }
            double radius = size / 2.0;
            double dx = px - x - radius;
            double dy = py - y - radius;
            return dx * dx + dy * dy <= radius * radius;
        }

        Toolbar toolbar(float viewportWidth) {
            float width = Math.min(212f, Math.min(viewportWidth - 8f, Math.max(152f, size)));
            float left = Math.max(4f, Math.min(x + (size - width) / 2f, viewportWidth - width - 4f));
            return new Toolbar(left, y + size, width);
        }
    }

    /**
     * The toolbar stays reachable across the gap below the minimap.
     *
     * @param x left edge of the toolbar
     * @param top bottom edge of the map
     * @param width total toolbar width including padding
     */
    record Toolbar(float x, float top, float width) {
        float y() {
            return top + 5f;
        }

        float step() {
            return (width - 8f) / 6f;
        }

        float bottom() {
            return y() + step() + 8f;
        }

        boolean contains(float px, float py) {
            return px >= x && px < x + width && py >= top && py < bottom();
        }
    }

    /**
     * Immutable snapshot of minimap layout preferences.
     *
     * @param x normalized horizontal position between 0 and 1 across the available area
     * @param y normalized vertical position between 0 and 1 across the available area
     * @param size explicit pixel size, or zero for automatic sizing
     * @param round true when the minimap is clipped to a circle
     * @param follow true when the camera follows the player
     * @param rotate true when heading-up rotation is enabled
     * @param autoZoom true when speed-based automatic zoom is enabled
     * @param scale manual camera scale in pixels per world unit
     * @param angle manual camera rotation angle in radians
     */
    record State(double x, double y, float size, boolean round, boolean follow, boolean rotate,
            boolean autoZoom, double scale, double angle) {
    }

    /**
     * Resolved layout frame for a single viewport size.
     *
     * @param margin effective margin inside the viewport
     * @param availableWidth usable width for placing the minimap
     * @param availableHeight usable height excluding the bottom reserve
     * @param maxSize largest minimap edge that fits inside the available area
     */
    private record Frame(float margin, float availableWidth, float availableHeight, float maxSize) {
    }
}
