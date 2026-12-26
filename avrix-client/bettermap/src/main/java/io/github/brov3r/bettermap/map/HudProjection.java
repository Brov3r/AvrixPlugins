package io.github.brov3r.bettermap.map;

import com.avrix.api.utils.ClientScreenUtils;
import zombie.characters.IsoPlayer;

import java.util.Locale;

/**
 * Immutable snapshot of the local player world-to-screen transform and viewport geometry.
 * <p>
 * The projection is captured on the game thread for player index {@code 0}. The transform maps
 * horizontal world coordinates at the player's height to screen pixels using the projected
 * position of the player as the origin and the screen deltas of one world unit along the
 * positive X and Y axes as basis vectors.
 *
 * @param anchorX world X coordinate of the captured player position
 * @param anchorY world Y coordinate of the captured player position
 * @param originX screen X coordinate of the captured player position
 * @param originY screen Y coordinate of the captured player position
 * @param stepXX screen X change for a positive world X unit
 * @param stepXY screen Y change for a positive world X unit
 * @param stepYX screen X change for a positive world Y unit
 * @param stepYY screen Y change for a positive world Y unit
 * @param viewportLeft left edge of the player viewport in screen pixels
 * @param viewportTop top edge of the player viewport in screen pixels
 * @param viewportWidth width of the player viewport in screen pixels
 * @param viewportHeight height of the player viewport in screen pixels
 * @param screenWidth width of the game window in screen pixels
 * @param screenHeight height of the game window in screen pixels
 */
