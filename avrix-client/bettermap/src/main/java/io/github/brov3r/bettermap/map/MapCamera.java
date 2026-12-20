package io.github.brov3r.bettermap.map;

/**
 * Converts between world coordinates and signed pixel offsets from the viewport center.
 *
 * <p>The viewport center is the local origin {@code (0, 0)}. World X points right, world Y points down,
 * and positive rotation angles turn clockwise. Scale is measured in pixels per world unit.</p>
 */
final class MapCamera {
    private static final double MIN_SCALE = 0.015625;
    private static final double MAX_SCALE = 16.0;
    private static final double TWO_PI = Math.PI * 2.0;

    private double x;
    private double y;
    private double scale;
    private double angle;
    private double cachedSin;
    private double cachedCos;

    /**
     * Creates a camera centered on the given world coordinates.
     *
     * @param x world X coordinate at the viewport center
     * @param y world Y coordinate at the viewport center
     * @param scale initial scale in pixels per world unit, clamped to the supported range
     * @throws IllegalArgumentException if a coordinate is not finite or the scale is not finite and positive
     */
    MapCamera(double x, double y, double scale) {
        requireFinite(x, "x");
        requireFinite(y, "y");
        validateScale(scale);
        this.x = x;
        this.y = y;
        this.scale = clampScale(scale);
        this.angle = 0.0;
        this.cachedSin = 0.0;
        this.cachedCos = 1.0;
    }

    /**
     * Returns the world X coordinate at the viewport center.
     *
     * @return world X coordinate at the viewport center
     */
    double x() {
        return x;
    }

    /**
     * Returns the world Y coordinate at the viewport center.
     *
     * @return world Y coordinate at the viewport center
     */
    double y() {
        return y;
    }

    /**
     * Returns the current scale in pixels per world unit.
     *
     * @return scale in pixels per world unit
     */
    double scale() {
        return scale;
    }

    /**
     * Returns the largest readable 1, 2 or 5 step fitting the map's 84 pixel scale bar.
     *
     * @return whole world meters represented by the scale bar
     */
    int scaleBarDistance() {
        double limit = 84.0 / scale;
        int base = (int) Math.pow(10.0, Math.floor(Math.log10(limit)));
        if (5 * base <= limit) {
            return 5 * base;
        }
        return 2 * base <= limit ? 2 * base : base;
    }

    /**
     * Returns the clockwise rotation angle normalized to the range {@code [-PI, PI]}.
     *
     * @return normalized rotation angle in radians
     */
    double angle() {
        return angle;
    }

    /**
     * Places the given world point at the viewport center.
     *
     * @param x world X coordinate for the viewport center
     * @param y world Y coordinate for the viewport center
     * @throws IllegalArgumentException if a coordinate is not finite
     */
    void center(double x, double y) {
        requireFinite(x, "x");
        requireFinite(y, "y");
        this.x = x;
        this.y = y;
    }

    /**
     * Sets the scale, clamping finite positive values to the supported range.
     *
     * @param scale scale in pixels per world unit
     * @throws IllegalArgumentException if the scale is not finite and positive
     */
    void setScale(double scale) {
        validateScale(scale);
        this.scale = clampScale(scale);
    }

    /**
     * Sets the clockwise rotation angle.
     *
     * @param radians rotation angle in radians, normalized to {@code [-PI, PI]}
     * @throws IllegalArgumentException if the angle is not finite
     */
    void setAngle(double radians) {
        requireFinite(radians, "radians");
        applyNormalizedAngle(normalizeAngle(radians));
    }

    /**
     * Returns the horizontal signed pixel offset from the viewport center for a world point.
     *
     * @param wx world X coordinate
     * @param wy world Y coordinate
     * @return horizontal pixel offset from the viewport center, positive to the right
     */
    double screenX(double wx, double wy) {
        double relX = wx - x;
        double relY = wy - y;
        return scale * (cachedCos * relX - cachedSin * relY);
    }

    /**
     * Returns the vertical signed pixel offset from the viewport center for a world point.
     *
     * @param wx world X coordinate
     * @param wy world Y coordinate
     * @return vertical pixel offset from the viewport center, positive downward
     */
    double screenY(double wx, double wy) {
        double relX = wx - x;
        double relY = wy - y;
        return scale * (cachedSin * relX + cachedCos * relY);
    }

