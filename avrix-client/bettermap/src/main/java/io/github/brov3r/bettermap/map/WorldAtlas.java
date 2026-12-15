package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Place;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import zombie.Lua.LuaManager;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.iso.MapFiles;
import zombie.worldMap.WorldMap;
import zombie.worldMap.WorldMapCell;
import zombie.worldMap.WorldMapData;
import zombie.worldMap.WorldMapFeature;
import zombie.worldMap.WorldMapGeometry;
import zombie.worldMap.WorldMapPoints;
import zombie.worldMap.streets.WorldMapStreet;

/**
 * Owns game world-map data and converts it into immutable scene snapshots.
 * <p>
 * Instances must be created and used on the game thread only after the {@code OnGameStart} event.
 */
final class WorldAtlas {
    private static final int CELL_SIZE = 256;
    private static final int MAX_CELL_SPAN = 13;
    private static final int MAX_OVERVIEW_CELL_SPAN = 128;
    private static final int OVERVIEW_CELLS_PER_CALL = 256;
    private static final int MAX_CACHED_CELLS = 256;
    private static final int MAJOR_STREET_WIDTH = 10;
    private static final int EXCLUSION_SIZE = 300;

    private final WorldMap worldMap = new WorldMap();
    private final Map<Long, CellContent> cellCache = new LinkedHashMap<>(16, 0.75f, true);
    private int readyCount = -1;
    private SnapshotKey lastKey;
    private MapScene lastScene;
    private List<StreetLine> streetCache;
    private OverviewState overviewState;
    private boolean closed;

    /**
     * Loads map and street data for every lot directory of the current world.
     */
    WorldAtlas() {
        IsoMetaGrid metaGrid = IsoWorld.instance.getMetaGrid();
        if (metaGrid == null) {
            return;
        }
        List<String> directories = metaGrid.getLotDirectories();
        if (directories == null) {
            return;
        }
        for (String directory : directories) {
            if (directory == null || directory.isBlank()) {
                continue;
            }
            addMapData(directory, "worldmap-forest.xml");
            addMapData(directory, "worldmap.xml");
            worldMap.endDirectoryData();
            addStreetData(directory);
        }
    }

    /**
     * Returns the scene snapshot for the requested inclusive cell region.
     * <p>
     * Requests wider than 13 cells in either axis are clamped. When the clamped region and the number
     * of ready map assets are unchanged, the previously built scene instance is returned.
     *
     * @param minCellX leftmost cell column, inclusive
     * @param minCellY topmost cell row, inclusive
     * @param maxCellX rightmost cell column, inclusive
     * @param maxCellY bottommost cell row, inclusive
     * @param people people markers to place in a newly built scene, or null for none
     * @return immutable scene snapshot, or null while no base map asset is ready or after close
     */
    MapScene snapshot(int minCellX, int minCellY, int maxCellX, int maxCellY,
            List<MapScene.Person> people) {
        if (closed) {
            return null;
        }
        int ready = refreshReadyState();
        if (ready == 0) {
            return null;
        }
        Region region = normalizeRegion(minCellX, minCellY, maxCellX, maxCellY, MAX_CELL_SPAN);
        SnapshotKey key = new SnapshotKey(region.minCellX(), region.minCellY(),
                region.maxCellX(), region.maxCellY(), ready);
        if (key.equals(lastKey) && lastScene != null) {
            return lastScene;
        }
        List<Area> areas = new ArrayList<>();
        List<Road> roads = new ArrayList<>();
        List<Place> places = new ArrayList<>();
        for (int cellY = region.minCellY(); cellY <= region.maxCellY(); cellY++) {
            for (int cellX = region.minCellX(); cellX <= region.maxCellX(); cellX++) {
                CellContent content = cellContent(cellX, cellY);
                areas.addAll(content.areas());
                roads.addAll(content.roads());
                places.addAll(content.places());
            }
        }
        roads.addAll(clippedStreets(region.minCellX(), region.minCellY(),
                region.maxCellX(), region.maxCellY()));
        MapScene scene = new MapScene(areas, roads, places, people == null ? List.of() : people);
        lastKey = key;
        lastScene = scene;
        return scene;
    }

