package com.avrix.api.regions;

import java.util.List;
import java.util.Objects;

/**
 * An immutable vertical prism whose horizontal cross-section is a simple polygon.
 * <p>
 * The polygon may be convex or concave. Boundary points belong to the region, and the
 * vertical range is inclusive.
 */
public final class Polygon implements RegionShape {

    private static final int MIN_VERTICES = 3;
    private static final int MAX_VERTICES = 1024;

    private final List<Point> points;
    private final float minZ;
    private final float maxZ;
    private final float minX;
    private final float minY;
    private final float maxX;
    private final float maxY;

    /**
     * Creates a polygon prism from its vertices and vertical range.
     * <p>
     * The vertex list is copied and must describe a simple polygon with a nonzero area.
     * Vertices may not be repeated, including the first vertex at the end of the list.
     *
     * @param points polygon vertices in order, from 3 to 1024 points
     * @param minZ   minimum Z coordinate
     * @param maxZ   maximum Z coordinate
     * @throws NullPointerException     if {@code points} or any vertex is {@code null}
     * @throws IllegalArgumentException if the vertex count is out of range, the polygon is not simple,
     *                                  its area is zero, or the vertical range is invalid
     */
    public Polygon(List<Point> points, float minZ, float maxZ) {
        Objects.requireNonNull(points, "points");
        if (points.size() < MIN_VERTICES || points.size() > MAX_VERTICES) {
            throw new IllegalArgumentException(
                    "A polygon must have between " + MIN_VERTICES + " and " + MAX_VERTICES + " vertices");
        }
        this.points = List.copyOf(points);
        ShapeIntersections.requireMinMax("minZ", minZ, "maxZ", maxZ);
        this.minZ = minZ;
        this.maxZ = maxZ;
        validateVertices();
        float verticesMinX = Float.POSITIVE_INFINITY;
        float verticesMinY = Float.POSITIVE_INFINITY;
        float verticesMaxX = Float.NEGATIVE_INFINITY;
        float verticesMaxY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < this.points.size(); i++) {
            Point point = this.points.get(i);
            verticesMinX = Math.min(verticesMinX, point.x());
            verticesMinY = Math.min(verticesMinY, point.y());
            verticesMaxX = Math.max(verticesMaxX, point.x());
            verticesMaxY = Math.max(verticesMaxY, point.y());
        }
        this.minX = verticesMinX;
        this.minY = verticesMinY;
        this.maxX = verticesMaxX;
        this.maxY = verticesMaxY;
    }

    /**
     * Returns the immutable vertex list of this polygon.
     *
     * @return polygon vertices in order
     */
    public List<Point> points() {
        return points;
    }

    /**
     * Returns the inclusive minimum Z coordinate.
     *
     * @return minimum Z coordinate
     */
    @Override
    public float minZ() {
        return minZ;
    }

    /**
     * Returns the inclusive maximum Z coordinate.
     *
     * @return maximum Z coordinate
     */
    @Override
    public float maxZ() {
        return maxZ;
    }

    /**
     * Returns the minimum X coordinate of the polygon's bounding box.
     *
     * @return minimum X coordinate
     */
    @Override
    public float minX() {
        return minX;
    }

    /**
     * Returns the minimum Y coordinate of the polygon's bounding box.
     *
     * @return minimum Y coordinate
     */
    @Override
    public float minY() {
        return minY;
    }

    /**
     * Returns the maximum X coordinate of the polygon's bounding box.
     *
     * @return maximum X coordinate
     */
    @Override
    public float maxX() {
        return maxX;
    }

    /**
     * Returns the maximum Y coordinate of the polygon's bounding box.
     *
     * @return maximum Y coordinate
     */
    @Override
    public float maxY() {
        return maxY;
    }

    /**
     * Checks whether the given point lies inside or on the boundary of this polygon prism.
     *
     * @param x X coordinate to test
     * @param y Y coordinate to test
     * @param z Z coordinate to test
     * @return {@code true} if the point belongs to this closed region
     */
    @Override
    public boolean contains(float x, float y, float z) {
        return z >= minZ && z <= maxZ
                && x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && ShapeIntersections.polygonContains(points, x, y);
    }

    /**
     * Compares this polygon with another object by vertices and vertical range.
     *
     * @param obj object to compare with
     * @return {@code true} if {@code obj} is a polygon with equal vertices and vertical range
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Polygon other)) {
            return false;
        }
        return Float.compare(minZ, other.minZ) == 0
                && Float.compare(maxZ, other.maxZ) == 0
                && points.equals(other.points);
    }

    /**
     * Returns a hash code consistent with {@link #equals(Object)}.
     *
     * @return hash code of the vertices and vertical range
     */
    @Override
    public int hashCode() {
        return Objects.hash(points, minZ, maxZ);
    }

    private void validateVertices() {
        int size = points.size();
        for (int i = 0; i < size; i++) {
            Point first = points.get(i);
            for (int j = i + 1; j < size; j++) {
                Point second = points.get(j);
                if (first.x() == second.x() && first.y() == second.y()) {
                    throw new IllegalArgumentException("Polygon vertices must be distinct");
                }
            }
        }

        double area = 0.0;
        int previousIndex = size - 1;
        for (int i = 0; i < size; i++) {
            Point previous = points.get(previousIndex);
            Point current = points.get(i);
            area += (double) previous.x() * current.y() - (double) current.x() * previous.y();
            previousIndex = i;
        }
        if (area == 0.0) {
            throw new IllegalArgumentException("Polygon area must be nonzero");
        }

        for (int i = 0; i < size; i++) {
            int next = (i + 1) % size;
            Point firstStart = points.get(i);
            Point firstEnd = points.get(next);
            for (int j = i + 1; j < size; j++) {
                int otherNext = (j + 1) % size;
                if (j == next || otherNext == i) {
                    continue;
                }
                Point secondStart = points.get(j);
                Point secondEnd = points.get(otherNext);
                boolean intersects = ShapeIntersections.segmentsIntersect(
                        firstStart.x(), firstStart.y(), firstEnd.x(), firstEnd.y(),
                        secondStart.x(), secondStart.y(), secondEnd.x(), secondEnd.y());
                if (intersects) {
                    throw new IllegalArgumentException("Polygon must be simple and must not self-intersect");
                }
            }
        }
    }
}
