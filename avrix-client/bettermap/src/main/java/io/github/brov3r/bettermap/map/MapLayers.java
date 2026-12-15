package io.github.brov3r.bettermap.map;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;
import com.lixui.render.RenderManager;
import com.lixui.text.Font;
import java.util.List;

/**
 * Draws dynamic map layers such as zones, rooms, vehicles, notes and pings.
 * <p>
 * World-space geometry is drawn in the current world transform before fog and route overlays.
 * Markers and labels are drawn afterwards in screen space inside the supplied viewport.
 */
final class MapLayers {
    private static final float LINE_WIDTH_PIXELS = 1.15f;
    private static final double ROOM_MIN_SCALE = 3.0;
    private static final float LABEL_PADDING_X = 3.5f;
    private static final float LABEL_PADDING_Y = 1.5f;
    private static final float LABEL_RADIUS = 3.0f;
    private static final float LABEL_GAP = 4.0f;
    private static final float MAX_LABEL_WIDTH = 180.0f;
    private static final float MAX_MINI_LABEL_WIDTH = 92.0f;
    private static final int MAX_LABELS = 14;
    private static final int MAX_MINI_LABELS = 4;
    private static final float VEHICLE_SIZE = 6.0f;
    private static final float MINI_VEHICLE_SIZE = 4.0f;
    private static final float NOTE_SIZE = 3.6f;
    private static final float MINI_NOTE_SIZE = 2.6f;
    private static final float TOWN_RADIUS = 3.2f;
    private static final float MINI_TOWN_RADIUS = 2.4f;
    private static final float PING_RADIUS = 3.2f;
    private static final float MINI_PING_RADIUS = 2.4f;
    private static final float PING_RING_RADIUS = 6.4f;
    private static final float MINI_PING_RING_RADIUS = 4.4f;
    private static final long PING_FADE_NANOS = 8_000_000_000L;
    private static final double DUPLICATE_PLACE_RADIUS = 32.0;

    private static final Paint ZONE_FILL = Paint.solid(Color.hex("#3B82F6").withAlpha(0.14f));
    private static final Paint ZONE_BORDER = Paint.solid(Color.hex("#3B82F6").withAlpha(0.72f));
    private static final Paint SAFEHOUSE_FILL = Paint.solid(Color.hex("#22C55E").withAlpha(0.16f));
    private static final Paint SAFEHOUSE_BORDER = Paint.solid(Color.hex("#22C55E").withAlpha(0.80f));
    private static final Paint ROOM_FILL = Paint.solid(Color.hex("#E8EEF5").withAlpha(0.18f));
    private static final Paint ROOM_BORDER = Paint.solid(Color.hex("#5C7085").withAlpha(0.60f));
    private static final Paint VEHICLE_FILL = Paint.solid(Color.hex("#F2B45C"));
    private static final Paint TOWN_FILL = Paint.solid(Color.hex("#2DD4BF"));
    private static final Paint SYMBOL_FILL = Paint.solid(Color.hex("#F59E0B"));
    private static final Paint SHARED_FILL = Paint.solid(Color.hex("#A78BFA"));
    private static final Color PING_COLOR = Color.hex("#EF4444");

    /**
     * Prevents instantiation of this static renderer.
     *
     * @throws UnsupportedOperationException always
     */
    private MapLayers() {
        throw new UnsupportedOperationException("MapLayers is a utility class and cannot be instantiated.");
    }

    /**
     * Renders world-space dynamic layers inside the caller's world transform.
     * <p>
     * Zones are filled translucently and outlined. Rooms of the selected floor are drawn only
     * when the active camera scale reaches at least three pixels per map cell. Hidden layers
     * and anchors outside known map regions are skipped.
     *
     * @param renderer renderer used for drawing in the current frame
     * @param session current map session providing camera, layers and known-area checks
     * @param details immutable snapshot of dynamic details, or null for no world layers
     * @param floor selected floor index for room rendering
     * @param mini true when rendering the minimap variant
     */
    static void world(RenderManager renderer, MapSession session, MapDetails details, int floor, boolean mini) {
        if (renderer == null || session == null || details == null) {
            return;
        }
        MapCamera camera = session.camera(mini);
        if (camera == null) {
            return;
        }
        double scale = camera.scale();
        if (!Double.isFinite(scale) || scale <= 0.0) {
            return;
        }
        if (session.visible(MapSession.Layer.ZONES)) {
            drawZones(renderer, session, details.zones(), scale);
        }
        if (session.visible(MapSession.Layer.ROOMS) && scale >= ROOM_MIN_SCALE) {
            drawRooms(renderer, session, details.rooms(), floor, scale);
        }
    }

