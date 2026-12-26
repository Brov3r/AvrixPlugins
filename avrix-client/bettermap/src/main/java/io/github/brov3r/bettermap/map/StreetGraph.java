package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Area;
import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapScene.Road;

import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Connects fragmented live-world roads and subdivides long segments for routing and fog checks.
 */
final class StreetGraph {
    private static final double MAX_GAP = 0.75;
    private static final double MAX_SEGMENT_LENGTH = 24.0;
    private static final double GEOMETRY_EPSILON = 1e-9;
    private static final double CELL_SIZE = 64.0;
    private static final long MAX_CELLS_PER_SEGMENT = 4096L;
    private static final double MAX_COORDINATE = 1_000_000_000.0;
    private static final int MAX_DENSIFY_PARTS = 10_000;
    private static final int MAX_DENSIFY_RETRIES = 8;
    private static final int TARGET_EXACT_SEGMENT = 0;
    private static final int TARGET_ENDPOINT = 1;
    private static final int TARGET_SPLIT_SEGMENT = 2;

    private StreetGraph() {
        throw new UnsupportedOperationException("StreetGraph is a utility class and cannot be instantiated.");
    }

    /**
     * Connects fragmented road endpoints and subdivides long segments for live-world routing.
     *
     * @param scene map scene containing roads and surface polygons
     * @return immutable list of roads preserving original names and polyline points
     * @throws NullPointerException when the scene is null
     */
    static List<Road> connect(MapScene scene) {
        Objects.requireNonNull(scene, "scene");
        return new Builder(scene).build();
    }

    private static final class Builder {
        private final Geometry geometry;
        private final List<RoadState> roads;
        private final List<Endpoint> endpoints = new ArrayList<>();
        private final List<Segment> segments = new ArrayList<>();
        private final Map<Cell, List<Integer>> endpointBuckets = new HashMap<>();
        private final Map<Cell, List<Integer>> segmentBuckets = new HashMap<>();
        private final Set<Long> connectedEndpointPairs = new HashSet<>();
        private final int[] segmentStamps;
        private int currentStamp;

        private Builder(MapScene scene) {
            this.geometry = new Geometry(scene.areas());
            this.roads = new ArrayList<>(scene.roads().size());
            for (Road road : scene.roads()) {
                this.roads.add(new RoadState(road.name(), road.major(), road.points()));
            }
            buildEndpoints();
            buildSegments();
            this.segmentStamps = new int[segments.size()];
        }

        private List<Road> build() {
            connectEndpoints();
            connectCrossings();
            List<Road> result = new ArrayList<>(roads.size());
            for (int roadIndex = 0; roadIndex < roads.size(); roadIndex++) {
                RoadState state = roads.get(roadIndex);
                List<Point> rebuilt = rebuildPoints(state);
                List<Point> densified = densify(rebuilt, roadIndex);
                result.add(new Road(state.name(), state.major(), densified));
            }
            return List.copyOf(result);
        }

        private void connectCrossings() {
            if (geometry.roadSurfaces.isEmpty()) {
                return;
            }
            for (Map.Entry<Cell, List<Integer>> entry : segmentBuckets.entrySet()) {
                List<Integer> ids = entry.getValue();
                for (int i = 0; i < ids.size(); i++) {
                    Segment first = segments.get(ids.get(i));
                    for (int j = i + 1; j < ids.size(); j++) {
                        Segment second = segments.get(ids.get(j));
                        if (first.roadIndex() != second.roadIndex()) {
                            connectCrossing(first, second, entry.getKey());
                        }
                    }
                }
            }
        }

