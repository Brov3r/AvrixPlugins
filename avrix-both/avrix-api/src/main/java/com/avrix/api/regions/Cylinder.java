package com.avrix.api.regions;

import com.avrix.api.utils.WorldDistanceUtils;

/**
 * A vertical cylinder region with inclusive vertical bounds.
 *
 * @param centerX X coordinate of the horizontal center
 * @param centerY Y coordinate of the horizontal center
 * @param radius horizontal radius, greater than zero
 * @param minZ minimum Z coordinate
 * @param maxZ maximum Z coordinate
 */
public record Cylinder(float centerX, float centerY, float radius, float minZ, float maxZ)
        implements RegionShape {

    /**
     * Creates a cylinder and validates its parameters.
     *
     * @throws IllegalArgumentException if a coordinate is not finite, is out of range,
     *                                  the radius is not positive, or the vertical range is inverted
     */
    public Cylinder {
        ShapeIntersections.requireCoordinate(centerX, "centerX");
        ShapeIntersections.requireCoordinate(centerY, "centerY");
        ShapeIntersections.requireRadius(radius);
        ShapeIntersections.requireMinMax("minZ", minZ, "maxZ", maxZ);
    }

    /**
     * Returns the minimum X coordinate of this cylinder's bounding box.
     *
     * @return inclusive minimum X of the bounding box
     */
    @Override
    public float minX() {
        return centerX - radius;
    }

    /**
     * Returns the minimum Y coordinate of this cylinder's bounding box.
     *
     * @return inclusive minimum Y of the bounding box
     */
    @Override
    public float minY() {
        return centerY - radius;
    }

    /**
     * Returns the maximum X coordinate of this cylinder's bounding box.
     *
     * @return inclusive maximum X of the bounding box
     */
    @Override
    public float maxX() {
        return centerX + radius;
    }

    /**
     * Returns the maximum Y coordinate of this cylinder's bounding box.
     *
     * @return inclusive maximum Y of the bounding box
     */
    @Override
    public float maxY() {
        return centerY + radius;
    }

    /**
     * Checks whether the given point lies inside or on the boundary of this cylinder.
     *
     * @param x X coordinate to test
     * @param y Y coordinate to test
     * @param z Z coordinate to test
     * @return {@code true} if the point belongs to this cylinder
     */
    @Override
    public boolean contains(float x, float y, float z) {
        return z >= minZ && z <= maxZ
                && WorldDistanceUtils.isWithinRadius(centerX, centerY, x, y, radius);
    }
}