    /**
     * Renders dynamic markers and labels in screen space after the world mask.
     * <p>
     * All elements are filtered through {@link MapSession#known(MapScene.Point)} and the supplied
     * viewport. Labels are capped, truncated in compact minimap mode and skipped when they
     * would overlap previously drawn labels.
     *
     * @param renderer renderer used for drawing in the current frame
     * @param font font for labels, or null to draw markers without labels
     * @param bounds absolute logical rectangle occupied by the map viewport
     * @param session current map session providing camera, layers and known-area checks
     * @param painter map painter providing shared label reservation across both passes
     * @param details immutable snapshot of dynamic details, or null for no detail overlays
     * @param floor selected floor index used by the current map view
     * @param notes immutable map notes to display by layer
     * @param pings active map pings with expiry timestamps from {@link System#nanoTime()}
     * @param mini true when rendering the compact minimap variant
     */
    static void overlay(RenderManager renderer, Font font, Rect bounds, MapSession session,
                        MapPainter painter, MapDetails details, int floor, List<MapNote> notes,
                        List<MapPing> pings, boolean mini) {
        if (renderer == null || session == null || bounds == null || bounds.isEmpty()) {
            return;
        }
        MapCamera camera = session.camera(mini);
        if (camera == null) {
            return;
        }
        double camX = camera.x();
        double camY = camera.y();
        double scale = camera.scale();
        double angle = camera.angle();
        if (!Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(scale)
                || scale <= 0.0 || !Double.isFinite(angle)) {
            return;
        }
        new Overlay(renderer, font, bounds, session, painter, details, notes, pings, mini, camera).draw();
    }

    private static void drawZones(RenderManager renderer, MapSession session,
                                  List<MapDetails.Zone> zones, double scale) {
        if (zones == null) {
            return;
        }
        float strokeWidth = worldWidth(scale, LINE_WIDTH_PIXELS);
        for (MapDetails.Zone zone : zones) {
            if (zone == null || zone.width() <= 0 || zone.height() <= 0) {
                continue;
            }
            MapScene.Point anchor = new MapScene.Point(
                    zone.x() + zone.width() * 0.5, zone.y() + zone.height() * 0.5);
            if (!session.known(anchor)) {
                continue;
            }
            Rect rect = new Rect((float) zone.x(), (float) zone.y(),
                    (float) zone.width(), (float) zone.height());
            boolean safehouse = zone.safehouse();
            renderer.fillRect(rect, safehouse ? SAFEHOUSE_FILL : ZONE_FILL);
            if (strokeWidth > 0.0f) {
                renderer.strokeRect(rect, strokeWidth, safehouse ? SAFEHOUSE_BORDER : ZONE_BORDER);
            }
        }
    }

    private static void drawRooms(RenderManager renderer, MapSession session,
                                  List<MapDetails.Room> rooms, int floor, double scale) {
        if (rooms == null) {
            return;
        }
        float strokeWidth = worldWidth(scale, LINE_WIDTH_PIXELS);
        for (MapDetails.Room room : rooms) {
            if (room == null || room.floor() != floor || room.width() <= 0 || room.height() <= 0) {
                continue;
            }
            MapScene.Point anchor = new MapScene.Point(
                    room.x() + room.width() * 0.5, room.y() + room.height() * 0.5);
            if (!session.known(anchor)) {
                continue;
            }
            Rect rect = new Rect((float) room.x(), (float) room.y(),
                    (float) room.width(), (float) room.height());
            renderer.fillRect(rect, ROOM_FILL);
            if (strokeWidth > 0.0f) {
                renderer.strokeRect(rect, strokeWidth, ROOM_BORDER);
            }
        }
    }