        private void connectCrossing(Segment first, Segment second, Cell cell) {
            double cross = first.dx() * second.dy() - first.dy() * second.dx();
            if (Math.abs(cross) < GEOMETRY_EPSILON) {
                return;
            }
            double dx = second.a().x() - first.a().x();
            double dy = second.a().y() - first.a().y();
            double t = (dx * second.dy() - dy * second.dx()) / cross;
            double u = (dx * first.dy() - dy * first.dx()) / cross;
            if (t < 0 || t > 1 || u < 0 || u > 1 || ((t == 0 || t == 1) && (u == 0 || u == 1))) {
                return;
            }
            Point junction = new Point(first.a().x() + t * first.dx(), first.a().y() + t * first.dy());
            if (t == 1) {
                junction = first.b();
            } else if (u == 0 || u == 1) {
                junction = u == 0 ? second.a() : second.b();
            }
            // Count a crossing only once, and only where map data confirms a road surface.
            if (!cell.equals(cellOf(junction)) || !geometry.isRoadSurface(junction) || geometry.isWater(junction)) {
                return;
            }
            addSplit(roads.get(first.roadIndex()), first.segmentIndex(), t, junction);
            addSplit(roads.get(second.roadIndex()), second.segmentIndex(), u, junction);
        }

        private void connectEndpoints() {
            for (Endpoint source : endpoints) {
                Candidate candidate = findBestCandidate(source);
                if (candidate != null) {
                    applyCandidate(source, candidate);
                }
            }
        }

        private Candidate findBestCandidate(Endpoint source) {
            Candidate best = findEndpointCandidates(source);
            return findSegmentCandidates(source, best);
        }

        private Candidate findEndpointCandidates(Endpoint source) {
            Candidate best = null;
            Cell center = cellOf(source.point());
            for (long deltaX = -1L; deltaX <= 1L; deltaX++) {
                for (long deltaY = -1L; deltaY <= 1L; deltaY++) {
                    List<Integer> ids = endpointBuckets.get(
                            new Cell(center.x() + deltaX, center.y() + deltaY));
                    if (ids == null) {
                        continue;
                    }
                    for (int id : ids) {
                        Candidate candidate = endpointCandidate(source, endpoints.get(id));
                        if (candidate != null && isBetter(candidate, best)) {
                            best = candidate;
                        }
                    }
                }
            }
            return best;
        }

        private Candidate endpointCandidate(Endpoint source, Endpoint target) {
            if (target.roadIndex() == source.roadIndex()) {
                return null;
            }
            if (source.point().equals(target.point())) {
                return null;
            }
            if (connectedEndpointPairs.contains(pairKey(source.id(), target.id()))) {
                return null;
            }
            double deltaX = target.point().x() - source.point().x();
            double deltaY = target.point().y() - source.point().y();
            double distanceSquared = deltaX * deltaX + deltaY * deltaY;
            if (!Double.isFinite(distanceSquared) || distanceSquared > MAX_GAP * MAX_GAP) {
                return null;
            }
            Point midpoint = midpoint(source.point(), target.point());
            if (!geometry.isRoadSurface(midpoint) || geometry.isWater(midpoint)) {
                return null;
            }
            return new Candidate(TARGET_ENDPOINT, target.roadIndex(), distanceSquared,
                    target.point(), -1, 0.0, target.id());
        }

        private Candidate findSegmentCandidates(Endpoint source, Candidate initialBest) {
            Candidate best = initialBest;
            Cell center = cellOf(source.point());
            nextStamp();
            for (long deltaX = -1L; deltaX <= 1L; deltaX++) {
                for (long deltaY = -1L; deltaY <= 1L; deltaY++) {
                    List<Integer> ids = segmentBuckets.get(
                            new Cell(center.x() + deltaX, center.y() + deltaY));
                    if (ids == null) {
                        continue;
                    }
                    for (int id : ids) {
                        if (segmentStamps[id] == currentStamp) {
                            continue;
                        }
                        segmentStamps[id] = currentStamp;
                        Segment segment = segments.get(id);
                        if (segment.roadIndex() == source.roadIndex()) {
                            continue;
                        }
                        Candidate candidate = segmentCandidate(source, segment);
                        if (candidate != null && isBetter(candidate, best)) {
                            best = candidate;
                        }
                    }
                }
            }
            return best;
        }

