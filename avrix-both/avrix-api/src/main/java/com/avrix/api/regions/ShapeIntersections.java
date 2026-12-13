package com.avrix.api.regions;

import java.util.List;
import java.util.Objects;

/**
 * Shared validation and geometry operations for {@link RegionShape} implementations.
 */
final class ShapeIntersections {

    private static final float MAX_COORDINATE = 10_000_000.0f;

    private ShapeIntersections() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static void requireCoordinate(float value, String name) {
        if (!Float.isFinite(value) || Math.abs(value) > MAX_COORDINATE) {
            throw new IllegalArgumentException(
                    name + " must be finite and between -" + MAX_COORDINATE + " and " + MAX_COORDINATE);
        }
    }

    static void requireRadius(float radius) {
        requireCoordinate(radius, "radius");
        if (radius <= 0.0f) {
            throw new IllegalArgumentException("radius must be greater than zero");
        }
    }

    static void requireMinMax(String minName, float min, String maxName, float max) {
        requireCoordinate(min, minName);
        requireCoordinate(max, maxName);
        if (min > max) {
            throw new IllegalArgumentException(minName + " must not exceed " + maxName);
        }
    }

    static boolean intersects(RegionShape first, RegionShape second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (!boundingBoxesOverlap(first, second)) {
            return false;
        }
        return switch (first) {
            case Cuboid cuboid -> switch (second) {
                case Cuboid other -> true;
                case Cylinder other -> cuboidIntersectsCylinder(cuboid, other);
                case Polygon other -> cuboidIntersectsPolygon(cuboid, other);
                default -> throw unsupportedShape(second);
            };
            case Cylinder cylinder -> switch (second) {
                case Cuboid other -> cuboidIntersectsCylinder(other, cylinder);
                case Cylinder other -> cylinderIntersectsCylinder(cylinder, other);
                case Polygon other -> cylinderIntersectsPolygon(cylinder, other);
                default -> throw unsupportedShape(second);
            };
            case Polygon polygon -> switch (second) {
                case Cuboid other -> cuboidIntersectsPolygon(other, polygon);
                case Cylinder other -> cylinderIntersectsPolygon(other, polygon);
                case Polygon other -> polygonIntersectsPolygon(polygon, other);
                default -> throw unsupportedShape(second);
            };
            default -> throw unsupportedShape(first);
        };
    }

    private static IllegalArgumentException unsupportedShape(RegionShape shape) {
        return new IllegalArgumentException("Unsupported region shape: " + shape.getClass().getName());
    }

    private static boolean boundingBoxesOverlap(RegionShape first, RegionShape second) {
        return first.minX() <= second.maxX() && second.minX() <= first.maxX()
                && first.minY() <= second.maxY() && second.minY() <= first.maxY()
                && first.minZ() <= second.maxZ() && second.minZ() <= first.maxZ();
    }

    private static boolean cuboidIntersectsCylinder(Cuboid cuboid, Cylinder cylinder) {
        double closestX = clamp(cylinder.centerX(), cuboid.minX(), cuboid.maxX());
        double closestY = clamp(cylinder.centerY(), cuboid.minY(), cuboid.maxY());
        double offsetX = closestX - cylinder.centerX();
        double offsetY = closestY - cylinder.centerY();
        double radius = cylinder.radius();
        return offsetX * offsetX + offsetY * offsetY <= radius * radius;
    }

    private static boolean cylinderIntersectsCylinder(Cylinder first, Cylinder second) {
        double offsetX = (double) first.centerX() - second.centerX();
        double offsetY = (double) first.centerY() - second.centerY();
        double radius = (double) first.radius() + second.radius();
        return offsetX * offsetX + offsetY * offsetY <= radius * radius;
    }

    private static boolean cuboidIntersectsPolygon(Cuboid cuboid, Polygon polygon) {
        List<Point> points = polygon.points();
        int size = points.size();
        for (int i = 0; i < size; i++) {
            Point point = points.get(i);
            if (pointInRectangle(point.x(), point.y(), cuboid.minX(), cuboid.minY(),
                    cuboid.maxX(), cuboid.maxY())) {
                return true;
            }
        }
        if (polygonContains(points, cuboid.minX(), cuboid.minY())
                || polygonContains(points, cuboid.minX(), cuboid.maxY())
                || polygonContains(points, cuboid.maxX(), cuboid.minY())
                || polygonContains(points, cuboid.maxX(), cuboid.maxY())) {
            return true;
        }
        int previousIndex = size - 1;
        for (int i = 0; i < size; i++) {
            Point start = points.get(previousIndex);
            Point end = points.get(i);
            if (segmentIntersectsRectangle(start.x(), start.y(), end.x(), end.y(),
                    cuboid.minX(), cuboid.minY(), cuboid.maxX(), cuboid.maxY())) {
                return true;
            }
            previousIndex = i;
        }
        return false;
    }