    private static float worldWidth(double scale, float pixels) {
        double width = pixels / scale;
        if (!(width > 0.0) || width > Float.MAX_VALUE) {
            return 0.0f;
        }
        return (float) width;
    }

    /**
     * Screen-space pass that draws markers first and readable labels above them.
     */
    private static final class Overlay {
        private final RenderManager renderer;
        private final Font font;
        private final Rect bounds;
        private final MapSession session;
        private final MapPainter painter;
        private final MapDetails details;
        private final List<MapNote> notes;
        private final List<MapPing> pings;
        private final boolean mini;
        private final MapCamera camera;
        private final MapPalette palette;
        private final float centerX;
        private final float centerY;
        private final double cameraAngle;
        private final int maxLabels;
        private final float maxLabelWidth;
        private final long now;
        private int labelCount;

        private Overlay(RenderManager renderer, Font font, Rect bounds, MapSession session,
                        MapPainter painter, MapDetails details, List<MapNote> notes,
                        List<MapPing> pings, boolean mini, MapCamera camera) {
            this.renderer = renderer;
            this.font = font;
            this.bounds = bounds;
            this.session = session;
            this.painter = painter;
            this.details = details;
            this.notes = notes;
            this.pings = pings;
            this.mini = mini;
            this.camera = camera;
            this.palette = MapPalette.of(session.theme());
            this.centerX = bounds.x() + bounds.width() * 0.5f;
            this.centerY = bounds.y() + bounds.height() * 0.5f;
            this.cameraAngle = camera.angle();
            this.maxLabels = mini ? MAX_MINI_LABELS : MAX_LABELS;
            this.maxLabelWidth = mini ? MAX_MINI_LABEL_WIDTH : MAX_LABEL_WIDTH;
            this.now = System.nanoTime();
        }

        private void draw() {
            drawPingMarkers();
            drawVehicleMarkers();
            drawNoteMarkers();
            if (font == null) {
                return;
            }
            if (!labelLimitReached()) {
                drawZoneLabels();
            }
            if (!labelLimitReached()) {
                drawPingLabels();
            }
            if (!labelLimitReached()) {
                drawNoteLabels();
            }
            if (!labelLimitReached()) {
                drawVehicleLabels();
            }
        }

        private void drawPingMarkers() {
            if (!session.visible(MapSession.Layer.PINGS) || pings == null) {
                return;
            }
            float radius = mini ? MINI_PING_RADIUS : PING_RADIUS;
            float ringRadius = mini ? MINI_PING_RING_RADIUS : PING_RING_RADIUS;
            float outline = mini ? 1.0f : 1.4f;
            for (MapPing ping : pings) {
                if (ping == null || !finitePoint(ping.point())) {
                    continue;
                }
                float alpha = pingAlpha(ping);
                if (alpha <= 0.0f || !session.known(ping.point())) {
                    continue;
                }
                float x = screenX(ping.point());
                float y = screenY(ping.point());
                if (!inViewport(x, y, ringRadius + 2.0f)) {
                    continue;
                }
                Point center = new Point(x, y);
                Color fill = PING_COLOR.withAlpha(alpha);
                Color ring = PING_COLOR.withAlpha(alpha * 0.75f);
                renderer.strokeCircle(center, ringRadius, outline, Paint.solid(ring));
                renderer.fillCircle(center, radius, Paint.solid(fill));
            }
        }

