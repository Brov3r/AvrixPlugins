package io.github.brov3r.bettermap.map;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;
import com.lixui.render.RenderManager;
import com.lixui.text.Font;

import java.util.List;

/**
 * Draws the passive route guidance overlay on top of the minimap and closed map modes.
 * <p>
 * The HUD never registers hit targets and never handles input. It is invoked only by the map
 * widget when the map is in mini mode or closed; full-screen map mode does not call it.
 */
final class MapHud {
    private static final Color GUIDE = Color.hex("#2DD4BF");
    private static final Color OUTLINE = Color.hex("#081118");
    private static final Color PANEL = Color.hex("#0B131B").withAlpha(0.92f);
    private static final Color BORDER = Color.hex("#243646");
    private static final Color TEXT = Color.hex("#F1F6FA");

    /**
     * Prevents instantiation of the HUD utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private MapHud() {
        throw new UnsupportedOperationException("MapHud is a utility class and cannot be instantiated.");
    }

    /**
     * Draws the guide marker, edge pointer and compact distance label for the current target.
     * <p>
     * In live mode nothing is drawn when the projection is {@code null}. In preview mode the
     * supplied projection is ignored and an isometric transform centred on the widget bounds is
     * used with world X mapped to {@code (64, 32)} and world Y mapped to {@code (-64, 32)}.
     *
     * @param renderer   renderer used to emit shapes and text for the current frame
     * @param font       font used for the distance label, or {@code null} for fallback metrics
     * @param bounds     drawable widget rectangle in absolute logical coordinates
     * @param session    map session providing the player, guidance and remaining route length
     * @param projection live world-to-screen snapshot, or {@code null} before the camera is ready
     * @param guide      optional explicit guide target; when {@code null} the session guidance is used
     * @param preview    {@code true} to draw with the synthetic preview projection
     */
    static void draw(RenderManager renderer, Font font, Rect bounds, MapSession session,
            HudProjection projection, MapScene.Point guide, boolean preview) {
        if (renderer == null || bounds == null || session == null) {
            return;
        }
        if (!preview && projection == null) {
            return;
        }
        if (!validBounds(bounds)) {
            return;
        }
        MapScene.Point player = session.player();
        HudProjection active = preview ? previewProjection(bounds, player) : projection;
        if (active == null || !active.isUsable()) {
            return;
        }
        MapScene.Point target = guide != null ? guide : session.guidance();
        if (!finitePoint(target)) {
            return;
        }
        HudProjection.Geometry.ScreenPoint targetScreen = HudProjection.Geometry.project(
                active.anchorX(), active.anchorY(), active.originX(), active.originY(),
                active.stepXX(), active.stepXY(), active.stepYX(), active.stepYY(),
                target.x(), target.y());
        if (targetScreen == null) {
            return;
        }
        float left = Math.max(active.viewportLeft(), bounds.x());
        float top = Math.max(active.viewportTop(), bounds.y());
        float right = Math.min(active.viewportLeft() + active.viewportWidth(), bounds.right());
        float bottom = Math.min(active.viewportTop() + active.viewportHeight(), bounds.bottom());
        float width = right - left;
        float height = bottom - top;
        if (!(width > 0.0f) || !(height > 0.0f)) {
            return;
        }
        double meters = distanceMeters(session, player, target, guide);
        String text = HudProjection.Geometry.formatDistance(meters);
        float margin = Math.min(HudProjection.Geometry.EDGE_MARGIN, Math.min(width, height) * 0.25f);
        float maxTextWidth = width - 2.0f * margin - 2.0f * HudProjection.Geometry.LABEL_PADDING;
        if (!Float.isFinite(maxTextWidth) || maxTextWidth <= 0.0f) {
            text = "";
        } else {
            text = fit(font, text, maxTextWidth);
        }
        float lineHeight = lineHeight(font);
        float labelWidth = text.isEmpty() ? 0.0f : textWidth(font, text) + 2.0f * HudProjection.Geometry.LABEL_PADDING;
        float labelHeight = text.isEmpty() ? 0.0f : lineHeight + 2.0f * HudProjection.Geometry.LABEL_PADDING;
        HudProjection.Geometry.Placement placement = HudProjection.Geometry.place(left, top, width, height,
                active.originX(), active.originY(), targetScreen.x(), targetScreen.y(),
                labelWidth, labelHeight);
        if (placement == null) {
            return;
        }
        if (placement.onScreen()) {
            drawMarker(renderer, placement);
        } else {
            drawPointer(renderer, placement);
        }
        if (!text.isEmpty()) {
            drawLabel(renderer, font, placement, text, labelWidth, labelHeight);
        }
    }