        private Candidate segmentCandidate(Endpoint source, Segment segment) {
            Projection projection = project(source.point(), segment);
            if (projection == null || projection.distanceSquared() > MAX_GAP * MAX_GAP) {
                return null;
            }
            RoadState host = roads.get(segment.roadIndex());
            if (projection.distanceSquared() <= GEOMETRY_EPSILON * GEOMETRY_EPSILON) {
                Point junction = source.point();
                if (geometry.isWater(junction) || containsExactly(host.original(), junction)) {
                    return null;
                }
                return new Candidate(TARGET_EXACT_SEGMENT, segment.roadIndex(), 0.0,
                        junction, segment.segmentIndex(), projection.parameter(), -1);
            }
            Point splitPoint = projection.point();
            Point hostFirst = host.original().get(0);
            Point hostLast = host.original().get(host.original().size() - 1);
            if (splitPoint.equals(hostFirst) || splitPoint.equals(hostLast)) {
                return null;
            }
            Point midpoint = midpoint(source.point(), splitPoint);
            if (!geometry.isRoadSurface(midpoint) || geometry.isWater(midpoint)) {
                return null;
            }
            return new Candidate(TARGET_SPLIT_SEGMENT, segment.roadIndex(), projection.distanceSquared(),
                    splitPoint, segment.segmentIndex(), projection.parameter(), -1);
        }

        private void applyCandidate(Endpoint source, Candidate candidate) {
            RoadState sourceState = roads.get(source.roadIndex());
            if (candidate.type() == TARGET_ENDPOINT) {
                connectedEndpointPairs.add(pairKey(source.id(), candidate.endpointId()));
                addLink(sourceState, source.start(), candidate.point());
                return;
            }
            RoadState host = roads.get(candidate.targetRoadIndex());
            if (candidate.type() == TARGET_SPLIT_SEGMENT) {
                addLink(sourceState, source.start(), candidate.point());
            }
            addSplit(host, candidate.segmentIndex(), candidate.parameter(), candidate.point());
        }

        private static void addLink(RoadState state, boolean start, Point point) {
            if (start) {
                state.setStartLink(point);
            } else {
                state.setEndLink(point);
            }
        }

        private static void addSplit(RoadState host, int segmentIndex, double parameter, Point point) {
            if (containsExactly(host.original(), point)) {
                return;
            }
            host.addSplit(new Split(segmentIndex, parameter, point));
        }

        private void nextStamp() {
            currentStamp++;
            if (currentStamp == Integer.MAX_VALUE) {
                Arrays.fill(segmentStamps, 0);
                currentStamp = 1;
            }
        }

        private List<Point> rebuildPoints(RoadState state) {
            List<Point> original = state.original();
            if (original.isEmpty()) {
                return List.of();
            }
            List<Point> rebuilt = new ArrayList<>(original.size() + state.splits().size() + 2);
            if (state.startLink() != null && !state.startLink().equals(original.get(0))) {
                rebuilt.add(state.startLink());
            }
            if (original.size() == 1) {
                rebuilt.add(original.get(0));
                if (state.endLink() != null && !state.endLink().equals(original.get(0))) {
                    rebuilt.add(state.endLink());
                }
                return rebuilt;
            }
            List<Split> splits = new ArrayList<>(state.splits());
            splits.sort(Comparator.comparingInt(Split::segmentIndex)
                    .thenComparingDouble(Split::parameter));
            int splitIndex = 0;
            rebuilt.add(original.get(0));
            for (int segmentIndex = 0; segmentIndex < original.size() - 1; segmentIndex++) {
                while (splitIndex < splits.size() && splits.get(splitIndex).segmentIndex() < segmentIndex) {
                    splitIndex++;
                }
                while (splitIndex < splits.size() && splits.get(splitIndex).segmentIndex() == segmentIndex) {
                    Point splitPoint = splits.get(splitIndex).point();
                    if (!splitPoint.equals(rebuilt.get(rebuilt.size() - 1))) {
                        rebuilt.add(splitPoint);
                    }
                    splitIndex++;
                }
                rebuilt.add(original.get(segmentIndex + 1));
            }
            if (state.endLink() != null && !state.endLink().equals(rebuilt.get(rebuilt.size() - 1))) {
                rebuilt.add(state.endLink());
            }
            return rebuilt;
        }