    /**
     * Returns the world X coordinate corresponding to a signed pixel offset from the viewport center.
     *
     * @param dx horizontal pixel offset from the viewport center
     * @param dy vertical pixel offset from the viewport center
     * @return world X coordinate at the given screen offset
     */
    double worldX(double dx, double dy) {
        double unscaleX = dx / scale;
        double unscaleY = dy / scale;
        return x + cachedCos * unscaleX + cachedSin * unscaleY;
    }

    /**
     * Returns the world Y coordinate corresponding to a signed pixel offset from the viewport center.
     *
     * @param dx horizontal pixel offset from the viewport center
     * @param dy vertical pixel offset from the viewport center
     * @return world Y coordinate at the given screen offset
     */
    double worldY(double dx, double dy) {
        double unscaleX = dx / scale;
        double unscaleY = dy / scale;
        return y - cachedSin * unscaleX + cachedCos * unscaleY;
    }

    /**
     * Pans the camera for a grab drag in pixels so the content follows the pointer.
     *
     * @param dx horizontal pointer drag delta in pixels
     * @param dy vertical pointer drag delta in pixels
     * @throws IllegalArgumentException if a drag delta is not finite
     */
    void pan(double dx, double dy) {
        requireFinite(dx, "dx");
        requireFinite(dy, "dy");
        double inverseScale = 1.0 / scale;
        x -= (cachedCos * dx + cachedSin * dy) * inverseScale;
        y -= (-cachedSin * dx + cachedCos * dy) * inverseScale;
    }

    /**
     * Multiplies the scale around a cursor offset while keeping the world point under the cursor fixed.
     *
     * @param dx horizontal cursor pixel offset from the viewport center
     * @param dy vertical cursor pixel offset from the viewport center
     * @param factor positive scale multiplier
     * @throws IllegalArgumentException if an offset is not finite or the factor is not finite and positive
     */
    void zoomAt(double dx, double dy, double factor) {
        requireFinite(dx, "dx");
        requireFinite(dy, "dy");
        validateScale(factor);
        double newScale = clampScale(scale * factor);
        if (newScale == scale) {
            return;
        }
        double scaleDelta = 1.0 / scale - 1.0 / newScale;
        double rotatedX = cachedCos * dx + cachedSin * dy;
        double rotatedY = -cachedSin * dx + cachedCos * dy;
        x += rotatedX * scaleDelta;
        y += rotatedY * scaleDelta;
        scale = newScale;
    }

    /**
     * Rotates the camera around a cursor offset while keeping the world point under the cursor fixed.
     *
     * @param dx horizontal cursor pixel offset from the viewport center
     * @param dy vertical cursor pixel offset from the viewport center
     * @param radians clockwise rotation delta in radians
     * @throws IllegalArgumentException if an offset or the rotation delta is not finite
     */
    void rotateAt(double dx, double dy, double radians) {
        requireFinite(dx, "dx");
        requireFinite(dy, "dy");
        requireFinite(radians, "radians");
        double newAngle = normalizeAngle(angle + normalizeAngle(radians));
        if (newAngle == angle) {
            return;
        }
        double unscaleX = dx / scale;
        double unscaleY = dy / scale;
        double oldOffsetX = cachedCos * unscaleX + cachedSin * unscaleY;
        double oldOffsetY = -cachedSin * unscaleX + cachedCos * unscaleY;
        applyNormalizedAngle(newAngle);
        double newOffsetX = cachedCos * unscaleX + cachedSin * unscaleY;
        double newOffsetY = -cachedSin * unscaleX + cachedCos * unscaleY;
        x += oldOffsetX - newOffsetX;
        y += oldOffsetY - newOffsetY;
    }

    private void applyNormalizedAngle(double normalizedRadians) {
        angle = normalizedRadians;
        cachedSin = Math.sin(normalizedRadians);
        cachedCos = Math.cos(normalizedRadians);
    }

    private static double normalizeAngle(double radians) {
        double normalized = Math.IEEEremainder(radians, TWO_PI);
        return normalized == 0.0 ? 0.0 : normalized;
    }

    private static void validateScale(double scale) {
        if (!Double.isFinite(scale) || scale <= 0.0) {
            throw new IllegalArgumentException("Scale must be finite and positive: " + scale);
        }
    }

    private static double clampScale(double value) {
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, value));
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }
}