    /**
     * Returns a lightweight far-zoom scene for the requested inclusive cell region.
     * <p>
     * The first requests return a cached streets-only scene while water polygons and places are
     * collected incrementally at most 256 cells per call. Once the whole region has been scanned,
     * the cached result is replaced once by the final water and place scene.
     *
     * @param minCellX leftmost cell column, inclusive
     * @param minCellY topmost cell row, inclusive
     * @param maxCellX rightmost cell column, inclusive
     * @param maxCellY bottommost cell row, inclusive
     * @param people people markers to include in the cached scene, or null for none
     * @return immutable scene snapshot, or null while no base map asset is ready or after close
     */
    MapScene overview(int minCellX, int minCellY, int maxCellX, int maxCellY,
            List<MapScene.Person> people) {
        if (closed) {
            return null;
        }
        int ready = refreshReadyState();
        if (ready == 0) {
            return null;
        }
        Region region = normalizeRegion(minCellX, minCellY, maxCellX, maxCellY, MAX_OVERVIEW_CELL_SPAN);
        OverviewState state = overviewState;
        if (state == null || !state.region.equals(region)) {
            List<Road> roads = List.copyOf(clippedStreets(region.minCellX(), region.minCellY(),
                    region.maxCellX(), region.maxCellY()));
            List<MapScene.Person> scenePeople = people == null ? List.of() : List.copyOf(people);
            state = new OverviewState(region, scenePeople, roads);
            overviewState = state;
        }
        if (state.finalScene != null) {
            return state.finalScene;
        }
        scanOverview(state);
        if (state.processedCells >= state.totalCells) {
            MapScene finalScene = new MapScene(state.waterAreas, state.roads, state.places, state.people);
            state.waterAreas.clear();
            state.places.clear();
            state.quickScene = null;
            state.finalScene = finalScene;
            return finalScene;
        }
        if (state.quickScene == null) {
            state.quickScene = new MapScene(List.of(), state.roads, List.of(), state.people);
        }
        return state.quickScene;
    }