        private List<Point> densify(List<Point> points, int roadIndex) {
            if (points.size() < 2) {
                return points;
            }
            List<Point> result = new ArrayList<>(points.size());
            result.add(points.get(0));
            for (int index = 1; index < points.size(); index++) {
                appendDensifiedSegment(result, points.get(index - 1), points.get(index), roadIndex);
            }
            return result;
        }

        private void appendDensifiedSegment(List<Point> result, Point from, Point to, int roadIndex) {
            if (!isFinitePoint(from) || !isFinitePoint(to) || from.equals(to)) {
                result.add(to);
                return;
            }
            double deltaX = to.x() - from.x();
            double deltaY = to.y() - from.y();
            double length = Math.hypot(deltaX, deltaY);
            if (!Double.isFinite(length) || length <= MAX_SEGMENT_LENGTH) {
                result.add(to);
                return;
            }
            double partsValue = Math.ceil(length / MAX_SEGMENT_LENGTH);
            if (!Double.isFinite(partsValue) || partsValue > MAX_DENSIFY_PARTS) {
                result.add(to);
                return;
            }
            int parts = (int) partsValue;
            if (parts <= 1) {
                result.add(to);
                return;
            }
            int retries = 0;
            while (retries < MAX_DENSIFY_RETRIES && parts < MAX_DENSIFY_PARTS
                    && collidesWithOtherRoad(parts, from, deltaX, deltaY, roadIndex)) {
                parts++;
                retries++;
            }
            for (int part = 1; part < parts; part++) {
                Point inserted = interpolate(from, deltaX, deltaY, (double) part / parts);
                if (!inserted.equals(result.get(result.size() - 1))) {
                    result.add(inserted);
                }
            }
            result.add(to);
        }

        private boolean collidesWithOtherRoad(int parts, Point from, double deltaX, double deltaY,
                int roadIndex) {
            for (int part = 1; part < parts; part++) {
                Point point = interpolate(from, deltaX, deltaY, (double) part / parts);
                if (isIndexablePoint(point) && liesOnOtherRoadSegment(roadIndex, point)) {
                    return true;
                }
            }
            return false;
        }