    private static boolean cylinderIntersectsPolygon(Cylinder cylinder, Polygon polygon) {
        List<Point> points = polygon.points();
        int size = points.size();
        if (polygonContains(points, cylinder.centerX(), cylinder.centerY())) {
            return true;
        }
        double radius = cylinder.radius();
        double radiusSquared = radius * radius;
        int previousIndex = size - 1;
        for (int i = 0; i < size; i++) {
            Point start = points.get(previousIndex);
            Point end = points.get(i);
            double distanceSquared = pointSegmentDistanceSquared(
                    cylinder.centerX(), cylinder.centerY(), start.x(), start.y(), end.x(), end.y());
            if (distanceSquared <= radiusSquared) {
                return true;
            }
            previousIndex = i;
        }
        return false;
    }

    private static boolean polygonIntersectsPolygon(Polygon first, Polygon second) {
        List<Point> firstPoints = first.points();
        List<Point> secondPoints = second.points();
        Point firstPoint = firstPoints.get(0);
        if (polygonContains(secondPoints, firstPoint.x(), firstPoint.y())) {
            return true;
        }
        Point secondPoint = secondPoints.get(0);
        if (polygonContains(firstPoints, secondPoint.x(), secondPoint.y())) {
            return true;
        }
        int firstSize = firstPoints.size();
        int secondSize = secondPoints.size();
        for (int i = 0; i < firstSize; i++) {
            int firstNext = (i + 1) % firstSize;
            Point firstStart = firstPoints.get(i);
            Point firstEnd = firstPoints.get(firstNext);
            for (int j = 0; j < secondSize; j++) {
                int secondNext = (j + 1) % secondSize;
                Point secondStart = secondPoints.get(j);
                Point secondEnd = secondPoints.get(secondNext);
                if (segmentsIntersect(firstStart.x(), firstStart.y(), firstEnd.x(), firstEnd.y(),
                        secondStart.x(), secondStart.y(), secondEnd.x(), secondEnd.y())) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean polygonContains(List<Point> points, float x, float y) {
        double pointX = x;
        double pointY = y;
        int size = points.size();
        boolean inside = false;
        int previousIndex = size - 1;
        for (int i = 0; i < size; i++) {
            Point current = points.get(i);
            Point previous = points.get(previousIndex);
            double currentX = current.x();
            double currentY = current.y();
            double previousX = previous.x();
            double previousY = previous.y();
            if (pointOnSegment(pointX, pointY, previousX, previousY, currentX, currentY)) {
                return true;
            }
            if ((currentY > pointY) != (previousY > pointY)) {
                double intersectionX = previousX
                        + (pointY - previousY) * (currentX - previousX) / (currentY - previousY);
                if (pointX < intersectionX) {
                    inside = !inside;
                }
            }
            previousIndex = i;
        }
        return inside;
    }

    static boolean segmentsIntersect(
            double ax, double ay, double bx, double by,
            double cx, double cy, double dx, double dy) {
        double firstSideStart = cross(cx, cy, dx, dy, ax, ay);
        double firstSideEnd = cross(cx, cy, dx, dy, bx, by);
        double secondSideStart = cross(ax, ay, bx, by, cx, cy);
        double secondSideEnd = cross(ax, ay, bx, by, dx, dy);
        boolean firstSpanCrosses = (firstSideStart > 0.0 && firstSideEnd < 0.0)
                || (firstSideStart < 0.0 && firstSideEnd > 0.0);
        boolean secondSpanCrosses = (secondSideStart > 0.0 && secondSideEnd < 0.0)
                || (secondSideStart < 0.0 && secondSideEnd > 0.0);
        if (firstSpanCrosses && secondSpanCrosses) {
            return true;
        }
        return pointOnSegment(ax, ay, cx, cy, dx, dy)
                || pointOnSegment(bx, by, cx, cy, dx, dy)
                || pointOnSegment(cx, cy, ax, ay, bx, by)
                || pointOnSegment(dx, dy, ax, ay, bx, by);
    }

    private static boolean segmentIntersectsRectangle(
            double ax, double ay, double bx, double by,
            double minX, double minY, double maxX, double maxY) {
        return segmentsIntersect(ax, ay, bx, by, minX, minY, maxX, minY)
                || segmentsIntersect(ax, ay, bx, by, maxX, minY, maxX, maxY)
                || segmentsIntersect(ax, ay, bx, by, maxX, maxY, minX, maxY)
                || segmentsIntersect(ax, ay, bx, by, minX, maxY, minX, minY);
    }

    private static boolean pointInRectangle(
            double x, double y, double minX, double minY, double maxX, double maxY) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY;
    }

    private static boolean pointOnSegment(
            double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared == 0.0) {
            return px == ax && py == ay;
        }
        double projection = (px - ax) * dx + (py - ay) * dy;
        if (projection < 0.0 || projection > lengthSquared) {
            return false;
        }
        return dx * (py - ay) - dy * (px - ax) == 0.0;
    }

    private static double pointSegmentDistanceSquared(
            double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared == 0.0) {
            double offsetX = px - ax;
            double offsetY = py - ay;
            return offsetX * offsetX + offsetY * offsetY;
        }
        double t = ((px - ax) * dx + (py - ay) * dy) / lengthSquared;
        if (t < 0.0) {
            t = 0.0;
        } else if (t > 1.0) {
            t = 1.0;
        }
        double offsetX = px - (ax + t * dx);
        double offsetY = py - (ay + t * dy);
        return offsetX * offsetX + offsetY * offsetY;
    }

    private static double cross(
            double ax, double ay, double bx, double by, double cx, double cy) {
        return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
