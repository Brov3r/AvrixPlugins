package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Kind;
import io.github.brov3r.bettermap.map.MapScene.Point;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * Clips complex cell polygons into simple convex pieces for map rendering.
 */
final class PolygonSlices {
    private static final double CELL_SIZE = 256.0;
    private static final double EXCLUSION_SIZE = 300.0;
    private static final double MIN_TWICE_AREA = 1e-9;

    private PolygonSlices() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Adds clipped parts of the given polygon rings to the output area list.
     * <p>
     * A single ring that lies entirely inside the cell with no exclusions is preserved as one original area.
     * Otherwise the rings are combined with the even-odd winding rule, clipped to the cell and reduced by
     * higher-priority exclusion squares, then decomposed into nondegenerate triangles and trapezoids.
     *
     * @param output destination list receiving the resulting areas
     * @param kind semantic category assigned to every produced area
     * @param rings closed polygon rings in absolute world coordinates
     * @param cellX horizontal cell index defining the clip bounds
     * @param cellY vertical cell index defining the clip bounds
     * @param exclusions top-left corners of 300 by 300 world-unit squares to subtract
     */
    static void add(List<MapScene.Area> output, Kind kind, List<List<Point>> rings, int cellX, int cellY,
            List<Point> exclusions) {
        double minX = cellX * CELL_SIZE;
        double minY = cellY * CELL_SIZE;
        double maxX = minX + CELL_SIZE;
        double maxY = minY + CELL_SIZE;

        if (rings.size() == 1 && exclusions.isEmpty()
                && isInside(rings.get(0), minX, minY, maxX, maxY)) {
            output.add(new MapScene.Area(kind, rings.get(0)));
            return;
        }

        Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        for (List<Point> ring : rings) {
            addRing(path, ring);
        }

        Area area = new Area(path);
        area.intersect(new Area(new Rectangle2D.Double(minX, minY, CELL_SIZE, CELL_SIZE)));
        for (Point exclusion : exclusions) {
            area.subtract(new Area(new Rectangle2D.Double(
                    exclusion.x(), exclusion.y(), EXCLUSION_SIZE, EXCLUSION_SIZE)));
        }

        if (!area.isEmpty()) {
            addContours(output, kind, area);
        }
    }

    private static boolean isInside(List<Point> ring, double minX, double minY,
            double maxX, double maxY) {
        if (ring.size() < 3) {
            return false;
        }
        for (Point point : ring) {
            if (point.x() < minX || point.x() > maxX || point.y() < minY || point.y() > maxY) {
                return false;
            }
        }
        return true;
    }

    private static void addRing(Path2D.Double path, List<Point> ring) {
        if (ring.isEmpty()) {
            return;
        }
        Point first = ring.get(0);
        path.moveTo(first.x(), first.y());
        for (int i = 1; i < ring.size(); i++) {
            Point point = ring.get(i);
            path.lineTo(point.x(), point.y());
        }
        path.closePath();
    }

    private static void addContours(List<MapScene.Area> output, Kind kind, Area area) {
        List<Segment> segments = new ArrayList<>();
        collectSegments(area, segments);
        if (segments.isEmpty()) {
            return;
        }

        TreeSet<Double> breaks = new TreeSet<>();
        for (Segment segment : segments) {
            breaks.add(segment.y1());
            breaks.add(segment.y2());
        }

        List<Double> ys = new ArrayList<>(breaks);
        for (int i = 0; i + 1 < ys.size(); i++) {
            double low = ys.get(i);
            double high = ys.get(i + 1);
            if (high > low) {
                addBand(output, kind, segments, low, high);
            }
        }
    }

    private static void collectSegments(Area area, List<Segment> segments) {
        PathIterator iterator = area.getPathIterator(null, 1.0);
        double[] coords = new double[6];
        double startX = 0.0;
        double startY = 0.0;
        double currentX = 0.0;
        double currentY = 0.0;

        while (!iterator.isDone()) {
            int type = iterator.currentSegment(coords);
            switch (type) {
                case PathIterator.SEG_MOVETO:
                    startX = coords[0];
                    startY = coords[1];
                    currentX = startX;
                    currentY = startY;
                    break;
                case PathIterator.SEG_LINETO:
                    addSegment(segments, currentX, currentY, coords[0], coords[1]);
                    currentX = coords[0];
                    currentY = coords[1];
                    break;
                case PathIterator.SEG_CLOSE:
                    addSegment(segments, currentX, currentY, startX, startY);
                    currentX = startX;
                    currentY = startY;
                    break;
                default:
                    break;
            }
            iterator.next();
        }
    }

    private static void addSegment(List<Segment> segments, double x1, double y1,
            double x2, double y2) {
        if (y1 != y2) {
            segments.add(new Segment(x1, y1, x2, y2));
        }
    }

    private static void addBand(List<MapScene.Area> output, Kind kind, List<Segment> segments,
            double low, double high) {
        double mid = (low + high) / 2.0;
        List<Crossing> crossings = new ArrayList<>();
        for (Segment segment : segments) {
            if (segment.minY() <= low && segment.maxY() >= high) {
                crossings.add(new Crossing(segment.xAt(mid), segment));
            }
        }
        crossings.sort(Comparator.comparingDouble(Crossing::x));

        for (int i = 0; i + 1 < crossings.size(); i += 2) {
            Segment left = crossings.get(i).segment();
            Segment right = crossings.get(i + 1).segment();
            addPiece(output, kind,
                    left.xAt(low), right.xAt(low),
                    right.xAt(high), left.xAt(high), low, high);
        }
    }

    private static void addPiece(List<MapScene.Area> output, Kind kind,
            double leftLow, double rightLow, double rightHigh, double leftHigh,
            double low, double high) {
        List<Point> points = new ArrayList<>(4);
        appendPoint(points, new Point(leftLow, low));
        appendPoint(points, new Point(rightLow, low));
        appendPoint(points, new Point(rightHigh, high));
        appendPoint(points, new Point(leftHigh, high));
        if (points.size() > 1 && samePoint(points.get(0), points.get(points.size() - 1))) {
            points.remove(points.size() - 1);
        }
        if (points.size() < 3 || !isNondegenerate(points)) {
            return;
        }

        output.add(new MapScene.Area(kind, points));
    }

    private static void appendPoint(List<Point> points, Point point) {
        if (points.isEmpty() || !samePoint(points.get(points.size() - 1), point)) {
            points.add(point);
        }
    }

    private static boolean samePoint(Point first, Point second) {
        return first.x() == second.x() && first.y() == second.y();
    }

    private static boolean isNondegenerate(List<Point> points) {
        double twiceArea = 0.0;
        for (int i = 0; i < points.size(); i++) {
            Point current = points.get(i);
            Point next = points.get((i + 1) % points.size());
            twiceArea += current.x() * next.y() - next.x() * current.y();
        }
        return Math.abs(twiceArea) > MIN_TWICE_AREA;
    }

    private record Segment(double x1, double y1, double x2, double y2) {
        private double minY() {
            return Math.min(y1, y2);
        }

        private double maxY() {
            return Math.max(y1, y2);
        }

        private double xAt(double y) {
            if (y == y1) {
                return x1;
            }
            if (y == y2) {
                return x2;
            }
            return x1 + (y - y1) * (x2 - x1) / (y2 - y1);
        }
    }

    private record Crossing(double x, Segment segment) {
    }
}
