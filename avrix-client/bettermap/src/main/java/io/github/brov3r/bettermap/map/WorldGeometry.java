package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure geometry helpers used when converting game map data into scene primitives.
 */
final class WorldGeometry {
    private static final double MIN_POLYGON_AREA = 1.0;

    /**
     * Prevents instantiation of this utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private WorldGeometry() {
        throw new UnsupportedOperationException("WorldGeometry is a utility class and cannot be instantiated.");
    }

    /**
     * Reports whether a polygon has finite vertices and a non-negligible area.
     *
     * @param points polygon vertices in order, without a repeated closing vertex
     * @return true when the polygon has at least three vertices and sufficient area
     */
    static boolean isValidPolygon(List<Point> points) {
        if (points == null || points.size() < 3) {
            return false;
        }
        for (Point point : points) {
            if (point == null || !isFinite(point)) {
                return false;
            }
        }
        double twiceArea = 0.0;
        for (int i = 0; i < points.size(); i++) {
            Point first = points.get(i);
            Point second = points.get((i + 1) % points.size());
            twiceArea += first.x() * second.y() - second.x() * first.y();
        }
        double area = Math.abs(twiceArea) * 0.5;
        return Double.isFinite(area) && area >= MIN_POLYGON_AREA;
    }

    /**
     * Computes the area centroid of a polygon, falling back to the vertex average for degenerate shapes.
     *
     * @param points polygon vertices in order
     * @return area centroid of the polygon
     * @throws IllegalArgumentException when the vertex list is null or empty
     */
    static Point centroid(List<Point> points) {
        if (points == null || points.isEmpty()) {
            throw new IllegalArgumentException("Polygon points must not be empty");
        }
        double twiceArea = 0.0;
        double weightedX = 0.0;
        double weightedY = 0.0;
        double sumX = 0.0;
        double sumY = 0.0;
        int count = points.size();
        for (int i = 0; i < count; i++) {
            Point first = points.get(i);
            Point second = points.get((i + 1) % count);
            double cross = first.x() * second.y() - second.x() * first.y();
            twiceArea += cross;
            weightedX += (first.x() + second.x()) * cross;
            weightedY += (first.y() + second.y()) * cross;
            sumX += first.x();
            sumY += first.y();
        }
        if (Math.abs(twiceArea) > 1e-9) {
            return new Point(weightedX / (3.0 * twiceArea), weightedY / (3.0 * twiceArea));
        }
        return new Point(sumX / count, sumY / count);
    }

    /**
     * Clips a polyline to an axis-aligned rectangle and splits it into contiguous in-bounds portions.
     *
     * @param points polyline vertices in order
     * @param minX left boundary of the clipping rectangle
     * @param minY top boundary of the clipping rectangle
     * @param maxX right boundary of the clipping rectangle
     * @param maxY bottom boundary of the clipping rectangle
     * @return immutable in-bounds polylines, each with at least two distinct points
     */
    static List<List<Point>> clipPolyline(List<Point> points, double minX, double minY,
            double maxX, double maxY) {
        List<List<Point>> parts = new ArrayList<>();
        if (points == null || points.size() < 2) {
            return parts;
        }
        for (Point point : points) {
            if (point == null || !isFinite(point)) {
                return parts;
            }
        }
        List<Point> current = new ArrayList<>();
        for (int i = 1; i < points.size(); i++) {
            Point[] clipped = clipSegment(points.get(i - 1), points.get(i), minX, minY, maxX, maxY);
            if (clipped == null) {
                flush(parts, current);
                continue;
            }
            Point start = clipped[0];
            Point end = clipped[1];
            if (!current.isEmpty() && !current.get(current.size() - 1).equals(start)) {
                flush(parts, current);
            }
            if (current.isEmpty() || !current.get(current.size() - 1).equals(start)) {
                current.add(start);
            }
            if (!current.get(current.size() - 1).equals(end)) {
                current.add(end);
            }
        }
        flush(parts, current);
        return parts;
    }

    /**
     * Removes portions of a polyline that lie inside any of a set of axis-aligned squares.
     * <p>
     * Square boundaries are not treated as interior, so a line running along a square edge is kept.
     *
     * @param points polyline vertices in order
     * @param squareOrigins top-left corners of exclusion squares
     * @param squareSize side length of every exclusion square
     * @return immutable polylines covering the parts outside all squares
     */
    static List<List<Point>> clipPolylineOutsideSquares(List<Point> points,
            List<Point> squareOrigins, double squareSize) {
        List<List<Point>> parts = new ArrayList<>();
        if (points == null || points.size() < 2) {
            return parts;
        }
        for (Point point : points) {
            if (point == null || !isFinite(point)) {
                return parts;
            }
        }
        if (squareOrigins == null || squareOrigins.isEmpty() || squareSize <= 0.0) {
            parts.add(List.copyOf(points));
            return parts;
        }
        List<Point> current = new ArrayList<>();
        for (int i = 1; i < points.size(); i++) {
            Point first = points.get(i - 1);
            Point second = points.get(i);
            List<double[]> inside = insideIntervals(first, second, squareOrigins, squareSize);
            List<double[]> outside = outsideIntervals(inside);
            if (outside.isEmpty()) {
                flush(parts, current);
                continue;
            }
            for (double[] range : outside) {
                double fromT = range[0];
                double toT = range[1];
                if (toT <= fromT) {
                    continue;
                }
                Point start = fromT <= 0.0 ? first : pointAt(first, second, fromT);
                Point end = toT >= 1.0 ? second : pointAt(first, second, toT);
                if (!current.isEmpty() && !current.get(current.size() - 1).equals(start)) {
                    flush(parts, current);
                }
                if (current.isEmpty() || !current.get(current.size() - 1).equals(start)) {
                    current.add(start);
                }
                if (!current.get(current.size() - 1).equals(end)) {
                    current.add(end);
                }
                if (toT < 1.0) {
                    flush(parts, current);
                }
            }
        }
        flush(parts, current);
        return parts;
    }