        private void drawVehicleMarkers() {
            if (!session.visible(MapSession.Layer.VEHICLES) || details == null
                    || details.vehicles() == null) {
                return;
            }
            float size = mini ? MINI_VEHICLE_SIZE : VEHICLE_SIZE;
            float outline = mini ? 1.0f : 1.2f;
            for (MapDetails.Vehicle vehicle : details.vehicles()) {
                if (vehicle == null || !finitePoint(vehicle.point())) {
                    continue;
                }
                if (!session.known(vehicle.point())) {
                    continue;
                }
                float x = screenX(vehicle.point());
                float y = screenY(vehicle.point());
                if (!inViewport(x, y, size + 2.0f)) {
                    continue;
                }
                double heading = Double.isFinite(vehicle.heading()) ? vehicle.heading() : 0.0;
                double angle = heading + cameraAngle;
                float dirX = (float) Math.cos(angle);
                float dirY = (float) Math.sin(angle);
                float tipX = x + dirX * size;
                float tipY = y + dirY * size;
                float baseX = x - dirX * size * 0.7f;
                float baseY = y - dirY * size * 0.7f;
                float perpX = -dirY * size * 0.62f;
                float perpY = dirX * size * 0.62f;
                List<Point> arrow = List.of(
                        new Point(tipX, tipY),
                        new Point(baseX + perpX, baseY + perpY),
                        new Point(baseX - perpX, baseY - perpY));
                renderer.fillPolygon(arrow, VEHICLE_FILL);
                renderer.strokePolygon(arrow, outline, palette.markerOutline());
            }
        }

        private void drawNoteMarkers() {
            if (notes == null) {
                return;
            }
            float townRadius = mini ? MINI_TOWN_RADIUS : TOWN_RADIUS;
            float noteSize = mini ? MINI_NOTE_SIZE : NOTE_SIZE;
            float outline = mini ? 1.0f : 1.2f;
            for (MapNote note : notes) {
                if (note == null || !finitePoint(note.point()) || !noteAllowed(note)) {
                    continue;
                }
                if (!session.known(note.point())) {
                    continue;
                }
                float x = screenX(note.point());
                float y = screenY(note.point());
                float margin = Math.max(townRadius, noteSize) + 2.0f;
                if (!inViewport(x, y, margin)) {
                    continue;
                }
                if (note.town()) {
                    Point center = new Point(x, y);
                    renderer.fillCircle(center, townRadius, TOWN_FILL);
                    renderer.strokeCircle(center, townRadius, outline, palette.markerOutline());
                } else {
                    Paint fill = note.shared() ? SHARED_FILL : SYMBOL_FILL;
                    drawDiamond(x, y, noteSize, fill, outline);
                }
            }
        }

        private void drawDiamond(float x, float y, float size, Paint fill, float outline) {
            List<Point> diamond = List.of(
                    new Point(x, y - size),
                    new Point(x + size, y),
                    new Point(x, y + size),
                    new Point(x - size, y));
            renderer.fillPolygon(diamond, fill);
            renderer.strokePolygon(diamond, outline, palette.markerOutline());
        }

        private void drawZoneLabels() {
            if (labelLimitReached() || !session.visible(MapSession.Layer.ZONES)
                    || details == null || details.zones() == null) {
                return;
            }
            for (MapDetails.Zone zone : details.zones()) {
                if (labelLimitReached()) {
                    return;
                }
                if (zone == null || zone.width() <= 0 || zone.height() <= 0) {
                    continue;
                }
                String name = normalize(zone.name());
                if (name == null) {
                    continue;
                }
                MapScene.Point anchor = new MapScene.Point(
                        zone.x() + zone.width() * 0.5, zone.y() + zone.height() * 0.5);
                if (!session.known(anchor)) {
                    continue;
                }
                float x = screenX(anchor);
                float y = screenY(anchor);
                if (!inViewport(x, y, LABEL_GAP)) {
                    continue;
                }
                drawCenteredLabel(name, x, y, 1.0f);
            }
        }

        private void drawPingLabels() {
            if (labelLimitReached() || !session.visible(MapSession.Layer.PINGS) || pings == null) {
                return;
            }
            float ringRadius = mini ? MINI_PING_RING_RADIUS : PING_RING_RADIUS;
            for (MapPing ping : pings) {
                if (labelLimitReached()) {
                    return;
                }
                if (ping == null || !finitePoint(ping.point())) {
                    continue;
                }
                float alpha = pingAlpha(ping);
                if (alpha <= 0.0f || !session.known(ping.point())) {
                    continue;
                }
                String author = normalize(ping.author());
                if (author == null) {
                    continue;
                }
                float x = screenX(ping.point());
                float y = screenY(ping.point());
                if (!inViewport(x, y, ringRadius + 2.0f)) {
                    continue;
                }
                drawPointLabel(author, x, y, ringRadius + 2.0f, alpha);
            }
        }