        private boolean liesOnOtherRoadSegment(int roadIndex, Point point) {
            Cell center = cellOf(point);
            for (long deltaX = -1L; deltaX <= 1L; deltaX++) {
                for (long deltaY = -1L; deltaY <= 1L; deltaY++) {
                    List<Integer> ids = segmentBuckets.get(
                            new Cell(center.x() + deltaX, center.y() + deltaY));
                    if (ids == null) {
                        continue;
                    }
                    for (int id : ids) {
                        Segment segment = segments.get(id);
                        if (segment.roadIndex() == roadIndex) {
                            continue;
                        }
                        Projection projection = project(point, segment);
                        if (projection != null && projection.distanceSquared()
                                <= GEOMETRY_EPSILON * GEOMETRY_EPSILON) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        private void buildEndpoints() {
            for (int roadIndex = 0; roadIndex < roads.size(); roadIndex++) {
                List<Point> points = roads.get(roadIndex).original();
                if (points.size() < 2) {
                    continue;
                }
                Point start = points.get(0);
                Point end = points.get(points.size() - 1);
                if (isIndexablePoint(start)) {
                    addEndpoint(roadIndex, true, start);
                    if (!end.equals(start) && isIndexablePoint(end)) {
                        addEndpoint(roadIndex, false, end);
                    }
                } else if (!end.equals(start) && isIndexablePoint(end)) {
                    addEndpoint(roadIndex, false, end);
                }
            }
        }

        private void addEndpoint(int roadIndex, boolean start, Point point) {
            int id = endpoints.size();
            endpoints.add(new Endpoint(id, roadIndex, start, point));
            Cell cell = cellOf(point);
            List<Integer> bucket = endpointBuckets.get(cell);
            if (bucket == null) {
                bucket = new ArrayList<>();
                endpointBuckets.put(cell, bucket);
            }
            bucket.add(id);
        }

        private void buildSegments() {
            for (int roadIndex = 0; roadIndex < roads.size(); roadIndex++) {
                List<Point> points = roads.get(roadIndex).original();
                for (int segmentIndex = 0; segmentIndex < points.size() - 1; segmentIndex++) {
                    Point first = points.get(segmentIndex);
                    Point second = points.get(segmentIndex + 1);
                    if (!isIndexablePoint(first) || !isIndexablePoint(second)) {
                        continue;
                    }
                    double deltaX = second.x() - first.x();
                    double deltaY = second.y() - first.y();
                    double lengthSquared = deltaX * deltaX + deltaY * deltaY;
                    if (!(lengthSquared > 0.0) || !Double.isFinite(lengthSquared)) {
                        continue;
                    }
                    Segment segment = new Segment(segments.size(), roadIndex, segmentIndex,
                            first, second, deltaX, deltaY, lengthSquared);
                    segments.add(segment);
                    indexSegment(segment);
                }
            }
        }

        private void indexSegment(Segment segment) {
            Point first = segment.a();
            Point second = segment.b();
            long startCellX = cellCoordinate(first.x());
            long startCellY = cellCoordinate(first.y());
            long endCellX = cellCoordinate(second.x());
            long endCellY = cellCoordinate(second.y());
            long cellDeltaX = Math.abs(endCellX - startCellX);
            long cellDeltaY = Math.abs(endCellY - startCellY);
            if (cellDeltaX + cellDeltaY > MAX_CELLS_PER_SEGMENT) {
                return;
            }
            double deltaX = segment.dx();
            double deltaY = segment.dy();
            long stepX = deltaX > 0.0 ? 1L : deltaX < 0.0 ? -1L : 0L;
            long stepY = deltaY > 0.0 ? 1L : deltaY < 0.0 ? -1L : 0L;
            double tDeltaX = stepX == 0L ? Double.POSITIVE_INFINITY : CELL_SIZE / Math.abs(deltaX);
            double tDeltaY = stepY == 0L ? Double.POSITIVE_INFINITY : CELL_SIZE / Math.abs(deltaY);
            double nextX = stepX > 0L ? (startCellX + 1L) * CELL_SIZE
                    : stepX < 0L ? startCellX * CELL_SIZE : Double.POSITIVE_INFINITY;
            double nextY = stepY > 0L ? (startCellY + 1L) * CELL_SIZE
                    : stepY < 0L ? startCellY * CELL_SIZE : Double.POSITIVE_INFINITY;
            double maxX = stepX == 0L ? Double.POSITIVE_INFINITY : (nextX - first.x()) / deltaX;
            double maxY = stepY == 0L ? Double.POSITIVE_INFINITY : (nextY - first.y()) / deltaY;
            long cellX = startCellX;
            long cellY = startCellY;
            addSegmentToCell(cellX, cellY, segment.id());
            long guard = 0L;
            long limit = cellDeltaX + cellDeltaY + 2L;
            while ((cellX != endCellX || cellY != endCellY) && guard < limit
                    && guard < MAX_CELLS_PER_SEGMENT) {
                if (maxX < maxY) {
                    cellX += stepX;
                    maxX += tDeltaX;
                } else if (maxY < maxX) {
                    cellY += stepY;
                    maxY += tDeltaY;
                } else {
                    cellX += stepX;
                    cellY += stepY;
                    maxX += tDeltaX;
                    maxY += tDeltaY;
                }
                addSegmentToCell(cellX, cellY, segment.id());
                guard++;
            }
            if (cellX != endCellX || cellY != endCellY) {
                addSegmentToCell(endCellX, endCellY, segment.id());
            }
        }

        private void addSegmentToCell(long cellX, long cellY, int segmentId) {
            Cell cell = new Cell(cellX, cellY);
            List<Integer> bucket = segmentBuckets.get(cell);
            if (bucket == null) {
                bucket = new ArrayList<>();
                segmentBuckets.put(cell, bucket);
            }
            bucket.add(segmentId);
        }
    }

    private static final class RoadState {
        private final String name;
        private final boolean major;
        private final List<Point> original;
        private final List<Split> splits = new ArrayList<>();
        private Point startLink;
        private Point endLink;

        private RoadState(String name, boolean major, List<Point> original) {
            this.name = name;
            this.major = major;
            this.original = original;
        }

        private String name() {
            return name;
        }

        private boolean major() {
            return major;
        }

        private List<Point> original() {
            return original;
        }

        private List<Split> splits() {
            return splits;
        }

        private void addSplit(Split split) {
            splits.add(split);
        }

        private Point startLink() {
            return startLink;
        }

        private void setStartLink(Point startLink) {
            this.startLink = startLink;
        }

        private Point endLink() {
            return endLink;
        }

        private void setEndLink(Point endLink) {
            this.endLink = endLink;
        }
    }

    private static final class Geometry {
        private final List<Polygon> roadSurfaces;
        private final List<Polygon> waters;

        private Geometry(List<Area> areas) {
            List<Polygon> surfaceList = new ArrayList<>();
            List<Polygon> waterList = new ArrayList<>();
            for (Area area : areas) {
                Kind kind = area.kind();
                if (kind == Kind.ROAD || kind == Kind.HIGHWAY) {
                    Polygon polygon = Polygon.create(area.points());
                    if (polygon != null) {
                        surfaceList.add(polygon);
                    }
                } else if (kind == Kind.WATER) {
                    Polygon polygon = Polygon.create(area.points());
                    if (polygon != null) {
                        waterList.add(polygon);
                    }
                }
            }
            this.roadSurfaces = List.copyOf(surfaceList);
            this.waters = List.copyOf(waterList);
        }

        private boolean isRoadSurface(Point point) {
            return containsAny(roadSurfaces, point);
        }

        private boolean isWater(Point point) {
            return containsAny(waters, point);
        }

        private static boolean containsAny(List<Polygon> polygons, Point point) {
            for (Polygon polygon : polygons) {
                if (polygon.contains(point)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Indexes water and building footprints for the short off-road approaches to streets.
     */
    static final class Barriers {
        private final Map<Cell, List<Barrier>> cells = new HashMap<>();
        private final List<Barrier> large = new ArrayList<>();

        Barriers(List<Area> areas) {
            for (Area area : areas) {
                switch (area.kind()) {
                    case HOUSE, SHOP, CIVIC, INDUSTRY, WATER -> {
                        Polygon polygon = Polygon.create(area.points());
                        if (polygon != null) {
                            index(new Barrier(polygon, area.kind() == Kind.WATER));
                        }
                    }
                    default -> { }
                }
            }
        }

        private void index(Barrier barrier) {
            Polygon polygon = barrier.polygon();
            long left = cellCoordinate(polygon.minX);
            long right = cellCoordinate(polygon.maxX);
            long top = cellCoordinate(polygon.minY);
            long bottom = cellCoordinate(polygon.maxY);
            if (Math.abs(polygon.minX) > MAX_COORDINATE || Math.abs(polygon.maxX) > MAX_COORDINATE
                    || Math.abs(polygon.minY) > MAX_COORDINATE || Math.abs(polygon.maxY) > MAX_COORDINATE
                    || right - left > 16 || bottom - top > 16) {
                large.add(barrier);
                return;
            }
            for (long x = left; x <= right; x++) {
                for (long y = top; y <= bottom; y++) {
                    cells.computeIfAbsent(new Cell(x, y), ignored -> new ArrayList<>()).add(barrier);
                }
            }
        }

        boolean allows(Point from, Point to) {
            if (from.equals(to) || cells.isEmpty() && large.isEmpty()) {
                return true;
            }
            for (Barrier barrier : large) {
                if (barrier.blocks(from, to)) {
                    return false;
                }
            }
            long left = cellCoordinate(Math.min(from.x(), to.x()));
            long right = cellCoordinate(Math.max(from.x(), to.x()));
            long top = cellCoordinate(Math.min(from.y(), to.y()));
            long bottom = cellCoordinate(Math.max(from.y(), to.y()));
            for (long x = left; x <= right; x++) {
                for (long y = top; y <= bottom; y++) {
                    for (Barrier barrier : cells.getOrDefault(new Cell(x, y), List.of())) {
                        if (barrier.blocks(from, to)) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }

        private record Barrier(Polygon polygon, boolean water) {
            private boolean blocks(Point from, Point to) {
                if (polygon.maxX < Math.min(from.x(), to.x()) || polygon.minX > Math.max(from.x(), to.x())
                        || polygon.maxY < Math.min(from.y(), to.y()) || polygon.minY > Math.max(from.y(), to.y())) {
                    return false;
                }
                // A route may start or end inside a building, but never inside water.
                if (polygon.contains(from) || polygon.contains(to)) {
                    return water;
                }
                Point previous = polygon.points.getLast();
                for (Point point : polygon.points) {
                    if (Line2D.linesIntersect(from.x(), from.y(), to.x(), to.y(),
                            previous.x(), previous.y(), point.x(), point.y())) {
                        return true;
                    }
                    previous = point;
                }
                return false;
            }
        }
    }

    private static final class Polygon {
        private final List<Point> points;
        private final double minX;
        private final double minY;
        private final double maxX;
        private final double maxY;

        private Polygon(List<Point> points, double minX, double minY, double maxX, double maxY) {
            this.points = points;
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
        }

        private static Polygon create(List<Point> points) {
            if (points == null || points.size() < 3) {
                return null;
            }
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            for (Point point : points) {
                if (!isFinitePoint(point)) {
                    return null;
                }
                minX = Math.min(minX, point.x());
                minY = Math.min(minY, point.y());
                maxX = Math.max(maxX, point.x());
                maxY = Math.max(maxY, point.y());
            }
            return new Polygon(points, minX, minY, maxX, maxY);
        }

        private boolean contains(Point point) {
            if (!isFinitePoint(point)) {
                return false;
            }
            double x = point.x();
            double y = point.y();
            if (x < minX || x > maxX || y < minY || y > maxY) {
                return false;
            }
            boolean inside = false;
            int previous = points.size() - 1;
            for (int current = 0; current < points.size(); current++) {
                Point first = points.get(current);
                Point second = points.get(previous);
                if (pointOnSegment(point, first, second)) {
                    return true;
                }
                if ((first.y() > y) != (second.y() > y)) {
                    double intersectionX = (second.x() - first.x()) * (y - first.y())
                            / (second.y() - first.y()) + first.x();
                    if (x < intersectionX) {
                        inside = !inside;
                    }
                }
                previous = current;
            }
            return inside;
        }
    }

    private record Cell(long x, long y) {
    }

    private record Endpoint(int id, int roadIndex, boolean start, Point point) {
    }

    private record Segment(int id, int roadIndex, int segmentIndex, Point a, Point b,
            double dx, double dy, double lengthSquared) {
    }

    private record Split(int segmentIndex, double parameter, Point point) {
    }

    private record Projection(double parameter, Point point, double distanceSquared) {
    }

    private record Candidate(int type, int targetRoadIndex, double distanceSquared, Point point,
            int segmentIndex, double parameter, int endpointId) {
    }

    private static long pairKey(int first, int second) {
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        return ((long) low << 32) | (high & 0xFFFFFFFFL);
    }

    private static boolean isBetter(Candidate candidate, Candidate current) {
        if (current == null) {
            return true;
        }
        int comparison = Double.compare(candidate.distanceSquared(), current.distanceSquared());
        if (comparison != 0) {
            return comparison < 0;
        }
        comparison = Integer.compare(candidate.type(), current.type());
        if (comparison != 0) {
            return comparison < 0;
        }
        comparison = Integer.compare(candidate.targetRoadIndex(), current.targetRoadIndex());
        if (comparison != 0) {
            return comparison < 0;
        }
        comparison = Integer.compare(candidate.segmentIndex(), current.segmentIndex());
        if (comparison != 0) {
            return comparison < 0;
        }
        return Integer.compare(candidate.endpointId(), current.endpointId()) < 0;
    }

    static Point closestPoint(Point point, Point a, Point b) {
        double dx = b.x() - a.x();
        double dy = b.y() - a.y();
        Projection projection = project(point, a, b, dx, dy, dx * dx + dy * dy);
        return projection == null ? a : projection.point();
    }

    private static Projection project(Point point, Segment segment) {
        return project(point, segment.a(), segment.b(), segment.dx(), segment.dy(), segment.lengthSquared());
    }

    private static Projection project(Point point, Point a, Point b, double dx, double dy, double lengthSquared) {
        double parameter = ((point.x() - a.x()) * dx
                + (point.y() - a.y()) * dy) / lengthSquared;
        if (!Double.isFinite(parameter)) {
            return null;
        }
        if (parameter <= 0.0) {
            return projectionAt(point, a, 0.0);
        }
        if (parameter >= 1.0) {
            return projectionAt(point, b, 1.0);
        }
        Point projected = new Point(a.x() + dx * parameter,
                a.y() + dy * parameter);
        if (!isFinitePoint(projected)) {
            return null;
        }
        if (squaredDistance(projected, a) <= GEOMETRY_EPSILON * GEOMETRY_EPSILON) {
            return projectionAt(point, a, 0.0);
        }
        if (squaredDistance(projected, b) <= GEOMETRY_EPSILON * GEOMETRY_EPSILON) {
            return projectionAt(point, b, 1.0);
        }
        return projectionAt(point, projected, parameter);
    }

    private static Projection projectionAt(Point source, Point projected, double parameter) {
        double distanceSquared = squaredDistance(source, projected);
        if (!Double.isFinite(distanceSquared)) {
            return null;
        }
        return new Projection(parameter, projected, distanceSquared);
    }

    private static boolean pointOnSegment(Point point, Point first, Point second) {
        double edgeX = second.x() - first.x();
        double edgeY = second.y() - first.y();
        double lengthSquared = edgeX * edgeX + edgeY * edgeY;
        if (!Double.isFinite(lengthSquared)) {
            return false;
        }
        if (lengthSquared <= 0.0) {
            return squaredDistance(point, first) <= GEOMETRY_EPSILON * GEOMETRY_EPSILON;
        }
        double offsetX = point.x() - first.x();
        double offsetY = point.y() - first.y();
        double parameter = (offsetX * edgeX + offsetY * edgeY) / lengthSquared;
        double clamped = Math.max(0.0, Math.min(1.0, parameter));
        double projectedX = first.x() + edgeX * clamped;
        double projectedY = first.y() + edgeY * clamped;
        double deltaX = point.x() - projectedX;
        double deltaY = point.y() - projectedY;
        return deltaX * deltaX + deltaY * deltaY <= GEOMETRY_EPSILON * GEOMETRY_EPSILON;
    }

    private static boolean containsExactly(List<Point> points, Point target) {
        for (Point point : points) {
            if (point.equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFinitePoint(Point point) {
        return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y());
    }

    private static boolean isIndexablePoint(Point point) {
        return isFinitePoint(point)
                && Math.abs(point.x()) <= MAX_COORDINATE
                && Math.abs(point.y()) <= MAX_COORDINATE;
    }

    private static Point midpoint(Point first, Point second) {
        return new Point((first.x() + second.x()) * 0.5, (first.y() + second.y()) * 0.5);
    }

    private static Point interpolate(Point from, double deltaX, double deltaY, double ratio) {
        return new Point(from.x() + deltaX * ratio, from.y() + deltaY * ratio);
    }

    private static double squaredDistance(Point first, Point second) {
        double deltaX = first.x() - second.x();
        double deltaY = first.y() - second.y();
        return deltaX * deltaX + deltaY * deltaY;
    }

    private static Cell cellOf(Point point) {
        return new Cell(cellCoordinate(point.x()), cellCoordinate(point.y()));
    }

    private static long cellCoordinate(double value) {
        return (long) Math.floor(value / CELL_SIZE);
    }
}
