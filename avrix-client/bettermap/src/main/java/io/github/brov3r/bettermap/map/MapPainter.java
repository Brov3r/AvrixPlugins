package io.github.brov3r.bettermap.map;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.geometry.Transform;
import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;
import com.lixui.render.MeshVertex;
import com.lixui.render.RenderManager;
import com.lixui.text.Font;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws a preprojected map scene with LixUI primitives.
 * <p>
 * Geometry is converted to immutable LixUI point lists and bounds once during construction.
 * Every call to {@link #draw(RenderManager, Font, MapSession, boolean, Rect)} renders in absolute
 * logical coordinates inside the supplied bounds; clipping and hit testing stay with the caller.
 */
final class MapPainter {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapPainter.class);

    private static final float SHADOW_OFFSET = 2.0f;
    private static final float BUILDING_MIN_SCREEN_AREA = 1.5f;
    private static final float BUILDING_OUTLINE_WIDTH = 1.0f;

    private static final float MAJOR_CASING_WIDTH = 7.5f;
    private static final float MAJOR_FILL_WIDTH = 4.6f;
    private static final float MINOR_CASING_WIDTH = 4.0f;
    private static final float MINOR_FILL_WIDTH = 2.2f;
    private static final float MINI_MAJOR_CASING_WIDTH = 5.0f;
    private static final float MINI_MAJOR_FILL_WIDTH = 3.0f;
    private static final float MINI_MINOR_CASING_WIDTH = 2.8f;
    private static final float MINI_MINOR_FILL_WIDTH = 1.5f;

    private static final float ROUTE_CASING_WIDTH = 7.0f;
    private static final float ROUTE_FILL_WIDTH = 3.8f;
    private static final float MINI_ROUTE_CASING_WIDTH = 4.6f;
    private static final float MINI_ROUTE_FILL_WIDTH = 2.4f;

    private static final double LIVE_LOD_MAX_SCALE = 0.60;
    private static final double LIVE_LOD_CASING_MIN_SCALE = 0.15;
    private static final double LIVE_LOD_MINOR_ROAD_MIN_SCALE = 0.20;
    private static final double LIVE_LOD_MINOR_ROAD_MIN_PIXELS = 5.0;
    private static final float LIVE_LOD_MAJOR_FILL_WIDTH = 1.2f;
    private static final float LIVE_LOD_MINOR_FILL_WIDTH = 0.6f;
    private static final float LIVE_LOD_MAJOR_CASING_WIDTH = 2.0f;
    private static final float LIVE_LOD_MINOR_CASING_WIDTH = 1.2f;
    private static final double LIVE_LOD_SHADOW_MIN_SCALE = 0.30;
    private static final double LIVE_LOD_BUILDING_OUTLINE_MIN_SCALE = 0.30;
    private static final float LIVE_LOD_EXTRA_BUILDING_SCREEN_AREA = 6.5f;
    private static final float LIVE_LOD_PLACE_RADIUS_BOOST = 1.4f;
    private static final float LIVE_LOD_PLACE_OUTLINE_BOOST = 0.4f;

    private static final double MAJOR_LABEL_MIN_SCALE = 0.30;
    private static final double MINOR_LABEL_MIN_SCALE = 0.55;
    private static final double SPACED_LABEL_MIN_SCALE = 0.70;
    private static final double STREET_SEGMENT_MIN_PIXELS = 36.0;

    private static final float LABEL_PADDING = 2.0f;
    private static final float PLACE_RADIUS = 3.4f;
    private static final float MINI_PLACE_RADIUS = 2.4f;
    private static final float FRIEND_RADIUS = 4.2f;
    private static final float MINI_FRIEND_RADIUS = 3.2f;
    private static final float LOCAL_ARROW_SIZE = 11.0f;
    private static final float MINI_LOCAL_ARROW_SIZE = 9.0f;
    private static final Color MARKER_SHADOW = Color.hex("#171A19").withAlpha(0.80f);
    private static final float PIN_RADIUS = 8.0f;
    private static final float MINI_PIN_RADIUS = 6.0f;
    private static final float PIN_TOTAL_RATIO = 2.5f;
    private static final float STOP_RADIUS = 9.0f;
    private static final float MINI_STOP_RADIUS = 7.0f;
    private static final float STOP_OUTLINE = 1.6f;
    private static final float TRAIL_WIDTH = 1.5f;
    private static final float MINI_TRAIL_WIDTH = 1.1f;
    private static final double TRAIL_MAX_GAP = 80.0;
    private static final float DRAWING_WIDTH = 2.0f;
    private static final float MINI_DRAWING_WIDTH = 1.6f;
    private static final float RULER_LINE_WIDTH = 2.0f;
    private static final float MINI_RULER_LINE_WIDTH = 1.5f;
    private static final float RULER_VERTEX_RADIUS = 4.0f;
    private static final float MINI_RULER_VERTEX_RADIUS = 3.0f;
    private static final float RULER_VERTEX_OUTLINE = 1.2f;
    private static final float HEAT_BLOCK_SIZE = 32.0f;
    private static final Color KNOWN_BAND_COLOR =
            Color.hex("#808080").withAlpha(0.5f);
    private static final Paint TRAIL_STROKE =
            Paint.solid(Color.hex("#E06C75").withAlpha(0.85f));
    private static final Paint DRAWING_STROKE =
            Paint.solid(Color.hex("#4FD1C5").withAlpha(0.9f));
    private static final Paint RULER_STROKE = Paint.solid(Color.hex("#F2B45C"));
    private static final Paint STOP_FILL = Paint.solid(Color.hex("#2F6FBE"));
    private static final Color STOP_TEXT = Color.hex("#FFFFFF");
    private static final Paint[] HEAT_FILLS = {
        Paint.solid(Color.hex("#FFE082").withAlpha(0.12f)),
        Paint.solid(Color.hex("#FFD166").withAlpha(0.18f)),
        Paint.solid(Color.hex("#FFB347").withAlpha(0.25f)),
        Paint.solid(Color.hex("#FF9234").withAlpha(0.32f)),
        Paint.solid(Color.hex("#F26D3D").withAlpha(0.40f)),
        Paint.solid(Color.hex("#D9483B").withAlpha(0.50f))
    };

    private final List<Shape> terrain = new ArrayList<>();
    private final List<Shape> buildings = new ArrayList<>();
    private final List<Shape> roadPolygons = new ArrayList<>();
    private final List<Shape> fog = new ArrayList<>();
    private final List<RoadShape> roads = new ArrayList<>();
    private final List<PlaceShape> places = new ArrayList<>();
    private final List<PersonShape> people = new ArrayList<>();
    private final MapArt art;
    private Point localArrow;
    private MapScene.Person motion;
    private float localAngle;
    private List<MapScene.Person> lastPeople = List.of();

    private final List<Shape> buildingBuffer = new ArrayList<>();
    private final List<RoadShape> roadBuffer = new ArrayList<>();
    private final List<Point> overlayBuffer = new ArrayList<>();
    private List<MapScene.Point> trailSource = List.of();
    private List<Point> trailPoints = List.of();
    private Map<MapScene.Point, Integer> heatSource = Map.of();
    private List<HeatBlock> heatBlocks = List.of();
    private int heatMax;
    private List<List<MapScene.Point>> strokesSource = List.of();
    private List<List<Point>> strokesPoints = List.of();
    private List<MapScene.Point> rulerSource = List.of();
    private List<Point> rulerPoints = List.of();
    private List<MapScene.Point> routeSource;
    private RouteShape routeShape;
    private float[] occupied = new float[64];
    private int occupiedCount;
    private boolean routeFailureLogged;
    private boolean overlayFailureLogged;

    private RenderManager renderer;
    private MapPalette palette;
    private MapSession session;
    private MapCamera camera;
    private Font font;
    private boolean mini;
    private float boundsLeft;
    private float boundsTop;
    private float boundsRight;
    private float boundsBottom;
    private float centerX;
    private float centerY;
    private double scale;
    private double worldLeft;
    private double worldTop;
    private double worldRight;
    private double worldBottom;

    /**
     * Creates a painter and preprojects all immutable scene geometry once.
     *
     * @param scene immutable map scene to project, or null for an empty scene
     * @param art textures shared across scene updates by the owning map widget
     */
    MapPainter(MapScene scene, MapArt art) {
        this.art = art;
        if (scene == null) {
            return;
        }
        addAreas(scene.areas());
        addRoads(scene.roads());
        addPlaces(scene.places());
        updatePeople(scene.people());
    }

    /**
     * Replaces the people overlays when the latest list differs from the previous one.
     * <p>
     * Position and heading changes are picked up without rebuilding the static scene geometry.
     * An equal list is ignored so the existing marker models are kept.
     *
     * @param latest latest people list from the live world, or null for an empty list
     */
    void updatePeople(List<MapScene.Person> latest) {
        List<MapScene.Person> incoming = nonNull(latest);
        if (incoming.equals(lastPeople)) {
            return;
        }
        lastPeople = new ArrayList<>(incoming);
        people.clear();
        addPeople(lastPeople);
    }

    /**
     * Draws the map scene into the supplied absolute logical bounds.
     * <p>
     * The base land, terrain, buildings, road surfaces, outlined roads, journal trail or heat
     * blocks, user drawings, ruler, extra world layers, route, opaque fog, discovery bands and
     * out-of-snapshot world fog are drawn in world space. Upright labels, numbered stops, context
     * overlays and markers are drawn afterwards in screen space,
     * respecting the visibility layers of the session and hiding labels and points of interest
     * over unknown areas. In mini mode the map is simplified by omitting labels, building shadows
     * and building outlines.
     *
     * @param renderer renderer used for drawing in the current frame
     * @param font font for upright map labels, or null to draw without labels
     * @param session current map session providing camera, theme, layers and overlays
     * @param mini true when drawing the simplified minimap variant
     * @param bounds absolute logical rectangle occupied by the map viewport
     */
    void draw(RenderManager renderer, Font font, MapSession session, boolean mini, Rect bounds) {
        if (renderer == null || session == null || bounds == null || bounds.isEmpty()) {
            return;
        }
        MapCamera cam = session.camera(mini);
        if (cam == null) {
            return;
        }
        double camX = cam.x();
        double camY = cam.y();
        double camScale = cam.scale();
        double camAngle = cam.angle();
        if (!Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camScale)
                || camScale <= 0.0 || !Double.isFinite(camAngle)) {
            return;
        }
        float scaleF = (float) camScale;
        float angleF = (float) camAngle;
        if (!Float.isFinite(scaleF) || scaleF <= 0.0f || !Float.isFinite(angleF)) {
            return;
        }

        this.renderer = renderer;
        this.font = font;
        this.session = session;
        this.camera = cam;
        this.mini = mini;
        this.palette = MapPalette.of(session.theme());
        this.boundsLeft = bounds.x();
        this.boundsTop = bounds.y();
        this.boundsRight = bounds.right();
        this.boundsBottom = bounds.bottom();
        this.centerX = bounds.x() + bounds.width() * 0.5f;
        this.centerY = bounds.y() + bounds.height() * 0.5f;
        this.scale = camScale;

        double halfWidth = bounds.width() * 0.5;
        double halfHeight = bounds.height() * 0.5;
        double cosine = Math.cos(camAngle);
        double sine = Math.sin(camAngle);
        double absCos = Math.abs(cosine);
        double absSin = Math.abs(sine);
        double worldPadX = (halfWidth * absCos + halfHeight * absSin) / camScale;
        double worldPadY = (halfWidth * absSin + halfHeight * absCos) / camScale;
        this.worldLeft = camX - worldPadX;
        this.worldRight = camX + worldPadX;
        this.worldTop = camY - worldPadY;
        this.worldBottom = camY + worldPadY;

        renderer.fillRect(bounds, palette.land());

        Transform world = Transform.translation(centerX, centerY)
                .multiply(Transform.rotation(angleF))
                .multiply(Transform.scaling(scaleF, scaleF))
                .multiply(Transform.translation((float) -camX, (float) -camY));
        renderer.withTransform(world, this::drawWorld);
        drawOverlay();
        MapContext context = session.detailsContext();
        MapLayers.overlay(renderer, font, bounds, session, this, context.details(), session.floor(),
                context.notes(), context.pings(), mini);
        // A vehicle, pin or route stop can share the player's exact position.
        if (localArrow != null) {
            float side = (mini ? MINI_LOCAL_ARROW_SIZE : LOCAL_ARROW_SIZE) * 2f;
            art.arrow(renderer, localArrow, localAngle, side, MARKER_SHADOW, palette.playerLocal().colorAt(localArrow));
        }
    }

    private void drawWorld() {
        for (Shape shape : terrain) {
            if (intersectsVisible(shape.minX, shape.minY, shape.maxX, shape.maxY)) {
                fillPolygonSafely(shape, palette.paint(shape.kind));
            }
        }

        if (session.visible(MapSession.Layer.BUILDINGS)) {
            collectBuildings();
            if (!mini && !buildingBuffer.isEmpty() && buildingShadowsAllowed()) {
                double cosine = Math.cos(camera.angle());
                double sine = Math.sin(camera.angle());
                float shadowX = (float) (SHADOW_OFFSET * (cosine + sine) / scale);
                float shadowY = (float) (SHADOW_OFFSET * (cosine - sine) / scale);
                if (Float.isFinite(shadowX) && Float.isFinite(shadowY)) {
                    renderer.withTransform(Transform.translation(shadowX, shadowY),
                            this::drawBuildingShadows);
                }
            }
            drawBuildings();
        }

        roadBuffer.clear();
        if (session.visible(MapSession.Layer.ROADS)) {
            drawRoadPolygons();
            collectRoads();
            drawRoads();
        }

        if (session.visible(MapSession.Layer.TRAIL)) {
            drawTrail();
        }
        MapLayers.world(renderer, session, session.detailsContext().details(), session.floor(), mini);

        if (session.visible(MapSession.Layer.ROUTE) && !session.routeThroughFog()) {
            drawRoute();
        }

        for (Shape shape : fog) {
            if (intersectsViewport(shape.minX, shape.minY, shape.maxX, shape.maxY)) {
                fillPolygonSafely(shape, palette.fog());
            }
        }
        List<MeshVertex> fogMesh = new ArrayList<>();
        WorldFog live = session.worldFog();
        if (live != null && live.mask() != null) {
            art.fog(renderer, live, palette.color(MapScene.Kind.FOG));
        } else {
            drawBands(fogMesh);
        }
        drawWorldFog(fogMesh);
        if (!fogMesh.isEmpty()) {
            renderer.mesh(fogMesh);
        }
        if (session.visible(MapSession.Layer.ROUTE) && session.routeThroughFog()) {
            drawRoute();
        }
        // Personal annotations can cross unexplored land without exposing the underlying terrain.
        if (session.visible(MapSession.Layer.DRAWINGS)) {
            drawDrawings();
        }
    }

    private void drawRoadPolygons() {
        for (Shape shape : roadPolygons) {
            if (intersectsVisible(shape.minX, shape.minY, shape.maxX, shape.maxY)) {
                fillPolygonSafely(shape, palette.paint(shape.kind));
            }
        }
    }

    private void drawWorldFog(List<MeshVertex> mesh) {
        var worldFog = session.worldFog();
        if (worldFog == null) {
            return;
        }
        double fogLeft = worldFog.left();
        double fogTop = worldFog.top();
        double fogRight = worldFog.right();
        double fogBottom = worldFog.bottom();
        Color fogColor = palette.color(MapScene.Kind.FOG);
        if (fogLeft > worldLeft) {
            appendFogQuad(mesh, fogColor, worldLeft, worldTop,
                    Math.min(worldRight, fogLeft), worldBottom);
        }
        if (fogRight < worldRight) {
            appendFogQuad(mesh, fogColor, Math.max(worldLeft, fogRight), worldTop,
                    worldRight, worldBottom);
        }
        double middleLeft = Math.max(worldLeft, fogLeft);
        double middleRight = Math.min(worldRight, fogRight);
        if (middleRight > middleLeft) {
            if (fogTop > worldTop) {
                appendFogQuad(mesh, fogColor, middleLeft, worldTop,
                        middleRight, Math.min(worldBottom, fogTop));
            }
            if (fogBottom < worldBottom) {
                appendFogQuad(mesh, fogColor, middleLeft, Math.max(worldTop, fogBottom),
                        middleRight, worldBottom);
            }
        }
    }

    private void drawBands(List<MeshVertex> mesh) {
        List<PreviewDiscovery.Band> bands = session.bands();
        if (bands == null) {
            return;
        }
        Color fogColor = palette.color(MapScene.Kind.FOG);
        for (PreviewDiscovery.Band band : bands) {
            if (band == null || band.width() <= 0 || band.height() <= 0) {
                continue;
            }
            double minX = band.x();
            double minY = band.y();
            double maxX = minX + band.width();
            double maxY = minY + band.height();
            if (maxX < worldLeft || minX > worldRight
                    || maxY < worldTop || minY > worldBottom) {
                continue;
            }
            appendFogQuad(mesh, band.known() ? KNOWN_BAND_COLOR : fogColor,
                    minX, minY, maxX, maxY);
        }
    }

    private static void appendFogQuad(List<MeshVertex> mesh, Color color,
                                      double minX, double minY, double maxX, double maxY) {
        float left = (float) minX;
        float top = (float) minY;
        float right = (float) maxX;
        float bottom = (float) maxY;
        if (!Float.isFinite(left) || !Float.isFinite(top)
                || !Float.isFinite(right) || !Float.isFinite(bottom)
                || !(right > left) || !(bottom > top)) {
            return;
        }
        MeshVertex topLeft = new MeshVertex(left, top, color);
        MeshVertex topRight = new MeshVertex(right, top, color);
        MeshVertex bottomRight = new MeshVertex(right, bottom, color);
        MeshVertex bottomLeft = new MeshVertex(left, bottom, color);
        mesh.add(topLeft);
        mesh.add(topRight);
        mesh.add(bottomRight);
        mesh.add(topLeft);
        mesh.add(bottomRight);
        mesh.add(bottomLeft);
    }

    private void collectBuildings() {
        buildingBuffer.clear();
        float scaleF = (float) scale;
        float minScreenArea = buildingMinScreenArea();
        for (Shape shape : buildings) {
            if (!intersectsVisible(shape.minX, shape.minY, shape.maxX, shape.maxY)) {
                continue;
            }
            float width = (shape.maxX - shape.minX) * scaleF;
            float height = (shape.maxY - shape.minY) * scaleF;
            if (width * height < minScreenArea) {
                continue;
            }
            buildingBuffer.add(shape);
        }
    }

    private float buildingMinScreenArea() {
        if (!liveLod()) {
            return BUILDING_MIN_SCREEN_AREA;
        }
        return BUILDING_MIN_SCREEN_AREA
                + (1.0f - lodFactor()) * LIVE_LOD_EXTRA_BUILDING_SCREEN_AREA;
    }

    private boolean buildingShadowsAllowed() {
        return !liveLod() || scale >= LIVE_LOD_SHADOW_MIN_SCALE;
    }

    private void drawBuildingShadows() {
        for (Shape shape : buildingBuffer) {
            fillPolygonSafely(shape, palette.buildingShadow());
        }
    }

    private void drawBuildings() {
        float outlineWidth = worldWidth(BUILDING_OUTLINE_WIDTH);
        boolean drawOutline = !mini && outlineWidth > 0.0f && buildingOutlinesAllowed();
        for (Shape shape : buildingBuffer) {
            if (drawOutline && shape.fillRect != null) {
                drawRectBuilding(shape, outlineWidth);
                continue;
            }
            if (!fillPolygonSafely(shape, palette.paint(shape.kind))) {
                continue;
            }
            if (drawOutline) {
                strokePolygonSafely(shape, outlineWidth, palette.buildingOutline());
            }
        }
    }

    private void drawRectBuilding(Shape shape, float outlineWidth) {
        if (shape.fillBroken) {
            return;
        }
        Rect rect = shape.fillRect;
        float half = outlineWidth * 0.5f;
        try {
            renderer.fillRect(new Rect(rect.x() - half, rect.y() - half,
                    rect.width() + outlineWidth, rect.height() + outlineWidth),
                    palette.buildingOutline());
            float innerWidth = rect.width() - outlineWidth;
            float innerHeight = rect.height() - outlineWidth;
            if (innerWidth > 0.0f && innerHeight > 0.0f) {
                renderer.fillRect(new Rect(rect.x() + half, rect.y() + half,
                        innerWidth, innerHeight), palette.paint(shape.kind));
            }
        } catch (IllegalArgumentException exception) {
            shape.fillBroken = true;
            logGeometryFailure(shape, "polygon", exception);
        }
    }

    private boolean fillPolygonSafely(Shape shape, Paint paint) {
        if (shape.fillBroken) {
            return false;
        }
        try {
            if (shape.fillRect != null) {
                renderer.fillRect(shape.fillRect, paint);
                return true;
            }
            if (paint instanceof Paint.Solid solid && usesCachedTriangles(shape)) {
                List<MeshVertex> triangles = shapeTriangles(shape, solid.color());
                if (triangles != null) {
                    renderer.mesh(triangles);
                    return true;
                }
            }
            renderer.fillPolygon(shape.points, paint);
            return true;
        } catch (IllegalArgumentException exception) {
            shape.fillBroken = true;
            logGeometryFailure(shape, "polygon", exception);
            return false;
        }
    }

    private static boolean usesCachedTriangles(Shape shape) {
        if (shape.fillRect != null || shape.points.size() < 24) {
            return false;
        }
        return shape.kind == MapScene.Kind.WATER
                || shape.kind == MapScene.Kind.FOREST
                || shape.kind == MapScene.Kind.PARK;
    }

    private static List<MeshVertex> shapeTriangles(Shape shape, Color color) {
        if (shape.trianglesTried) {
            if (shape.triangles == null) {
                return null;
            }
            if (!color.equals(shape.triangleColor)) {
                List<MeshVertex> recolored = new ArrayList<>(shape.triangles.size());
                for (MeshVertex vertex : shape.triangles) {
                    recolored.add(new MeshVertex(vertex.x(), vertex.y(), color));
                }
                shape.triangles = recolored;
                shape.triangleColor = color;
            }
            return shape.triangles;
        }
        shape.trianglesTried = true;
        try {
            List<MapScene.Point> normalized = new ArrayList<>(shape.points.size());
            for (Point point : shape.points) {
                normalized.add(new MapScene.Point(point.x(), point.y()));
            }
            int[] indices = MapTriangles.triangulate(normalized);
            if (indices == null || indices.length == 0 || indices.length % 3 != 0) {
                return null;
            }
            List<MeshVertex> triangles = new ArrayList<>(indices.length);
            for (int index : indices) {
                if (index < 0 || index >= shape.points.size()) {
                    return null;
                }
                Point point = shape.points.get(index);
                triangles.add(new MeshVertex(point.x(), point.y(), color));
            }
            shape.triangles = triangles;
            shape.triangleColor = color;
            return triangles;
        } catch (RuntimeException exception) {
            LOGGER.warn("Skipping triangulation for map surface {} at ({}, {}): {}",
                    shape.kind, shape.minX, shape.minY, exception.getMessage(), exception);
            return null;
        }
    }

    private void strokePolygonSafely(Shape shape, float width, Paint paint) {
        if (shape.strokeBroken) {
            return;
        }
        try {
            renderer.strokePolygon(shape.points, width, paint);
        } catch (IllegalArgumentException exception) {
            shape.strokeBroken = true;
            logGeometryFailure(shape, "polygon outline", exception);
        }
    }

    private void logGeometryFailure(Shape shape, String geometry, IllegalArgumentException exception) {
        if (shape.failureLogged) {
            return;
        }
        shape.failureLogged = true;
        LOGGER.warn("Skipping invalid map {} for kind {} at ({}, {}): {}",
                geometry, shape.kind, shape.minX, shape.minY, exception.getMessage(), exception);
    }

    private boolean buildingOutlinesAllowed() {
        return !liveLod() || scale >= LIVE_LOD_BUILDING_OUTLINE_MIN_SCALE;
    }

    private void collectRoads() {
        roadBuffer.clear();
        boolean cullMinorRoads = liveLod() && scale < LIVE_LOD_MINOR_ROAD_MIN_SCALE;
        for (RoadShape road : roads) {
            if (road.broken) {
                continue;
            }
            if (cullMinorRoads && !road.major
                    && roadScreenExtent(road) < LIVE_LOD_MINOR_ROAD_MIN_PIXELS) {
                continue;
            }
            if (intersectsVisible(road.minX, road.minY, road.maxX, road.maxY)) {
                roadBuffer.add(road);
            }
        }
    }

    private double roadScreenExtent(RoadShape road) {
        double width = road.maxX - road.minX;
        double height = road.maxY - road.minY;
        return Math.max(width, height) * scale;
    }

    private void drawRoads() {
        for (RoadShape road : roadBuffer) {
            float width = worldWidth(roadCasingPixels(road.major));
            if (width > 0.0f) {
                strokeRoad(road, width, palette.roadCasing(road.major));
            }
        }
        for (RoadShape road : roadBuffer) {
            float width = worldWidth(roadFillPixels(road.major));
            if (width > 0.0f) {
                strokeRoad(road, width, palette.road(road.major));
            }
        }
    }

    private float roadCasingPixels(boolean major) {
        if (liveLod() && scale < LIVE_LOD_CASING_MIN_SCALE) {
            return 0.0f;
        }
        float base = major
                ? (mini ? MINI_MAJOR_CASING_WIDTH : MAJOR_CASING_WIDTH)
                : (mini ? MINI_MINOR_CASING_WIDTH : MINOR_CASING_WIDTH);
        if (!liveLod()) {
            return base;
        }
        float target = major ? LIVE_LOD_MAJOR_CASING_WIDTH : LIVE_LOD_MINOR_CASING_WIDTH;
        return target + (base - target) * lodFactor();
    }

    private float roadFillPixels(boolean major) {
        float base = major
                ? (mini ? MINI_MAJOR_FILL_WIDTH : MAJOR_FILL_WIDTH)
                : (mini ? MINI_MINOR_FILL_WIDTH : MINOR_FILL_WIDTH);
        if (!liveLod()) {
            return base;
        }
        float target = major ? LIVE_LOD_MAJOR_FILL_WIDTH : LIVE_LOD_MINOR_FILL_WIDTH;
        return target + (base - target) * lodFactor();
    }

    private boolean liveLod() {
        return session.worldFog() != null;
    }

    private float lodFactor() {
        double normalised = Math.min(1.0, Math.max(0.0, scale / LIVE_LOD_MAX_SCALE));
        double smooth = normalised * normalised * (3.0 - 2.0 * normalised);
        return (float) smooth;
    }

    private boolean strokeRoad(RoadShape road, float width, Paint paint) {
        if (road.broken) {
            return false;
        }
        try {
            renderer.strokePolyline(road.points, width, paint);
            return true;
        } catch (IllegalArgumentException exception) {
            road.broken = true;
            LOGGER.warn("Skipping invalid map road at ({}, {}): {}",
                    road.minX, road.minY, exception.getMessage(), exception);
            return false;
        }
    }

    private void drawRoute() {
        List<MapScene.Point> route = session.routeSnapshot();
        if (route != routeSource) {
            routeSource = route;
            routeShape = createRouteShape(route);
        }
        RouteShape shape = routeShape;
        if (shape == null) {
            return;
        }
        if (!intersectsVisible(shape.minX, shape.minY, shape.maxX, shape.maxY)) {
            return;
        }
        float casingWidth = worldWidth(mini ? MINI_ROUTE_CASING_WIDTH : ROUTE_CASING_WIDTH);
        float fillWidth = worldWidth(mini ? MINI_ROUTE_FILL_WIDTH : ROUTE_FILL_WIDTH);
        try {
            if (casingWidth > 0.0f) {
                renderer.strokePolyline(shape.points, casingWidth, palette.routeCasing());
            }
            if (fillWidth > 0.0f) {
                renderer.strokePolyline(shape.points, fillWidth, palette.route());
            }
        } catch (IllegalArgumentException exception) {
            if (!routeFailureLogged) {
                routeFailureLogged = true;
                LOGGER.warn("Skipping invalid map route at ({}, {}): {}",
                        shape.minX, shape.minY, exception.getMessage(), exception);
            }
        }
    }

    private static RouteShape createRouteShape(List<MapScene.Point> source) {
        if (source == null || source.size() < 2) {
            return null;
        }
        List<Point> points = new ArrayList<>(source.size());
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (MapScene.Point sourcePoint : source) {
            if (!isFinite(sourcePoint)) {
                return null;
            }
            float x = (float) sourcePoint.x();
            float y = (float) sourcePoint.y();
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                return null;
            }
            points.add(new Point(x, y));
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        if (!hasTwoDistinct(points)) {
            return null;
        }
        removeCollinearPoints(points);
        return new RouteShape(points, minX, minY, maxX, maxY);
    }

    private void drawTrail() {
        MapJournal journal = session.journal();
        if (journal == null) {
            return;
        }
        if (journal.heat()) {
            drawHeat(journal);
            return;
        }
        List<MapScene.Point> trail = journal.trail();
        if (trail == null || trail.size() < 2) {
            return;
        }
        syncTrailCache(trail);
        float width = worldWidth(mini ? MINI_TRAIL_WIDTH : TRAIL_WIDTH);
        if (!(width > 0.0f)) {
            return;
        }
        overlayBuffer.clear();
        for (int index = 1; index < trailSource.size(); index++) {
            MapScene.Point previousWorld = trailSource.get(index - 1);
            MapScene.Point currentWorld = trailSource.get(index);
            Point previous = trailPoints.get(index - 1);
            Point current = trailPoints.get(index);
            if (!overlaySegmentAllowed(previousWorld, currentWorld, previous, current)
                    || !session.known(previousWorld) || !session.known(currentWorld)
                    || Math.hypot(currentWorld.x() - previousWorld.x(),
                            currentWorld.y() - previousWorld.y()) > TRAIL_MAX_GAP) {
                flushOverlayBuffer(width, TRAIL_STROKE);
                continue;
            }
            appendOverlaySegment(previous, current, width, TRAIL_STROKE);
        }
        flushOverlayBuffer(width, TRAIL_STROKE);
    }

    private void drawHeat(MapJournal journal) {
        Map<MapScene.Point, Integer> heatmap = journal.heatmap();
        if (heatmap == null || heatmap.isEmpty()) {
            return;
        }
        syncHeatCache(heatmap);
        for (HeatBlock block : heatBlocks) {
            if (!intersectsRectViewport(block.rect) || !session.known(block.center)) {
                continue;
            }
            float ratio = heatMax > 0 ? (float) block.count / heatMax : 0.0f;
            int bucket = Math.min(HEAT_FILLS.length - 1,
                    (int) (ratio * HEAT_FILLS.length));
            renderer.fillRect(block.rect, HEAT_FILLS[bucket]);
        }
    }

    private void drawDrawings() {
        MapJournal journal = session.journal();
        if (journal == null) {
            return;
        }
        drawStrokes(journal.strokes());
        drawRuler(journal.ruler());
    }

    private void drawStrokes(List<List<MapScene.Point>> strokes) {
        if (strokes == null || strokes.isEmpty()) {
            return;
        }
        syncStrokesCache(strokes);
        float width = worldWidth(mini ? MINI_DRAWING_WIDTH : DRAWING_WIDTH);
        if (!(width > 0.0f)) {
            return;
        }
        for (int strokeIndex = 0; strokeIndex < strokesSource.size(); strokeIndex++) {
            List<MapScene.Point> source = strokesSource.get(strokeIndex);
            List<Point> points = strokesPoints.get(strokeIndex);
            if (source.size() < 2 || points.size() != source.size()) {
                continue;
            }
            overlayBuffer.clear();
            for (int index = 1; index < source.size(); index++) {
                MapScene.Point previousWorld = source.get(index - 1);
                MapScene.Point currentWorld = source.get(index);
                Point previous = points.get(index - 1);
                Point current = points.get(index);
                if (!overlaySegmentAllowed(previousWorld, currentWorld, previous, current)) {
                    flushOverlayBuffer(width, DRAWING_STROKE);
                    continue;
                }
                appendOverlaySegment(previous, current, width, DRAWING_STROKE);
            }
            flushOverlayBuffer(width, DRAWING_STROKE);
        }
    }

    private void drawRuler(List<MapScene.Point> ruler) {
        if (ruler == null || ruler.isEmpty()) {
            return;
        }
        syncRulerCache(ruler);
        float lineWidth = worldWidth(mini ? MINI_RULER_LINE_WIDTH : RULER_LINE_WIDTH);
        float vertexRadius = worldWidth(mini ? MINI_RULER_VERTEX_RADIUS : RULER_VERTEX_RADIUS);
        float outlineWidth = worldWidth(RULER_VERTEX_OUTLINE);
        if (!(lineWidth > 0.0f) || !(vertexRadius > 0.0f) || !(outlineWidth > 0.0f)) {
            return;
        }
        overlayBuffer.clear();
        for (int index = 1; index < rulerSource.size(); index++) {
            MapScene.Point previousWorld = rulerSource.get(index - 1);
            MapScene.Point currentWorld = rulerSource.get(index);
            Point previous = rulerPoints.get(index - 1);
            Point current = rulerPoints.get(index);
            if (!overlaySegmentAllowed(previousWorld, currentWorld, previous, current)) {
                flushOverlayBuffer(lineWidth, RULER_STROKE);
                continue;
            }
            appendOverlaySegment(previous, current, lineWidth, RULER_STROKE);
        }
        flushOverlayBuffer(lineWidth, RULER_STROKE);
        Paint outline = palette.markerOutline();
        for (int index = 0; index < rulerSource.size(); index++) {
            MapScene.Point world = rulerSource.get(index);
            Point point = rulerPoints.get(index);
            if (point == null || !isFinite(world)
                    || !pointIntersectsViewport(point, vertexRadius)) {
                continue;
            }
            try {
                renderer.fillCircle(point, vertexRadius, RULER_STROKE);
                renderer.strokeCircle(point, vertexRadius, outlineWidth, outline);
            } catch (IllegalArgumentException exception) {
                logOverlayFailure(exception);
            }
        }
    }

    private void appendOverlaySegment(Point previous, Point current,
                                      float width, Paint paint) {
        if (overlayBuffer.isEmpty()
                || !overlayBuffer.get(overlayBuffer.size() - 1).equals(previous)) {
            flushOverlayBuffer(width, paint);
            overlayBuffer.add(previous);
        }
        overlayBuffer.add(current);
    }

    private void flushOverlayBuffer(float width, Paint paint) {
        if (overlayBuffer.size() >= 2) {
            try {
                renderer.strokePolyline(overlayBuffer, width, paint);
            } catch (IllegalArgumentException exception) {
                logOverlayFailure(exception);
            }
        }
        overlayBuffer.clear();
    }

    private void logOverlayFailure(IllegalArgumentException exception) {
        if (overlayFailureLogged) {
            return;
        }
        overlayFailureLogged = true;
        LOGGER.warn("Skipping invalid journal overlay: {}",
                exception.getMessage(), exception);
    }

    private boolean overlaySegmentAllowed(MapScene.Point previousWorld, MapScene.Point currentWorld,
                                          Point previous, Point current) {
        if (previous == null || current == null
                || !isFinite(previousWorld) || !isFinite(currentWorld)) {
            return false;
        }
        return segmentIntersectsViewport(previous, current);
    }

    private boolean segmentIntersectsViewport(Point start, Point end) {
        float minX = Math.min(start.x(), end.x());
        float maxX = Math.max(start.x(), end.x());
        float minY = Math.min(start.y(), end.y());
        float maxY = Math.max(start.y(), end.y());
        return maxX >= worldLeft && minX <= worldRight
                && maxY >= worldTop && minY <= worldBottom;
    }

    private boolean pointIntersectsViewport(Point point, float margin) {
        return point.x() + margin >= worldLeft && point.x() - margin <= worldRight
                && point.y() + margin >= worldTop && point.y() - margin <= worldBottom;
    }

    private boolean intersectsRectViewport(Rect rect) {
        return rect.right() >= worldLeft && rect.x() <= worldRight
                && rect.bottom() >= worldTop && rect.y() <= worldBottom;
    }

    private void syncTrailCache(List<MapScene.Point> source) {
        if (source.equals(trailSource)) {
            return;
        }
        trailSource = new ArrayList<>(source);
        trailPoints = convertPoints(source);
    }

    private void syncHeatCache(Map<MapScene.Point, Integer> source) {
        if (source.equals(heatSource)) {
            return;
        }
        Map<MapScene.Point, Integer> copied = new HashMap<>(source);
        List<HeatBlock> blocks = new ArrayList<>();
        int max = 0;
        for (Map.Entry<MapScene.Point, Integer> entry : source.entrySet()) {
            MapScene.Point center = entry.getKey();
            Integer value = entry.getValue();
            if (!isFinite(center) || value == null || value <= 0) {
                continue;
            }
            float x = (float) (center.x() - HEAT_BLOCK_SIZE * 0.5);
            float y = (float) (center.y() - HEAT_BLOCK_SIZE * 0.5);
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                continue;
            }
            Rect rect = new Rect(x, y, HEAT_BLOCK_SIZE, HEAT_BLOCK_SIZE);
            blocks.add(new HeatBlock(center, rect, value));
            if (value > max) {
                max = value;
            }
        }
        heatSource = copied;
        heatBlocks = blocks;
        heatMax = max;
    }

    private void syncStrokesCache(List<List<MapScene.Point>> source) {
        if (source.equals(strokesSource)) {
            return;
        }
        List<List<MapScene.Point>> copied = new ArrayList<>(source.size());
        List<List<Point>> converted = new ArrayList<>(source.size());
        for (List<MapScene.Point> stroke : source) {
            if (stroke == null) {
                copied.add(List.of());
                converted.add(List.of());
                continue;
            }
            copied.add(new ArrayList<>(stroke));
            converted.add(convertPoints(stroke));
        }
        strokesSource = copied;
        strokesPoints = converted;
    }

    private void syncRulerCache(List<MapScene.Point> source) {
        if (source.equals(rulerSource)) {
            return;
        }
        rulerSource = new ArrayList<>(source);
        rulerPoints = convertPoints(source);
    }

    private static List<Point> convertPoints(List<MapScene.Point> source) {
        List<Point> converted = new ArrayList<>(source.size());
        for (MapScene.Point point : source) {
            if (!isFinite(point)) {
                converted.add(null);
                continue;
            }
            float x = (float) point.x();
            float y = (float) point.y();
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                converted.add(null);
            } else {
                converted.add(new Point(x, y));
            }
        }
        return converted;
    }

    private void drawStopMarkers() {
        List<MapScene.Point> stops = session.stops();
        if (stops == null || stops.isEmpty()) {
            return;
        }
        float radius = mini ? MINI_STOP_RADIUS : STOP_RADIUS;
        float outline = mini ? 1.2f : STOP_OUTLINE;
        double margin = radius + outline + 2.0;
        Paint outlinePaint = palette.markerOutline();
        for (int index = 0; index < stops.size(); index++) {
            MapScene.Point stop = stops.get(index);
            if (!isFinite(stop) || !session.routeThroughFog() && !session.known(stop)) {
                continue;
            }
            double screenX = centerX + camera.screenX(stop.x(), stop.y());
            double screenY = centerY + camera.screenY(stop.x(), stop.y());
            if (!inScreenBounds(screenX, screenY, margin)) {
                continue;
            }
            float x = (float) screenX;
            float y = (float) screenY;
            Point center = new Point(x, y);
            drawDisc(center, radius, outline, STOP_FILL, outlinePaint);
            if (font != null) {
                String label = Integer.toString(index + 1);
                Size size = font.measure(label);
                renderer.text(font, label, x - size.width() * 0.5f,
                        y - size.height() * 0.5f, STOP_TEXT);
            }
            float box = radius + outline;
            reserve(x - box - 1.0f, y - box - 1.0f,
                    box * 2.0f + 2.0f, box * 2.0f + 2.0f);
        }
    }

    private void drawOverlay() {
        occupiedCount = 0;
        localArrow = null;
        boolean placesVisible = session.visible(MapSession.Layer.PLACES);
        boolean playersVisible = session.visible(MapSession.Layer.PLAYERS);
        boolean pinsVisible = session.visible(MapSession.Layer.PINS);

        if (placesVisible) {
            drawPlaceMarkers();
        }
        if (playersVisible) {
            drawPeopleMarkers();
        }
        if (pinsVisible) {
            drawPinMarkers();
        }
        if (session.visible(MapSession.Layer.ROUTE)) {
            drawStopMarkers();
        }

        if (font == null || mini) {
            return;
        }
        if (pinsVisible) {
            drawPinLabels();
        }
        if (placesVisible) {
            drawPlaceLabels();
        }
        if (playersVisible) {
            drawPeopleLabels();
        }
        if (session.visible(MapSession.Layer.STREETS)
                && session.visible(MapSession.Layer.ROADS)) {
            drawStreetLabels();
        }
    }

    private void drawPlaceMarkers() {
        float radius = placeRadius();
        float outline = placeOutline();
        double margin = radius + 2.0;
        for (PlaceShape place : places) {
            if (!session.known(place.anchor)) {
                continue;
            }
            double screenX = centerX + camera.screenX(place.anchor.x(), place.anchor.y());
            double screenY = centerY + camera.screenY(place.anchor.x(), place.anchor.y());
            if (!inScreenBounds(screenX, screenY, margin)) {
                continue;
            }
            float x = (float) screenX;
            float y = (float) screenY;
            Point center = new Point(x, y);
            drawDisc(center, radius, outline, palette.paint(place.kind), palette.markerOutline());
            reserve(x - radius - 1.0f, y - radius - 1.0f, radius * 2.0f + 2.0f, radius * 2.0f + 2.0f);
        }
    }

    private float placeRadius() {
        float radius = mini ? MINI_PLACE_RADIUS : PLACE_RADIUS;
        if (!liveLod()) {
            return radius;
        }
        return radius + (1.0f - lodFactor()) * LIVE_LOD_PLACE_RADIUS_BOOST;
    }

    private float placeOutline() {
        float outline = mini ? 0.8f : 1.2f;
        if (!liveLod()) {
            return outline;
        }
        return outline + (1.0f - lodFactor()) * LIVE_LOD_PLACE_OUTLINE_BOOST;
    }

    void motion(MapScene.Person person) {
        motion = person;
    }

    private void drawPeopleMarkers() {
        double camAngle = camera.angle();
        float arrowSize = mini ? MINI_LOCAL_ARROW_SIZE : LOCAL_ARROW_SIZE;
        float dotRadius = mini ? MINI_FRIEND_RADIUS : FRIEND_RADIUS;
        for (PersonShape person : people) {
            if (!person.local && !session.known(person.anchor)) {
                continue;
            }
            MapScene.Point point = person.local && motion != null ? motion.point() : person.anchor;
            double screenX = centerX + camera.screenX(point.x(), point.y());
            double screenY = centerY + camera.screenY(point.x(), point.y());
            double margin = (person.local ? arrowSize : dotRadius) + 2.0;
            if (!inScreenBounds(screenX, screenY, margin)) {
                continue;
            }
            float x = (float) screenX;
            float y = (float) screenY;
            if (person.local) {
                localArrow = new Point(x, y);
                localAngle = (float) ((motion == null ? person.heading : motion.heading()) + camAngle);
                reserve(x - arrowSize - 2.0f, y - arrowSize - 2.0f,
                        arrowSize * 2.0f + 4.0f, arrowSize * 2.0f + 4.0f);
            } else {
                Point center = new Point(x, y);
                drawDisc(center, dotRadius, mini ? 1.0f : 1.4f, palette.playerRemote(), palette.markerOutline());
                reserve(x - dotRadius - 1.0f, y - dotRadius - 1.0f,
                        dotRadius * 2.0f + 2.0f, dotRadius * 2.0f + 2.0f);
            }
        }
    }

    private void drawPinMarkers() {
        List<MapSession.Pin> pins = session.pins();
        if (pins == null) {
            return;
        }
        float bodyRadius = mini ? MINI_PIN_RADIUS : PIN_RADIUS;
        float outline = mini ? 1.2f : 1.6f;
        float outerRadius = bodyRadius + outline;
        double margin = outerRadius * 3.2 + 4.0;
        for (MapSession.Pin pin : pins) {
            if (pin == null || !isFinite(pin.point())) {
                continue;
            }
            MapScene.Point point = pin.point();
            double screenX = centerX + camera.screenX(point.x(), point.y());
            double screenY = centerY + camera.screenY(point.x(), point.y());
            if (!inScreenBounds(screenX, screenY, margin)) {
                continue;
            }
            float x = (float) screenX;
            float y = (float) screenY;
            drawTeardrop(x, y, bodyRadius, outline, pin.category());
            float totalHeight = outerRadius * PIN_TOTAL_RATIO;
            reserve(x - outerRadius - 1.0f, y - totalHeight - 1.0f,
                    outerRadius * 2.0f + 2.0f, totalHeight + 2.0f);
        }
    }

    private void drawTeardrop(float anchorX, float anchorY, float radius, float outline,
                              MapSession.Category category) {
        float outer = radius + outline;
        float centerY = anchorY - outer * PIN_TOTAL_RATIO / 2f;
        float side = outer * 32f / 12f;
        Color border = palette.markerOutline().colorAt(new Point(anchorX, centerY));
        art.marker(renderer, MarkerMask.PIN, anchorX, centerY + 1f, side + 2f, MARKER_SHADOW);
        art.marker(renderer, MarkerMask.PIN, anchorX, centerY, side, border);
        art.marker(renderer, MarkerMask.PIN, anchorX, centerY, radius * 32f / 12f, MapExtras.color(category));
        art.disc(renderer, new Point(anchorX, centerY - outer / 4f), radius * 0.34f, border);
    }

    void drawVehicle(Point center, float angle, float size, Paint fill) {
        art.car(renderer, center, angle, size * 2f, palette.markerOutline().colorAt(center), fill.colorAt(center));
    }

    void drawDiamond(Point center, float size, float outline, Paint fill) {
        float side = size * 32f / 15f;
        art.marker(renderer, MarkerMask.DIAMOND, center.x(), center.y(), side + outline * 2f,
                palette.markerOutline().colorAt(center));
        art.marker(renderer, MarkerMask.DIAMOND, center.x(), center.y(), side - outline, fill.colorAt(center));
    }

    void drawDisc(Point center, float radius, float outline, Paint fill, Paint edge) {
        art.disc(renderer, center, radius + outline / 2f, edge.colorAt(center));
        art.disc(renderer, center, radius - outline / 2f, fill.colorAt(center));
    }

    private void drawPinLabels() {
        List<MapSession.Pin> pins = session.pins();
        if (pins == null) {
            return;
        }
        float outerRadius = PIN_RADIUS + 1.6f;
        double margin = outerRadius * 3.2 + 4.0;
        for (MapSession.Pin pin : pins) {
            if (pin == null || !isFinite(pin.point())) {
                continue;
            }
            String name = normalizeName(session.pinLabel(pin));
            if (name == null) {
                continue;
            }
            MapScene.Point point = pin.point();
            double screenX = centerX + camera.screenX(point.x(), point.y());
            double screenY = centerY + camera.screenY(point.x(), point.y());
            if (!inScreenBounds(screenX, screenY, margin)) {
                continue;
            }
            Size size = font.measure(name);
            float width = size.width();
            float height = size.height();
            float x = (float) screenX - width * 0.5f;
            float y = (float) screenY + 4.0f;
            if (tryReserveLabel(x, y, width, height)) {
                drawTextWithHalo(name, x, y);
            }
        }
    }

    private void drawPlaceLabels() {
        float radius = placeRadius();
        float gap = radius + 4.0f;
        for (PlaceShape place : places) {
            if (place.name == null || !session.known(place.anchor)) {
                continue;
            }
            double screenX = centerX + camera.screenX(place.anchor.x(), place.anchor.y());
            double screenY = centerY + camera.screenY(place.anchor.x(), place.anchor.y());
            if (!inScreenBounds(screenX, screenY, radius + 2.0)) {
                continue;
            }
            Size size = font.measure(place.name);
            float width = size.width();
            float height = size.height();
            float y = (float) screenY - height * 0.5f;
            float right = (float) screenX + gap;
            if (tryReserveLabel(right, y, width, height)) {
                drawTextWithHalo(place.name, right, y);
                continue;
            }
            float left = (float) screenX - gap - width;
            if (tryReserveLabel(left, y, width, height)) {
                drawTextWithHalo(place.name, left, y);
            }
        }
    }

    private void drawPeopleLabels() {
        for (PersonShape person : people) {
            if (person.local || person.name == null || !session.known(person.anchor)) {
                continue;
            }
            double screenX = centerX + camera.screenX(person.anchor.x(), person.anchor.y());
            double screenY = centerY + camera.screenY(person.anchor.x(), person.anchor.y());
            if (!inScreenBounds(screenX, screenY, FRIEND_RADIUS + 2.0)) {
                continue;
            }
            Size size = font.measure(person.name);
            float width = size.width();
            float height = size.height();
            float y = (float) screenY - height * 0.5f;
            float right = (float) screenX + FRIEND_RADIUS + 4.0f;
            if (tryReserveLabel(right, y, width, height)) {
                drawTextWithHalo(person.name, right, y);
                continue;
            }
            float left = (float) screenX - FRIEND_RADIUS - 4.0f - width;
            if (tryReserveLabel(left, y, width, height)) {
                drawTextWithHalo(person.name, left, y);
            }
        }
    }

    private void drawStreetLabels() {
        for (RoadShape road : roadBuffer) {
            if (road.broken || road.name == null || !session.known(road.anchor)) {
                continue;
            }
            String text;
            if (road.major) {
                if (scale < MAJOR_LABEL_MIN_SCALE) {
                    continue;
                }
                text = road.spacedName != null && scale >= SPACED_LABEL_MIN_SCALE
                        ? road.spacedName
                        : road.name;
            } else {
                if (scale < MINOR_LABEL_MIN_SCALE) {
                    continue;
                }
                text = road.name;
            }
            if (road.segmentLength * scale < STREET_SEGMENT_MIN_PIXELS) {
                continue;
            }
            double screenX = centerX + camera.screenX(road.anchor.x(), road.anchor.y());
            double screenY = centerY + camera.screenY(road.anchor.x(), road.anchor.y());
            if (!inScreenBounds(screenX, screenY, 0.0)) {
                continue;
            }
            Size size = font.measure(text);
            float width = size.width();
            float height = size.height();
            float x = (float) (screenX - width * 0.5f);
            float y = (float) (screenY - height * 0.5f);
            if (tryReserveLabel(x, y, width, height)) {
                drawTextWithHalo(text, x, y);
            }
        }
    }

    private void drawTextWithHalo(String text, float x, float y) {
        Color halo = palette.halo();
        renderer.text(font, text, x - 1.0f, y, halo);
        renderer.text(font, text, x + 1.0f, y, halo);
        renderer.text(font, text, x, y - 1.0f, halo);
        renderer.text(font, text, x, y + 1.0f, halo);
        renderer.text(font, text, x, y, palette.label());
    }

    boolean tryReserveLabel(float x, float y, float width, float height) {
        if (!Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(width) || !Float.isFinite(height)) {
            return false;
        }
        float paddedX = x - LABEL_PADDING;
        float paddedY = y - 1.0f;
        float paddedWidth = width + LABEL_PADDING * 2.0f;
        float paddedHeight = height + 2.0f;
        float paddedRight = paddedX + paddedWidth;
        float paddedBottom = paddedY + paddedHeight;
        if (!Float.isFinite(paddedX) || !Float.isFinite(paddedY)
                || !Float.isFinite(paddedRight) || !Float.isFinite(paddedBottom)) {
            return false;
        }
        if (paddedX < boundsLeft || paddedY < boundsTop
                || paddedRight > boundsRight || paddedBottom > boundsBottom) {
            return false;
        }
        for (int index = 0; index < occupiedCount; index++) {
            int offset = index * 4;
            float otherX = occupied[offset];
            float otherY = occupied[offset + 1];
            float otherWidth = occupied[offset + 2];
            float otherHeight = occupied[offset + 3];
            if (paddedX < otherX + otherWidth && paddedRight > otherX
                    && paddedY < otherY + otherHeight && paddedBottom > otherY) {
                return false;
            }
        }
        reserve(paddedX, paddedY, paddedWidth, paddedHeight);
        return true;
    }

    private void reserve(float x, float y, float width, float height) {
        int required = (occupiedCount + 1) * 4;
        if (required > occupied.length) {
            occupied = Arrays.copyOf(occupied, Math.max(required, occupied.length * 2));
        }
        int offset = occupiedCount * 4;
        occupied[offset] = x;
        occupied[offset + 1] = y;
        occupied[offset + 2] = width;
        occupied[offset + 3] = height;
        occupiedCount++;
    }

    private boolean inScreenBounds(double screenX, double screenY, double margin) {
        return Double.isFinite(screenX) && Double.isFinite(screenY)
                && screenX >= boundsLeft - margin && screenX <= boundsRight + margin
                && screenY >= boundsTop - margin && screenY <= boundsBottom + margin;
    }

    private boolean intersectsVisible(float minX, float minY, float maxX, float maxY) {
        if (!intersectsViewport(minX, minY, maxX, maxY)) {
            return false;
        }
        return session.worldFog() == null
                || session.worldFog().intersectsKnown(minX, minY, maxX, maxY);
    }

    private boolean intersectsViewport(float minX, float minY, float maxX, float maxY) {
        return maxX >= worldLeft && minX <= worldRight && maxY >= worldTop && minY <= worldBottom;
    }

    private float worldWidth(float pixels) {
        double width = pixels / scale;
        if (!(width > 0.0) || width > Float.MAX_VALUE) {
            return 0.0f;
        }
        return (float) width;
    }

    private void addAreas(List<MapScene.Area> areas) {
        for (MapScene.Area area : nonNull(areas)) {
            if (area == null) {
                continue;
            }
            MapScene.Kind kind = area.kind();
            Shape shape = createShape(kind, area.points());
            if (shape == null) {
                continue;
            }
            switch (kind) {
                case WATER, FOREST, PARK -> terrain.add(shape);
                case HOUSE, SHOP, CIVIC, INDUSTRY -> buildings.add(shape);
                case ROAD, HIGHWAY -> roadPolygons.add(shape);
                case FOG -> fog.add(shape);
                default -> {
                    // Unknown kinds are not drawn.
                }
            }
        }
    }

    private void addRoads(List<MapScene.Road> source) {
        for (MapScene.Road road : nonNull(source)) {
            if (road == null || road.points() == null) {
                continue;
            }
            List<MapScene.Point> sourcePoints = road.points();
            List<Point> points = new ArrayList<>(sourcePoints.size());
            float minX = Float.POSITIVE_INFINITY;
            float minY = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY;
            float maxY = Float.NEGATIVE_INFINITY;
            boolean valid = true;
            for (MapScene.Point sourcePoint : sourcePoints) {
                if (!isFinite(sourcePoint)) {
                    valid = false;
                    break;
                }
                float x = (float) sourcePoint.x();
                float y = (float) sourcePoint.y();
                if (!Float.isFinite(x) || !Float.isFinite(y)) {
                    valid = false;
                    break;
                }
                points.add(new Point(x, y));
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
            if (!valid || points.size() < 2 || !hasTwoDistinct(points)) {
                continue;
            }
            int segmentCount = sourcePoints.size() - 1;
            double middleIndex = (segmentCount - 1) * 0.5;
            double bestDistance = Double.POSITIVE_INFINITY;
            double bestLengthSquared = -1.0;
            double anchorX = 0.0;
            double anchorY = 0.0;
            for (int index = 1; index < sourcePoints.size(); index++) {
                MapScene.Point start = sourcePoints.get(index - 1);
                MapScene.Point end = sourcePoints.get(index);
                double dx = end.x() - start.x();
                double dy = end.y() - start.y();
                double lengthSquared = dx * dx + dy * dy;
                if (!(lengthSquared > 0.0)) {
                    continue;
                }
                double distance = Math.abs((index - 1) - middleIndex);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestLengthSquared = lengthSquared;
                    anchorX = (start.x() + end.x()) * 0.5;
                    anchorY = (start.y() + end.y()) * 0.5;
                }
            }
            if (!(bestLengthSquared > 0.0)) {
                continue;
            }
            removeCollinearPoints(points);
            String name = normalizeName(road.name());
            String spacedName = road.major() && name != null ? spaceOut(name) : null;
            MapScene.Point anchor = new MapScene.Point(anchorX, anchorY);
            roads.add(new RoadShape(name, spacedName, road.major(), points,
                    minX, minY, maxX, maxY, anchor, Math.sqrt(bestLengthSquared)));
        }
    }

    private static void removeCollinearPoints(List<Point> points) {
        if (points.size() < 3) {
            return;
        }
        int write = 1;
        for (int read = 1; read < points.size() - 1; read++) {
            Point previous = points.get(write - 1);
            Point current = points.get(read);
            Point next = points.get(read + 1);
            if (isStraightContinuation(previous, current, next)) {
                continue;
            }
            points.set(write++, current);
        }
        points.set(write++, points.get(points.size() - 1));
        while (points.size() > write) {
            points.remove(points.size() - 1);
        }
    }

    private static boolean isStraightContinuation(Point previous, Point current, Point next) {
        double ux = (double) current.x() - previous.x();
        double uy = (double) current.y() - previous.y();
        double vx = (double) next.x() - current.x();
        double vy = (double) next.y() - current.y();
        return ux * vy - uy * vx == 0.0 && ux * vx + uy * vy > 0.0;
    }

    private void addPlaces(List<MapScene.Place> source) {
        for (MapScene.Place place : nonNull(source)) {
            if (place == null || !isFinite(place.point())) {
                continue;
            }
            places.add(new PlaceShape(normalizeName(place.name()), place.kind(), place.point()));
        }
    }

    private void addPeople(List<MapScene.Person> source) {
        for (MapScene.Person person : nonNull(source)) {
            if (person == null || !isFinite(person.point())) {
                continue;
            }
            double heading = Double.isFinite(person.heading()) ? person.heading() : 0.0;
            people.add(new PersonShape(normalizeName(person.name()), person.point(),
                    heading, person.local()));
        }
    }

    private static Shape createShape(MapScene.Kind kind, List<MapScene.Point> source) {
        if (kind == null || source == null || source.size() < 3) {
            return null;
        }
        List<Point> points = new ArrayList<>(source.size());
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (MapScene.Point sourcePoint : source) {
            if (!isFinite(sourcePoint)) {
                return null;
            }
            float x = (float) sourcePoint.x();
            float y = (float) sourcePoint.y();
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                return null;
            }
            Point point = new Point(x, y);
            if (!points.isEmpty() && points.get(points.size() - 1).equals(point)) {
                continue;
            }
            points.add(point);
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        while (points.size() > 1 && points.get(points.size() - 1).equals(points.get(0))) {
            points.remove(points.size() - 1);
        }
        if (points.size() < 3 || maxX <= minX || maxY <= minY || !hasThreeDistinct(points)) {
            return null;
        }
        return new Shape(kind, points, minX, minY, maxX, maxY);
    }

    private static boolean isFinite(MapScene.Point point) {
        return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y());
    }

    private static boolean hasTwoDistinct(List<Point> points) {
        Point first = points.get(0);
        for (int index = 1; index < points.size(); index++) {
            if (!points.get(index).equals(first)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasThreeDistinct(List<Point> points) {
        Point first = points.get(0);
        Point second = null;
        for (int index = 1; index < points.size(); index++) {
            Point candidate = points.get(index);
            if (candidate.equals(first)) {
                continue;
            }
            if (second == null) {
                second = candidate;
            } else if (!candidate.equals(second)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeName(String name) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String spaceOut(String name) {
        StringBuilder builder = new StringBuilder(name.length() * 2);
        for (int index = 0; index < name.length(); index++) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(name.charAt(index));
        }
        return builder.toString();
    }

    private static <T> List<T> nonNull(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static Rect rectangleOf(List<Point> points, float minX, float minY,
                                    float maxX, float maxY) {
        if (points.size() != 4 || !(maxX > minX) || !(maxY > minY)) {
            return null;
        }
        boolean previousHorizontal = false;
        for (int index = 0; index < 4; index++) {
            Point start = points.get(index);
            Point end = points.get((index + 1) & 3);
            float startX = start.x();
            float startY = start.y();
            float endX = end.x();
            float endY = end.y();
            boolean horizontal = startY == endY && startX != endX;
            boolean vertical = startX == endX && startY != endY;
            if (horizontal == vertical) {
                return null;
            }
            if (index > 0 && horizontal == previousHorizontal) {
                return null;
            }
            previousHorizontal = horizontal;
        }
        return new Rect(minX, minY, maxX - minX, maxY - minY);
    }

    /**
     * Preprojected polygon with world-space bounds.
     */
    private static final class HeatBlock {
        private final MapScene.Point center;
        private final Rect rect;
        private final int count;

        private HeatBlock(MapScene.Point center, Rect rect, int count) {
            this.center = center;
            this.rect = rect;
            this.count = count;
        }
    }

    private static final class Shape {
        private final MapScene.Kind kind;
        private final List<Point> points;
        private final float minX;
        private final float minY;
        private final float maxX;
        private final float maxY;
        private final Rect fillRect;
        private boolean fillBroken;
        private boolean strokeBroken;
        private boolean failureLogged;
        private boolean trianglesTried;
        private List<MeshVertex> triangles;
        private Color triangleColor;

        private Shape(MapScene.Kind kind, List<Point> points,
                      float minX, float minY, float maxX, float maxY) {
            this.kind = kind;
            this.points = points;
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
            this.fillRect = rectangleOf(points, minX, minY, maxX, maxY);
        }
    }

    /**
     * Preprojected road polyline with its longest-segment label anchor.
     */
    private static final class RoadShape {
        private final String name;
        private final String spacedName;
        private final boolean major;
        private final List<Point> points;
        private final float minX;
        private final float minY;
        private final float maxX;
        private final float maxY;
        private final MapScene.Point anchor;
        private final double segmentLength;
        private boolean broken;

        private RoadShape(String name, String spacedName, boolean major, List<Point> points,
                          float minX, float minY, float maxX, float maxY,
                          MapScene.Point anchor, double segmentLength) {
            this.name = name;
            this.spacedName = spacedName;
            this.major = major;
            this.points = points;
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
            this.anchor = anchor;
            this.segmentLength = segmentLength;
        }
    }

    /**
     * Preprojected route polyline with world-space bounds.
     */
    private static final class RouteShape {
        private final List<Point> points;
        private final float minX;
        private final float minY;
        private final float maxX;
        private final float maxY;

        private RouteShape(List<Point> points, float minX, float minY, float maxX, float maxY) {
            this.points = points;
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
        }
    }

    /**
     * Preprojected point of interest.
     */
    private static final class PlaceShape {
        private final String name;
        private final MapScene.Kind kind;
        private final MapScene.Point anchor;

        private PlaceShape(String name, MapScene.Kind kind, MapScene.Point anchor) {
            this.name = name;
            this.kind = kind;
            this.anchor = anchor;
        }
    }

    /**
     * Preprojected person marker.
     */
    private static final class PersonShape {
        private final String name;
        private final MapScene.Point anchor;
        private final double heading;
        private final boolean local;

        private PersonShape(String name, MapScene.Point anchor, double heading, boolean local) {
            this.name = name;
            this.anchor = anchor;
            this.heading = heading;
            this.local = local;
        }
    }
}