    private static HudProjection previewProjection(Rect bounds, MapScene.Point player) {
        if (!finitePoint(player)) {
            return null;
        }
        float left = bounds.x();
        float top = bounds.y();
        float width = bounds.width();
        float height = bounds.height();
        if (!Float.isFinite(left) || !Float.isFinite(top)
                || !(width > 0.0f) || !(height > 0.0f)) {
            return null;
        }
        float originX = left + width * 0.5f;
        float originY = top + height * 0.5f;
        int screenWidth = Math.max(1, (int) Math.ceil(Math.max(0.0f, left + width)));
        int screenHeight = Math.max(1, (int) Math.ceil(Math.max(0.0f, top + height)));
        return new HudProjection(
                (float) player.x(), (float) player.y(), originX, originY,
                HudProjection.Geometry.ISO_STEP_XX, HudProjection.Geometry.ISO_STEP_XY,
                HudProjection.Geometry.ISO_STEP_YX, HudProjection.Geometry.ISO_STEP_YY,
                left, top, width, height, screenWidth, screenHeight);
    }

    private static double distanceMeters(MapSession session, MapScene.Point player,
            MapScene.Point target, MapScene.Point guide) {
        if (guide == null) {
            double remaining = session.remaining();
            if (Double.isFinite(remaining) && remaining >= 0.0) {
                return remaining;
            }
        }
        if (!finitePoint(player)) {
            return 0.0;
        }
        double distance = Math.hypot(target.x() - player.x(), target.y() - player.y());
        return Double.isFinite(distance) ? distance : 0.0;
    }

    private static void drawMarker(RenderManager renderer, HudProjection.Geometry.Placement placement) {
        Point center = new Point(placement.targetX(), placement.targetY());
        renderer.strokeCircle(center, HudProjection.Geometry.MARKER_RADIUS, 4.0f, Paint.solid(OUTLINE));
        renderer.strokeCircle(center, HudProjection.Geometry.MARKER_RADIUS, 2.0f, Paint.solid(GUIDE));
        renderer.fillCircle(center, 2.4f, Paint.solid(OUTLINE));
        renderer.fillCircle(center, 1.6f, Paint.solid(GUIDE));
    }

    private static void drawPointer(RenderManager renderer, HudProjection.Geometry.Placement placement) {
        float dirX = placement.dirX();
        float dirY = placement.dirY();
        float arrowX = placement.arrowX();
        float arrowY = placement.arrowY();
        float baseX = arrowX - dirX * placement.arrowLength();
        float baseY = arrowY - dirY * placement.arrowLength();
        float perpX = -dirY * placement.arrowHalfWidth();
        float perpY = dirX * placement.arrowHalfWidth();
        List<Point> triangle = List.of(
                new Point(arrowX, arrowY),
                new Point(baseX + perpX, baseY + perpY),
                new Point(baseX - perpX, baseY - perpY));
        renderer.fillPolygon(triangle, Paint.solid(GUIDE));
        renderer.strokePolygon(triangle, 2.0f, Paint.solid(OUTLINE));
    }

    private static void drawLabel(RenderManager renderer, Font font, HudProjection.Geometry.Placement placement,
            String text, float width, float height) {
        Rect rect = new Rect(placement.labelX(), placement.labelY(), width, height);
        renderer.roundedRect(rect, 4.0f, PANEL);
        renderer.strokeRoundedRect(rect, 4.0f, 1.0f, Paint.solid(BORDER));
        if (font == null || text.isEmpty()) {
            return;
        }
        float textX = rect.x() + HudProjection.Geometry.LABEL_PADDING;
        float textY = rect.y() + (height - lineHeight(font)) * 0.5f;
        renderer.text(font, text, textX, textY, TEXT);
    }

    private static boolean validBounds(Rect bounds) {
        return Float.isFinite(bounds.x()) && Float.isFinite(bounds.y())
                && Float.isFinite(bounds.width()) && Float.isFinite(bounds.height())
                && bounds.width() > 0.0f && bounds.height() > 0.0f;
    }

    private static boolean finitePoint(MapScene.Point point) {
        return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y());
    }

    private static float textWidth(Font font, String text) {
        if (text == null || text.isEmpty()) {
            return 0.0f;
        }
        if (font == null) {
            return text.length() * 6.5f;
        }
        return font.measure(text).width();
    }

    private static float lineHeight(Font font) {
        return font == null ? 14.0f : font.lineHeight();
    }

    private static String fit(Font font, String text, float maxWidth) {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0.0f || textWidth(font, text) <= maxWidth) {
            return text;
        }
        String suffix = "...";
        if (textWidth(font, suffix) >= maxWidth) {
            return "";
        }
        for (int end = text.length() - 1; end > 0; end--) {
            String candidate = text.substring(0, end) + suffix;
            if (textWidth(font, candidate) <= maxWidth) {
                return candidate;
            }
        }
        return suffix;
    }
}