        private void drawNoteLabels() {
            if (labelLimitReached() || notes == null) {
                return;
            }
            float townRadius = mini ? MINI_TOWN_RADIUS : TOWN_RADIUS;
            float noteSize = mini ? MINI_NOTE_SIZE : NOTE_SIZE;
            for (MapNote note : notes) {
                if (labelLimitReached()) {
                    return;
                }
                if (note == null || !finitePoint(note.point()) || !noteAllowed(note)) {
                    continue;
                }
                if (!session.known(note.point())) {
                    continue;
                }
                String name = normalize(note.name());
                if (name == null) {
                    continue;
                }
                if (note.town() && hasNearbyKnownPlace(name, note.point())) {
                    continue;
                }
                float x = screenX(note.point());
                float y = screenY(note.point());
                float margin = Math.max(townRadius, noteSize) + 2.0f;
                if (!inViewport(x, y, margin)) {
                    continue;
                }
                float gap = (note.town() ? townRadius : noteSize) + 3.0f;
                drawPointLabel(name, x, y, gap, 1.0f);
            }
        }

        private void drawVehicleLabels() {
            if (labelLimitReached() || !session.visible(MapSession.Layer.VEHICLES)
                    || details == null || details.vehicles() == null) {
                return;
            }
            float size = mini ? MINI_VEHICLE_SIZE : VEHICLE_SIZE;
            for (MapDetails.Vehicle vehicle : details.vehicles()) {
                if (labelLimitReached()) {
                    return;
                }
                if (vehicle == null || !finitePoint(vehicle.point())) {
                    continue;
                }
                if (!session.known(vehicle.point())) {
                    continue;
                }
                String name = normalize(vehicle.name());
                if (name == null) {
                    continue;
                }
                float x = screenX(vehicle.point());
                float y = screenY(vehicle.point());
                if (!inViewport(x, y, size + 2.0f)) {
                    continue;
                }
                drawPointLabel(name, x, y, size + 3.0f, 1.0f);
            }
        }

        private void drawCenteredLabel(String text, float anchorX, float anchorY, float alpha) {
            if (labelLimitReached()) {
                return;
            }
            String fitted = fit(text);
            if (fitted == null) {
                return;
            }
            Size size = font.measure(fitted);
            float width = size.width() + LABEL_PADDING_X * 2.0f;
            float height = size.height() + LABEL_PADDING_Y * 2.0f;
            float x = anchorX - width * 0.5f;
            float y = anchorY - height * 0.5f;
            if (reserveLabel(x, y, width, height)) {
                paintLabel(fitted, x, y, width, height, alpha);
                return;
            }
            drawPointLabel(text, anchorX, anchorY, LABEL_GAP, alpha);
        }

        private void drawPointLabel(String text, float anchorX, float anchorY, float gap, float alpha) {
            if (labelLimitReached()) {
                return;
            }
            String fitted = fit(text);
            if (fitted == null) {
                return;
            }
            Size size = font.measure(fitted);
            float width = size.width() + LABEL_PADDING_X * 2.0f;
            float height = size.height() + LABEL_PADDING_Y * 2.0f;
            if (tryLabelAt(fitted, anchorX + gap, anchorY - height * 0.5f, width, height, alpha)) {
                return;
            }
            if (tryLabelAt(fitted, anchorX - gap - width, anchorY - height * 0.5f,
                    width, height, alpha)) {
                return;
            }
            if (tryLabelAt(fitted, anchorX - width * 0.5f, anchorY - gap - height,
                    width, height, alpha)) {
                return;
            }
            tryLabelAt(fitted, anchorX - width * 0.5f, anchorY + gap, width, height, alpha);
        }

