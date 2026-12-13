package com.avrix.api.regions;

/**
 * An immutable two-dimensional point used as a polygon vertex.
 *
 * @param x X coordinate
 * @param y Y coordinate
 */
public record Point(float x, float y) {

    /**
     * Creates a point and validates its coordinates.
     *
     * @throws IllegalArgumentException if a coordinate is not finite or is out of range
     */
    public Point {
        ShapeIntersections.requireCoordinate(x, "x");
        ShapeIntersections.requireCoordinate(y, "y");
    }
}