    private static List<double[]> insideIntervals(Point first, Point second,
            List<Point> squareOrigins, double squareSize) {
        List<double[]> intervals = new ArrayList<>();
        for (Point origin : squareOrigins) {
            if (origin == null) {
                continue;
            }
            double[] interval = insideInterval(first, second,
                    origin.x(), origin.y(), origin.x() + squareSize, origin.y() + squareSize);
            if (interval != null) {
                intervals.add(interval);
            }
        }
        if (intervals.size() <= 1) {
            return intervals;
        }
        intervals.sort((left, right) -> Double.compare(left[0], right[0]));
        List<double[]> merged = new ArrayList<>();
        double[] current = intervals.get(0);
        for (int i = 1; i < intervals.size(); i++) {
            double[] next = intervals.get(i);
            if (next[0] <= current[1]) {
                if (next[1] > current[1]) {
                    current[1] = next[1];
                }
            } else {
                merged.add(current);
                current = next;
            }
        }
        merged.add(current);
        return merged;
    }

    private static double[] insideInterval(Point first, Point second,
            double minX, double minY, double maxX, double maxY) {
        double dx = second.x() - first.x();
        double dy = second.y() - first.y();
        double startT = 0.0;
        double endT = 1.0;
        if (dx == 0.0) {
            if (first.x() <= minX || first.x() >= maxX) {
                return null;
            }
        } else {
            double firstT = (minX - first.x()) / dx;
            double secondT = (maxX - first.x()) / dx;
            startT = Math.max(startT, Math.min(firstT, secondT));
            endT = Math.min(endT, Math.max(firstT, secondT));
            if (startT >= endT) {
                return null;
            }
        }
        if (dy == 0.0) {
            if (first.y() <= minY || first.y() >= maxY) {
                return null;
            }
        } else {
            double firstT = (minY - first.y()) / dy;
            double secondT = (maxY - first.y()) / dy;
            startT = Math.max(startT, Math.min(firstT, secondT));
            endT = Math.min(endT, Math.max(firstT, secondT));
            if (startT >= endT) {
                return null;
            }
        }
        return new double[] {startT, endT};
    }

    private static List<double[]> outsideIntervals(List<double[]> inside) {
        List<double[]> outside = new ArrayList<>();
        double cursor = 0.0;
        for (double[] range : inside) {
            double start = Math.max(0.0, Math.min(1.0, range[0]));
            double end = Math.max(0.0, Math.min(1.0, range[1]));
            if (end <= cursor) {
                continue;
            }
            if (start > cursor) {
                outside.add(new double[] {cursor, start});
            }
            cursor = end;
        }
        if (cursor < 1.0) {
            outside.add(new double[] {cursor, 1.0});
        }
        return outside;
    }

    private static Point pointAt(Point first, Point second, double t) {
        return new Point(first.x() + (second.x() - first.x()) * t,
                first.y() + (second.y() - first.y()) * t);
    }

    private static Point[] clipSegment(Point first, Point second, double minX, double minY,
            double maxX, double maxY) {
        double dx = second.x() - first.x();
        double dy = second.y() - first.y();
        double startT = 0.0;
        double endT = 1.0;
        if (dx == 0.0) {
            if (first.x() < minX || first.x() > maxX) {
                return null;
            }
        } else {
            double firstT = (minX - first.x()) / dx;
            double secondT = (maxX - first.x()) / dx;
            double enter = Math.min(firstT, secondT);
            double exit = Math.max(firstT, secondT);
            startT = Math.max(startT, enter);
            endT = Math.min(endT, exit);
            if (startT > endT) {
                return null;
            }
        }
        if (dy == 0.0) {
            if (first.y() < minY || first.y() > maxY) {
                return null;
            }
        } else {
            double firstT = (minY - first.y()) / dy;
            double secondT = (maxY - first.y()) / dy;
            double enter = Math.min(firstT, secondT);
            double exit = Math.max(firstT, secondT);
            startT = Math.max(startT, enter);
            endT = Math.min(endT, exit);
            if (startT > endT) {
                return null;
            }
        }
        Point start = startT == 0.0 ? first
                : new Point(first.x() + dx * startT, first.y() + dy * startT);
        Point end = endT == 1.0 ? second
                : new Point(first.x() + dx * endT, first.y() + dy * endT);
        return new Point[] {start, end};
    }

    private static void flush(List<List<Point>> parts, List<Point> current) {
        if (current.size() >= 2) {
            parts.add(List.copyOf(current));
        }
        current.clear();
    }

    private static boolean isFinite(Point point) {
        return Double.isFinite(point.x()) && Double.isFinite(point.y());
    }
}