    /**
     * Detaches map data observers and releases cached scene content.
     */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        worldMap.clearData();
        worldMap.clearStreetData();
        streetCache = null;
        clearSnapshotState();
        clearOverviewState();
        readyCount = -1;
    }

    private int refreshReadyState() {
        int ready = readyDataCount();
        if (ready != readyCount) {
            readyCount = ready;
            clearSnapshotState();
            clearOverviewState();
        }
        return ready;
    }

    private void clearSnapshotState() {
        cellCache.clear();
        lastKey = null;
        lastScene = null;
    }

    private void clearOverviewState() {
        overviewState = null;
    }

    private static Region normalizeRegion(int minCellX, int minCellY, int maxCellX, int maxCellY,
            int maxSpan) {
        int left = Math.min(minCellX, maxCellX);
        int right = Math.max(minCellX, maxCellX);
        int top = Math.min(minCellY, maxCellY);
        int bottom = Math.max(minCellY, maxCellY);
        if ((long) right - left + 1 > maxSpan) {
            right = left + maxSpan - 1;
        }
        if ((long) bottom - top + 1 > maxSpan) {
            bottom = top + maxSpan - 1;
        }
        return new Region(left, top, right, bottom);
    }

    private void scanOverview(OverviewState state) {
        int end = Math.min(state.processedCells + OVERVIEW_CELLS_PER_CALL, state.totalCells);
        while (state.processedCells < end) {
            int index = state.processedCells++;
            int cellX = state.region.minCellX() + index % state.width;
            int cellY = state.region.minCellY() + index / state.width;
            scanOverviewCell(cellX, cellY, state);
        }
    }

    private void scanOverviewCell(int cellX, int cellY, OverviewState state) {
        int dataCount = worldMap.getDataCount();
        for (int i = 0; i < dataCount; i++) {
            WorldMapData data = worldMap.getDataByIndex(i);
            if (data == null || !data.isReady() || !isBaseData(data)) {
                continue;
            }
            WorldMapCell cell = data.getCell(cellX, cellY);
            if (cell == null || cell.features == null || cell.features.isEmpty()) {
                continue;
            }
            List<Point> exclusions = computeExclusions(data.relativeFileName, cell.x, cell.y);
            if (isCellFullyExcluded(cell.x, cell.y, exclusions)) {
                continue;
            }
            int originX = cell.x * CELL_SIZE;
            int originY = cell.y * CELL_SIZE;
            for (WorldMapFeature feature : cell.features) {
                if (feature == null) {
                    continue;
                }
                scanOverviewFeature(feature, cell.x, cell.y, originX, originY, exclusions,
                        state.waterAreas, state.places);
            }
        }
    }

    private static void scanOverviewFeature(WorldMapFeature feature, int cellX, int cellY,
            int originX, int originY, List<Point> exclusions, List<Area> waterAreas,
            List<Place> places) {
        Map<String, String> properties = feature.properties == null ? Map.of() : feature.properties;
        boolean water = isWater(properties);
        String townName = townName(properties);
        String buildingName = buildingName(properties);
        if (!water && townName.isEmpty() && buildingName.isEmpty()) {
            return;
        }
        WorldMapGeometry geometry = feature.geometry;
        if (geometry == null || geometry.type == null) {
            return;
        }
        List<WorldMapPoints> geometryPoints = geometry.points;
        if (geometryPoints == null || geometryPoints.isEmpty()) {
            return;
        }
        Kind buildingKind = buildingName.isEmpty() ? null : classifyBuilding(properties.get("building"));
        if (geometry.type == WorldMapGeometry.Type.Polygon) {
            WorldMapPoints outerHolder = geometryPoints.get(0);
            if (outerHolder == null) {
                return;
            }
            List<Point> outer = readPoints(outerHolder, originX, originY);
            if (!WorldGeometry.isValidPolygon(outer)) {
                return;
            }
            if (water) {
                addPolygonArea(waterAreas, Kind.WATER, geometryPoints, outer,
                        cellX, cellY, originX, originY, exclusions);
            }
            if (!townName.isEmpty() || buildingKind != null) {
                addPlace(places, WorldGeometry.centroid(outer), townName, buildingName,
                        buildingKind, exclusions);
            }
            return;
        }
        if (townName.isEmpty() && buildingKind == null) {
            return;
        }
        if (geometry.type == WorldMapGeometry.Type.Point) {
            extractPoint(geometryPoints, originX, originY, townName, buildingName,
                    buildingKind, exclusions, places);
        } else if (geometry.type == WorldMapGeometry.Type.LineString) {
            Point anchor = null;
            for (WorldMapPoints holder : geometryPoints) {
                if (holder == null || holder.numPoints() < 1) {
                    continue;
                }
                anchor = new Point(originX + holder.getX(0), originY + holder.getY(0));
                break;
            }
            addPlace(places, anchor, townName, buildingName, buildingKind, exclusions);
        }
    }

    private void addMapData(String directory, String fileName) {
        String relativePath = relativeMapPath(directory, fileName);
        if (LuaManager.GlobalObject.fileExists(relativePath)) {
            worldMap.addData(relativePath);
        }
    }

    private void addStreetData(String directory) {
        String relativePath = relativeMapPath(directory, "streets.xml");
        if (LuaManager.GlobalObject.fileExists(relativePath)) {
            worldMap.addStreetData(relativePath);
        }
    }

    private int readyDataCount() {
        int count = 0;
        boolean baseReady = false;
        int dataCount = worldMap.getDataCount();
        for (int i = 0; i < dataCount; i++) {
            WorldMapData data = worldMap.getDataByIndex(i);
            if (data == null || !data.isReady()) {
                continue;
            }
            count++;
            if (isBaseData(data)) {
                baseReady = true;
            }
        }
        return baseReady ? count : 0;
    }

    private static boolean isBaseData(WorldMapData data) {
        String name = data.relativeFileName;
        if (name == null) {
            return false;
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        String file = slash >= 0 ? name.substring(slash + 1) : name;
        return "worldmap.xml".equals(file);
    }

    private CellContent cellContent(int cellX, int cellY) {
        long key = cellKey(cellX, cellY);
        CellContent cached = cellCache.get(key);
        if (cached != null) {
            return cached;
        }
        CellContent built = buildCell(cellX, cellY);
        cellCache.put(key, built);
        if (cellCache.size() > MAX_CACHED_CELLS) {
            Iterator<Long> iterator = cellCache.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
        return built;
    }

    private CellContent buildCell(int cellX, int cellY) {
        List<Area> areas = new ArrayList<>();
        List<Road> roads = new ArrayList<>();
        List<Place> places = new ArrayList<>();
        int dataCount = worldMap.getDataCount();
        for (int i = 0; i < dataCount; i++) {
            WorldMapData data = worldMap.getDataByIndex(i);
            if (data == null || !data.isReady()) {
                continue;
            }
            WorldMapCell cell = data.getCell(cellX, cellY);
            if (cell == null || cell.features == null || cell.features.isEmpty()) {
                continue;
            }
            List<Point> exclusions = computeExclusions(data.relativeFileName, cell.x, cell.y);
            if (isCellFullyExcluded(cell.x, cell.y, exclusions)) {
                continue;
            }
            int originX = cell.x * CELL_SIZE;
            int originY = cell.y * CELL_SIZE;
            for (WorldMapFeature feature : cell.features) {
                if (feature == null) {
                    continue;
                }
                extractFeature(feature, cell.x, cell.y, originX, originY, exclusions, areas, roads, places);
            }
        }
        return new CellContent(List.copyOf(areas), List.copyOf(roads), List.copyOf(places));
    }

    private static void extractFeature(WorldMapFeature feature, int cellX, int cellY,
            int originX, int originY, List<Point> exclusions, List<Area> areas,
            List<Road> roads, List<Place> places) {
        WorldMapGeometry geometry = feature.geometry;
        if (geometry == null || geometry.type == null) {
            return;
        }
        List<WorldMapPoints> geometryPoints = geometry.points;
        if (geometryPoints == null || geometryPoints.isEmpty()) {
            return;
        }
        Map<String, String> properties = feature.properties == null ? Map.of() : feature.properties;
        String townName = townName(properties);
        String buildingName = buildingName(properties);
        Kind buildingKind = buildingName.isEmpty() ? null : classifyBuilding(properties.get("building"));
        if (geometry.type == WorldMapGeometry.Type.Polygon) {
            extractPolygon(geometryPoints, cellX, cellY, originX, originY, properties,
                    townName, buildingName, buildingKind, exclusions, areas, places);
        } else if (geometry.type == WorldMapGeometry.Type.LineString) {
            extractLineString(geometryPoints, originX, originY, properties,
                    townName, buildingName, buildingKind, exclusions, roads, places);
        } else if (geometry.type == WorldMapGeometry.Type.Point) {
            extractPoint(geometryPoints, originX, originY,
                    townName, buildingName, buildingKind, exclusions, places);
        }
    }

    private static void extractPolygon(List<WorldMapPoints> geometryPoints, int cellX, int cellY,
            int originX, int originY, Map<String, String> properties, String townName,
            String buildingName, Kind buildingKind, List<Point> exclusions,
            List<Area> areas, List<Place> places) {
        WorldMapPoints outerHolder = geometryPoints.get(0);
        if (outerHolder == null) {
            return;
        }
        List<Point> outer = readPoints(outerHolder, originX, originY);
        if (!WorldGeometry.isValidPolygon(outer)) {
            return;
        }
        Kind kind = classifyPolygon(properties);
        if (kind != null) {
            addPolygonArea(areas, kind, geometryPoints, outer, cellX, cellY, originX, originY, exclusions);
        }
        if (!townName.isEmpty() || buildingKind != null) {
            addPlace(places, WorldGeometry.centroid(outer), townName, buildingName,
                    buildingKind, exclusions);
        }
    }

    private static void extractLineString(List<WorldMapPoints> geometryPoints, int originX, int originY,
            Map<String, String> properties, String townName, String buildingName, Kind buildingKind,
            List<Point> exclusions, List<Road> roads, List<Place> places) {
        String highway = properties.get("highway");
        boolean hasHighway = hasValue(properties, "highway");
        String roadName = hasHighway ? roadName(properties) : "";
        boolean major = isMajorHighway(highway);
        Point anchor = null;
        for (WorldMapPoints holder : geometryPoints) {
            if (holder == null) {
                continue;
            }
            List<Point> points = removeDuplicateNeighbors(readPoints(holder, originX, originY));
            if (points.size() < 2) {
                continue;
            }
            if (anchor == null) {
                anchor = points.get(0);
            }
            if (!hasHighway) {
                continue;
            }
            if (exclusions.isEmpty()) {
                roads.add(new Road(roadName, major, points));
            } else {
                List<List<Point>> visible = WorldGeometry.clipPolylineOutsideSquares(
                        points, exclusions, EXCLUSION_SIZE);
                for (List<Point> part : visible) {
                    roads.add(new Road(roadName, major, part));
                }
            }
        }
        addPlace(places, anchor, townName, buildingName, buildingKind, exclusions);
    }

    private static void extractPoint(List<WorldMapPoints> geometryPoints, int originX, int originY,
            String townName, String buildingName, Kind buildingKind, List<Point> exclusions,
            List<Place> places) {
        Point anchor = null;
        for (WorldMapPoints holder : geometryPoints) {
            if (holder == null || holder.numPoints() < 1) {
                continue;
            }
            anchor = new Point(originX + holder.getX(0), originY + holder.getY(0));
            break;
        }
        addPlace(places, anchor, townName, buildingName, buildingKind, exclusions);
    }

    private static void addPolygonArea(List<Area> areas, Kind kind,
            List<WorldMapPoints> geometryPoints, List<Point> outer, int cellX, int cellY,
            int originX, int originY, List<Point> exclusions) {
        boolean outsideCell = isOutsideCell(outer, originX, originY);
        if (geometryPoints.size() <= 1 && exclusions.isEmpty() && !outsideCell) {
            areas.add(new Area(kind, outer));
            return;
        }
        List<List<Point>> rings = buildRings(geometryPoints, outer, originX, originY);
        if (rings.size() > 1 || !exclusions.isEmpty() || outsideCell) {
            PolygonSlices.add(areas, kind, List.copyOf(rings), cellX, cellY, exclusions);
        } else {
            areas.add(new Area(kind, outer));
        }
    }

    private static List<List<Point>> buildRings(List<WorldMapPoints> geometryPoints,
            List<Point> outer, int originX, int originY) {
        List<List<Point>> rings = new ArrayList<>();
        rings.add(List.copyOf(outer));
        for (int i = 1; i < geometryPoints.size(); i++) {
            WorldMapPoints holder = geometryPoints.get(i);
            if (holder == null) {
                continue;
            }
            List<Point> hole = readPoints(holder, originX, originY);
            if (!WorldGeometry.isValidPolygon(hole)) {
                continue;
            }
            rings.add(List.copyOf(hole));
        }
        return rings;
    }

    private static List<Point> readPoints(WorldMapPoints holder, int originX, int originY) {
        int count = holder.numPoints();
        if (count <= 0) {
            return List.of();
        }
        List<Point> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            points.add(new Point(originX + holder.getX(i), originY + holder.getY(i)));
        }
        return points;
    }

    private static List<Point> removeDuplicateNeighbors(List<Point> points) {
        if (points.size() < 2) {
            return points;
        }
        List<Point> result = new ArrayList<>(points.size());
        for (Point point : points) {
            if (result.isEmpty() || !result.get(result.size() - 1).equals(point)) {
                result.add(point);
            }
        }
        return result;
    }

    private static void addPlace(List<Place> places, Point anchor, String townName,
            String buildingName, Kind buildingKind, List<Point> exclusions) {
        if (anchor == null || isExcluded(anchor, exclusions)) {
            return;
        }
        if (!townName.isEmpty()) {
            places.add(new Place(townName, Kind.CIVIC, anchor));
        } else if (buildingKind != null) {
            places.add(new Place(buildingName, buildingKind, anchor));
        }
    }

    private static boolean isOutsideCell(List<Point> points, int originX, int originY) {
        double maxX = originX + (double) CELL_SIZE;
        double maxY = originY + (double) CELL_SIZE;
        for (Point point : points) {
            if (point.x() < originX || point.x() > maxX || point.y() < originY || point.y() > maxY) {
                return true;
            }
        }
        return false;
    }

    private static List<Point> computeExclusions(String relativeFileName, int cellX, int cellY) {
        List<MapFiles> mapFiles = MapFiles.getCurrentMapFiles();
        if (mapFiles == null || mapFiles.isEmpty()) {
            return List.of();
        }
        int priority = -1;
        for (int i = 0; i < mapFiles.size(); i++) {
            MapFiles candidate = mapFiles.get(i);
            if (candidate == null) {
                continue;
            }
            String prefix = mapDirectoryPrefix(candidate.mapDirectoryName);
            if (matchesDirectory(relativeFileName, prefix)) {
                priority = i;
                break;
            }
        }
        if (priority <= 0) {
            return List.of();
        }
        int minX300 = Math.floorDiv(cellX * CELL_SIZE, EXCLUSION_SIZE);
        int maxX300 = Math.floorDiv(cellX * CELL_SIZE + CELL_SIZE - 1, EXCLUSION_SIZE);
        int minY300 = Math.floorDiv(cellY * CELL_SIZE, EXCLUSION_SIZE);
        int maxY300 = Math.floorDiv(cellY * CELL_SIZE + CELL_SIZE - 1, EXCLUSION_SIZE);
        List<Point> exclusions = new ArrayList<>();
        for (int i = 0; i < priority; i++) {
            MapFiles lower = mapFiles.get(i);
            if (lower == null || lower.bgHasCell300 == null) {
                continue;
            }
            for (int y300 = minY300; y300 <= maxY300; y300++) {
                for (int x300 = minX300; x300 <= maxX300; x300++) {
                    if (lower.hasCell300(x300, y300)) {
                        exclusions.add(new Point(x300 * (double) EXCLUSION_SIZE,
                                y300 * (double) EXCLUSION_SIZE));
                    }
                }
            }
        }
        return List.copyOf(exclusions);
    }

    private static boolean isExcluded(Point point, List<Point> exclusions) {
        if (exclusions.isEmpty()) {
            return false;
        }
        for (Point exclusion : exclusions) {
            if (point.x() >= exclusion.x() && point.x() < exclusion.x() + EXCLUSION_SIZE
                    && point.y() >= exclusion.y() && point.y() < exclusion.y() + EXCLUSION_SIZE) {
                return true;
            }
        }
        return false;
    }

    private static String relativeMapPath(String directory, String fileName) {
        return Path.of("media", "maps", directory, fileName).toString().replace(File.separatorChar, '/');
    }

    private static String mapDirectoryPrefix(String directory) {
        return Path.of("media", "maps", directory).toString().replace(File.separatorChar, '/');
    }

    private static boolean matchesDirectory(String relativeFileName, String prefix) {
        if (relativeFileName == null || prefix == null || !relativeFileName.startsWith(prefix)) {
            return false;
        }
        return relativeFileName.length() == prefix.length()
                || relativeFileName.charAt(prefix.length()) == '/';
    }

    private static boolean isCellFullyExcluded(int cellX, int cellY, List<Point> exclusions) {
        if (exclusions.isEmpty()) {
            return false;
        }
        int minX300 = Math.floorDiv(cellX * CELL_SIZE, EXCLUSION_SIZE);
        int maxX300 = Math.floorDiv(cellX * CELL_SIZE + CELL_SIZE - 1, EXCLUSION_SIZE);
        int minY300 = Math.floorDiv(cellY * CELL_SIZE, EXCLUSION_SIZE);
        int maxY300 = Math.floorDiv(cellY * CELL_SIZE + CELL_SIZE - 1, EXCLUSION_SIZE);
        for (int y300 = minY300; y300 <= maxY300; y300++) {
            for (int x300 = minX300; x300 <= maxX300; x300++) {
                if (!containsExclusion(exclusions, x300 * (double) EXCLUSION_SIZE,
                        y300 * (double) EXCLUSION_SIZE)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean containsExclusion(List<Point> exclusions, double x, double y) {
        for (Point exclusion : exclusions) {
            if (exclusion.x() == x && exclusion.y() == y) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWater(Map<String, String> properties) {
        if (hasValue(properties, "water")) {
            return true;
        }
        return "water".equalsIgnoreCase(properties.get("natural"));
    }

    private static Kind classifyPolygon(Map<String, String> properties) {
        if (isWater(properties)) {
            return Kind.WATER;
        }
        String natural = properties.get("natural");
        if ("forest".equalsIgnoreCase(natural) || "wood".equalsIgnoreCase(natural)) {
            return Kind.FOREST;
        }
        if ("park".equalsIgnoreCase(properties.get("leisure"))) {
            return Kind.PARK;
        }
        if (hasValue(properties, "building")) {
            return classifyBuilding(properties.get("building"));
        }
        if (hasValue(properties, "highway")) {
            return isMajorHighway(properties.get("highway")) ? Kind.HIGHWAY : Kind.ROAD;
        }
        return null;
    }

    private static Kind classifyBuilding(String building) {
        return switch (building) {
            case "Industrial" -> Kind.INDUSTRY;
            case "Medical", "CommunityServices" -> Kind.CIVIC;
            case "RetailAndCommercial", "Hospitality", "RestaurantsAndEntertainment" -> Kind.SHOP;
            default -> Kind.HOUSE;
        };
    }

    private static String townName(Map<String, String> properties) {
        if (!"town".equalsIgnoreCase(properties.get("place"))) {
            return "";
        }
        String name = properties.get("name_en");
        return name == null ? "" : name.trim();
    }

    private static String buildingName(Map<String, String> properties) {
        if (!hasValue(properties, "building")) {
            return "";
        }
        String name = properties.get("name");
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        String english = properties.get("name_en");
        return english == null ? "" : english.trim();
    }

    private static String roadName(Map<String, String> properties) {
        String name = properties.get("name");
        return name == null ? "" : name.trim();
    }

    private static boolean isMajorHighway(String highway) {
        return "primary".equalsIgnoreCase(highway) || "secondary".equalsIgnoreCase(highway);
    }

    private static boolean hasValue(Map<String, String> properties, String key) {
        String value = properties.get(key);
        return value != null && !value.isBlank();
    }

    private List<Road> clippedStreets(int minCellX, int minCellY, int maxCellX, int maxCellY) {
        List<Road> roads = new ArrayList<>();
        double minX = minCellX * (double) CELL_SIZE;
        double minY = minCellY * (double) CELL_SIZE;
        double maxX = (maxCellX + 1.0) * CELL_SIZE;
        double maxY = (maxCellY + 1.0) * CELL_SIZE;
        for (StreetLine street : streets()) {
            if (street.maxX() < minX || street.minX() > maxX
                    || street.maxY() < minY || street.minY() > maxY) {
                continue;
            }
            if (street.minX() >= minX && street.maxX() <= maxX
                    && street.minY() >= minY && street.maxY() <= maxY) {
                roads.add(new Road(street.name(), street.major(), street.points()));
                continue;
            }
            List<List<Point>> parts = WorldGeometry.clipPolyline(street.points(),
                    minX, minY, maxX, maxY);
            for (List<Point> part : parts) {
                roads.add(new Road(street.name(), street.major(), part));
            }
        }
        return roads;
    }

    private List<StreetLine> streets() {
        if (streetCache == null) {
            List<StreetLine> built = new ArrayList<>();
            List<WorldMapStreet> source = worldMap.combinedStreets.getStreets();
            if (source != null) {
                for (WorldMapStreet street : source) {
                    StreetLine line = readStreet(street);
                    if (line != null) {
                        built.add(line);
                    }
                }
            }
            streetCache = List.copyOf(built);
        }
        return streetCache;
    }

    private static StreetLine readStreet(WorldMapStreet street) {
        if (street == null) {
            return null;
        }
        String untranslated = street.getUntranslatedText();
        if (isRailroad(untranslated)) {
            return null;
        }
        int count = street.getNumPoints();
        if (count < 2) {
            return null;
        }
        List<Point> points = new ArrayList<>(count);
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            double x = street.getPointX(i);
            double y = street.getPointY(i);
            if (!Double.isFinite(x) || !Double.isFinite(y)) {
                return null;
            }
            if (x < minX) {
                minX = x;
            }
            if (y < minY) {
                minY = y;
            }
            if (x > maxX) {
                maxX = x;
            }
            if (y > maxY) {
                maxY = y;
            }
            Point point = new Point(x, y);
            if (points.isEmpty() || !points.get(points.size() - 1).equals(point)) {
                points.add(point);
            }
        }
        if (points.size() < 2) {
            return null;
        }
        String text = street.getTranslatedText();
        String name = text == null ? "" : text;
        boolean major = street.getWidth() >= MAJOR_STREET_WIDTH;
        return new StreetLine(name, major, List.copyOf(points), minX, minY, maxX, maxY);
    }

    private static boolean isRailroad(String untranslated) {
        if (untranslated == null) {
            return false;
        }
        String normalized = untranslated.toLowerCase(Locale.ROOT);
        return normalized.contains("railroad") || normalized.contains("branch line");
    }

    private static long cellKey(int cellX, int cellY) {
        return ((long) cellX << 32) | (cellY & 0xFFFFFFFFL);
    }

    private record Region(int minCellX, int minCellY, int maxCellX, int maxCellY) {
    }

    private record SnapshotKey(int minCellX, int minCellY, int maxCellX, int maxCellY, int readyCount) {
    }

    private record CellContent(List<Area> areas, List<Road> roads, List<Place> places) {
    }

    private record StreetLine(String name, boolean major, List<Point> points,
            double minX, double minY, double maxX, double maxY) {
    }

    private static final class OverviewState {
        private final Region region;
        private final List<MapScene.Person> people;
        private final List<Road> roads;
        private final List<Area> waterAreas = new ArrayList<>();
        private final List<Place> places = new ArrayList<>();
        private final int width;
        private final int totalCells;
        private int processedCells;
        private MapScene quickScene;
        private MapScene finalScene;

        private OverviewState(Region region, List<MapScene.Person> people, List<Road> roads) {
            this.region = region;
            this.people = people;
            this.roads = roads;
            this.width = region.maxCellX() - region.minCellX() + 1;
            int height = region.maxCellY() - region.minCellY() + 1;
            this.totalCells = width * height;
        }
    }
}