        private boolean tryLabelAt(String text, float x, float y, float width, float height,
                                   float alpha) {
            if (!reserveLabel(x, y, width, height)) {
                return false;
            }
            paintLabel(text, x, y, width, height, alpha);
            return true;
        }

        private boolean reserveLabel(float x, float y, float width, float height) {
            if (labelLimitReached() || painter == null) {
                return false;
            }
            if (!painter.tryReserveLabel(x, y, width, height)) {
                return false;
            }
            labelCount++;
            return true;
        }

        private boolean labelLimitReached() {
            return labelCount >= maxLabels;
        }

        private void paintLabel(String text, float x, float y, float width, float height, float alpha) {
            Rect plate = new Rect(x, y, width, height);
            Color halo = palette.halo();
            Color background = alpha < 1.0f ? halo.withAlpha(halo.a() * alpha) : halo;
            renderer.roundedRect(plate, LABEL_RADIUS, background);
            Color label = palette.label();
            Color foreground = alpha < 1.0f ? label.withAlpha(label.a() * alpha) : label;
            renderer.text(font, text, x + LABEL_PADDING_X, y + LABEL_PADDING_Y, foreground);
        }

        private String fit(String text) {
            String normalized = normalize(text);
            if (normalized == null) {
                return null;
            }
            float maxWidth = maxLabelWidth - LABEL_PADDING_X * 2.0f;
            if (maxWidth <= 0.0f || textWidth(normalized) <= maxWidth) {
                return normalized;
            }
            String suffix = "...";
            if (textWidth(suffix) >= maxWidth) {
                return null;
            }
            for (int end = normalized.length() - 1; end > 0; end--) {
                String candidate = normalized.substring(0, end) + suffix;
                if (textWidth(candidate) <= maxWidth) {
                    return candidate;
                }
            }
            return suffix;
        }

        private float textWidth(String text) {
            if (text == null || text.isEmpty() || font == null) {
                return 0.0f;
            }
            return font.measure(text).width();
        }

        private boolean noteAllowed(MapNote note) {
            if (note.town()) {
                return session.visible(MapSession.Layer.PLACES);
            }
            return session.visible(MapSession.Layer.SYMBOLS);
        }

        private boolean hasNearbyKnownPlace(String name, MapScene.Point point) {
            MapScene scene = session.scene();
            if (scene == null || scene.places() == null) {
                return false;
            }
            double maxDistanceSquared = DUPLICATE_PLACE_RADIUS * DUPLICATE_PLACE_RADIUS;
            for (MapScene.Place place : scene.places()) {
                if (place == null || !finitePoint(place.point())) {
                    continue;
                }
                String placeName = normalize(place.name());
                if (placeName == null || !placeName.equalsIgnoreCase(name)) {
                    continue;
                }
                double dx = place.point().x() - point.x();
                double dy = place.point().y() - point.y();
                if (dx * dx + dy * dy > maxDistanceSquared) {
                    continue;
                }
                if (session.known(place.point())) {
                    return true;
                }
            }
            return false;
        }

        private float pingAlpha(MapPing ping) {
            long remaining = ping.expiresAt() - now;
            if (remaining <= 0L) {
                return 0.0f;
            }
            return Math.min(1.0f, remaining / (float) PING_FADE_NANOS);
        }

        private float screenX(MapScene.Point point) {
            return centerX + (float) camera.screenX(point.x(), point.y());
        }

        private float screenY(MapScene.Point point) {
            return centerY + (float) camera.screenY(point.x(), point.y());
        }

        private boolean inViewport(float x, float y, float margin) {
            return Float.isFinite(x) && Float.isFinite(y)
                    && x >= bounds.x() - margin && x <= bounds.right() + margin
                    && y >= bounds.y() - margin && y <= bounds.bottom() + margin;
        }

        private static boolean finitePoint(MapScene.Point point) {
            return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y());
        }

        private static String normalize(String value) {
            if (value == null) {
                return null;
            }
            String trimmed = value.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
    }
}