record HudProjection(
        float anchorX,
        float anchorY,
        float originX,
        float originY,
        float stepXX,
        float stepXY,
        float stepYX,
        float stepYY,
        float viewportLeft,
        float viewportTop,
        float viewportWidth,
        float viewportHeight,
        float screenWidth,
        float screenHeight) {

    /**
     * Captures the current world-to-screen projection for player {@code 0} on the game thread.
     *
     * @param player local player whose position anchors the projection
     * @return immutable projection snapshot, or {@code null} when the player or camera is not ready
     */
    static HudProjection capture(IsoPlayer player) {
        if (player == null) {
            return null;
        }
        float anchorX = player.getX();
        float anchorY = player.getY();
        float anchorZ = player.getZ();
        if (!Float.isFinite(anchorX) || !Float.isFinite(anchorY) || !Float.isFinite(anchorZ)) {
            return null;
        }
        try {
            int screenWidth = ClientScreenUtils.getScreenWidth();
            int screenHeight = ClientScreenUtils.getScreenHeight();
            int viewportLeft = ClientScreenUtils.getViewportLeft(0);
            int viewportTop = ClientScreenUtils.getViewportTop(0);
            int viewportWidth = ClientScreenUtils.getViewportWidth(0);
            int viewportHeight = ClientScreenUtils.getViewportHeight(0);
            if (screenWidth <= 0 || screenHeight <= 0
                    || viewportWidth <= 0 || viewportHeight <= 0) {
                return null;
            }
            ClientScreenUtils.ScreenPoint center =
                    ClientScreenUtils.worldToScreen(anchorX, anchorY, anchorZ, 0);
            ClientScreenUtils.ScreenPoint plusX =
                    ClientScreenUtils.worldToScreen(anchorX + 1.0f, anchorY, anchorZ, 0);
            ClientScreenUtils.ScreenPoint plusY =
                    ClientScreenUtils.worldToScreen(anchorX, anchorY + 1.0f, anchorZ, 0);
            if (!finite(center.x(), center.y())
                    || !finite(plusX.x(), plusX.y())
                    || !finite(plusY.x(), plusY.y())) {
                return null;
            }
            float stepXX = plusX.x() - center.x();
            float stepXY = plusX.y() - center.y();
            float stepYX = plusY.x() - center.x();
            float stepYY = plusY.y() - center.y();
            HudProjection projection = new HudProjection(
                    anchorX, anchorY, center.x(), center.y(),
                    stepXX, stepXY, stepYX, stepYY,
                    viewportLeft, viewportTop, viewportWidth, viewportHeight,
                    screenWidth, screenHeight);
            return projection.isUsable() ? projection : null;
        } catch (IllegalStateException exception) {
            // The local camera becomes available only after the viewport is fully initialised.
            return null;
        }
    }

    /**
     * Reports whether this snapshot contains finite geometry and positive viewport dimensions.
     *
     * @return {@code true} when the projection can be used for drawing
     */
    boolean isUsable() {
        return Float.isFinite(anchorX) && Float.isFinite(anchorY)
                && Float.isFinite(originX) && Float.isFinite(originY)
                && Float.isFinite(stepXX) && Float.isFinite(stepXY)
                && Float.isFinite(stepYX) && Float.isFinite(stepYY)
                && Float.isFinite(viewportLeft) && Float.isFinite(viewportTop)
                && Float.isFinite(viewportWidth) && Float.isFinite(viewportHeight)
                && viewportWidth > 0.0f && viewportHeight > 0.0f
                && Float.isFinite(screenWidth) && Float.isFinite(screenHeight)
                && screenWidth > 0 && screenHeight > 0;
    }

    /**
     * Converts the camera, its basis and the player viewport to the overlay's logical coordinates.
     *
     * @param left widget origin along the horizontal axis
     * @param top widget origin along the vertical axis
     * @param width logical width of the full overlay
     * @param height logical height of the full overlay
     * @return transformed projection, or null while the screen or widget has no usable size
     */
    HudProjection inOverlay(float left, float top, float width, float height) {
        if (!isUsable() || !(width > 0f && height > 0f)
                || !finite(left, top) || !finite(width, height)) {
            return null;
        }
        if (left == 0f && top == 0f && width == screenWidth && height == screenHeight) {
            return this;
        }
        float sx = width / screenWidth;
        float sy = height / screenHeight;
        return new HudProjection(anchorX, anchorY, left + originX * sx, top + originY * sy,
                stepXX * sx, stepXY * sy, stepYX * sx, stepYY * sy,
                left + viewportLeft * sx, top + viewportTop * sy, viewportWidth * sx, viewportHeight * sy,
                width, height);
    }

    private static boolean finite(float x, float y) {
        return Float.isFinite(x) && Float.isFinite(y);
    }

    /**
     * Pure screen-space geometry used to place the guidance overlay.
     * <p>
     * Every method in this class depends only on primitive values and nested value records so the
     * placement rules can be tested without game or renderer dependencies.
     */
    static final class Geometry {
        static final float EDGE_MARGIN = 10.0f;
        static final float LABEL_PADDING = 4.0f;
        static final float LABEL_GAP = 4.0f;
        static final float MARKER_RADIUS = 6.0f;
        static final float ARROW_LENGTH = 13.0f;
        static final float ARROW_HALF_RATIO = 0.55f;
        static final float ISO_STEP_XX = 64.0f;
        static final float ISO_STEP_XY = 32.0f;
        static final float ISO_STEP_YX = -64.0f;
        static final float ISO_STEP_YY = 32.0f;

        private static final double MIN_DIRECTION_LENGTH = 1.0e-9;
        private static final float MIN_COMPONENT = 1.0e-6f;

        /**
         * Prevents instantiation of the pure geometry utility.
         *
         * @throws UnsupportedOperationException always
         */
        private Geometry() {
            throw new UnsupportedOperationException("Geometry is a utility class and cannot be instantiated.");
        }

        /**
         * Projects a world position through the supplied affine screen transform.
         *
         * @param anchorX world X coordinate of the transform origin
         * @param anchorY world Y coordinate of the transform origin
         * @param originX screen X coordinate of the transform origin
         * @param originY screen Y coordinate of the transform origin
         * @param stepXX screen X delta for one positive world X unit
         * @param stepXY screen Y delta for one positive world X unit
         * @param stepYX screen X delta for one positive world Y unit
         * @param stepYY screen Y delta for one positive world Y unit
         * @param worldX  world X coordinate to project
         * @param worldY  world Y coordinate to project
         * @return projected screen point, or {@code null} when an input or result is not finite
         */
        static ScreenPoint project(float anchorX, float anchorY, float originX, float originY,
                float stepXX, float stepXY, float stepYX, float stepYY,
                double worldX, double worldY) {
            if (!Float.isFinite(anchorX) || !Float.isFinite(anchorY)
                    || !Float.isFinite(originX) || !Float.isFinite(originY)
                    || !Float.isFinite(stepXX) || !Float.isFinite(stepXY)
                    || !Float.isFinite(stepYX) || !Float.isFinite(stepYY)
                    || !Double.isFinite(worldX) || !Double.isFinite(worldY)) {
                return null;
            }
            double relX = worldX - anchorX;
            double relY = worldY - anchorY;
            double x = originX + relX * stepXX + relY * stepYX;
            double y = originY + relX * stepXY + relY * stepYY;
            float screenX = (float) x;
            float screenY = (float) y;
            if (!Float.isFinite(screenX) || !Float.isFinite(screenY)) {
                return null;
            }
            return new ScreenPoint(screenX, screenY);
        }

        /**
         * Computes the marker or edge-pointer placement and label box origin inside a viewport.
         *
         * @param left        viewport left edge in pixels
         * @param top         viewport top edge in pixels
         * @param width       viewport width in pixels
         * @param height      viewport height in pixels
         * @param originX     screen X coordinate of the player origin
         * @param originY     screen Y coordinate of the player origin
         * @param targetX     projected target screen X coordinate
         * @param targetY     projected target screen Y coordinate
         * @param labelWidth  measured label width in pixels
         * @param labelHeight measured label height in pixels
         * @return placement result, or {@code null} when the viewport or inputs are not usable
         */
        static Placement place(float left, float top, float width, float height,
                float originX, float originY, float targetX, float targetY,
                float labelWidth, float labelHeight) {
            if (!Float.isFinite(left) || !Float.isFinite(top)
                    || !Float.isFinite(width) || !Float.isFinite(height)
                    || !Float.isFinite(originX) || !Float.isFinite(originY)
                    || !Float.isFinite(targetX) || !Float.isFinite(targetY)
                    || !Float.isFinite(labelWidth) || !Float.isFinite(labelHeight)
                    || !(width > 0.0f) || !(height > 0.0f)
                    || labelWidth < 0.0f || labelHeight < 0.0f) {
                return null;
            }
            float right = left + width;
            float bottom = top + height;
            float minDimension = Math.min(width, height);
            float margin = Math.min(EDGE_MARGIN, minDimension * 0.25f);
            boolean onScreen = targetX >= left && targetX <= right
                    && targetY >= top && targetY <= bottom;
            float dx = targetX - originX;
            float dy = targetY - originY;
            double length = Math.hypot(dx, dy);
            if (!(length > MIN_DIRECTION_LENGTH) || !Double.isFinite(length)) {
                dx = targetX - (left + width * 0.5f);
                dy = targetY - (top + height * 0.5f);
                length = Math.hypot(dx, dy);
            }
            float dirX;
            float dirY;
            if (length > MIN_DIRECTION_LENGTH && Double.isFinite(length)) {
                dirX = (float) (dx / length);
                dirY = (float) (dy / length);
            } else {
                dirX = 0.0f;
                dirY = -1.0f;
            }
            if (onScreen) {
                float labelX = targetX - labelWidth * 0.5f;
                float labelY = targetY + MARKER_RADIUS + LABEL_GAP;
                if (labelY + labelHeight > bottom - margin) {
                    labelY = targetY - MARKER_RADIUS - LABEL_GAP - labelHeight;
                }
                labelX = clampBox(labelX, left + margin, right - margin, labelWidth);
                labelY = clampBox(labelY, top + margin, bottom - margin, labelHeight);
                return new Placement(true, targetX, targetY, targetX, targetY,
                        dirX, dirY, labelX, labelY, 0.0f, 0.0f);
            }
            float inset = Math.min(EDGE_MARGIN, minDimension * 0.25f);
            float arrowLength = Math.min(ARROW_LENGTH, Math.max(1.0f, minDimension * 0.2f));
            float arrowHalfWidth = arrowLength * ARROW_HALF_RATIO;
            float minX = left + inset;
            float maxX = right - inset;
            float minY = top + inset;
            float maxY = bottom - inset;
            float sourceX = clamp(originX, minX, maxX);
            float sourceY = clamp(originY, minY, maxY);
            float t = Float.POSITIVE_INFINITY;
            if (dirX > MIN_COMPONENT) {
                t = Math.min(t, (maxX - sourceX) / dirX);
            } else if (dirX < -MIN_COMPONENT) {
                t = Math.min(t, (minX - sourceX) / dirX);
            }
            if (dirY > MIN_COMPONENT) {
                t = Math.min(t, (maxY - sourceY) / dirY);
            } else if (dirY < -MIN_COMPONENT) {
                t = Math.min(t, (minY - sourceY) / dirY);
            }
            if (!Float.isFinite(t) || t < 0.0f) {
                t = 0.0f;
            }
            float arrowX = clamp(sourceX + dirX * t, minX, maxX);
            float arrowY = clamp(sourceY + dirY * t, minY, maxY);
            float support = 0.5f * (Math.abs(dirX) * labelWidth + Math.abs(dirY) * labelHeight);
            float centerOffset = arrowLength + LABEL_GAP + support;
            float labelCenterX = arrowX - dirX * centerOffset;
            float labelCenterY = arrowY - dirY * centerOffset;
            float labelX = clampBox(labelCenterX - labelWidth * 0.5f,
                    left + margin, right - margin, labelWidth);
            float labelY = clampBox(labelCenterY - labelHeight * 0.5f,
                    top + margin, bottom - margin, labelHeight);
            return new Placement(false, targetX, targetY, arrowX, arrowY, dirX, dirY,
                    labelX, labelY, arrowLength, arrowHalfWidth);
        }

        /**
         * Formats a distance in metres using metres below one kilometre and kilometres above it.
         *
         * @param meters distance in metres; negative or non-finite values are treated as zero
         * @return compact distance text such as {@code "320 m"} or {@code "1.5 km"}
         */
        static String formatDistance(double meters) {
            return formatDistance(meters, "m", "km");
        }

        static String formatDistance(double meters, String meterUnit, String kilometerUnit) {
            if (!Double.isFinite(meters) || meters < 0.0) {
                return "0 " + meterUnit;
            }
            long roundedMeters = Math.round(meters);
            if (roundedMeters < 1000L) {
                return roundedMeters + " " + meterUnit;
            }
            double kilometers = meters / 1000.0;
            if (kilometers < 10.0) {
                return String.format(Locale.ROOT, "%.1f %s", kilometers, kilometerUnit);
            }
            return String.format(Locale.ROOT, "%.0f %s", kilometers, kilometerUnit);
        }

        private static float clampBox(float value, float min, float max, float size) {
            float maxOrigin = max - size;
            if (maxOrigin < min) {
                return min;
            }
            return clamp(value, min, maxOrigin);
        }

        private static float clamp(float value, float min, float max) {
            if (max < min) {
                return min;
            }
            return Math.max(min, Math.min(max, value));
        }

        /**
         * Projected screen position in pixels.
         *
         * @param x horizontal screen coordinate
         * @param y vertical screen coordinate
         */
        record ScreenPoint(float x, float y) {
        }

        /**
         * Screen placement of the guide marker or edge pointer and its label box.
         *
         * @param onScreen      {@code true} when the target is inside the viewport and a marker is drawn
         * @param targetX       projected target screen X coordinate
         * @param targetY       projected target screen Y coordinate
         * @param arrowX        edge-pointer tip X coordinate; equals {@code targetX} when on screen
         * @param arrowY        edge-pointer tip Y coordinate; equals {@code targetY} when on screen
         * @param dirX          unit direction X from the player origin toward the target
         * @param dirY          unit direction Y from the player origin toward the target
         * @param labelX        label box left edge in pixels
         * @param labelY        label box top edge in pixels
         * @param arrowLength   edge-pointer length for the current viewport size
         * @param arrowHalfWidth edge-pointer half-width for the current viewport size
         */
        record Placement(boolean onScreen, float targetX, float targetY,
                float arrowX, float arrowY, float dirX, float dirY,
                float labelX, float labelY, float arrowLength, float arrowHalfWidth) {
        }
    }
}
