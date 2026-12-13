package com.avrix.api.regions;

import java.util.Objects;

/**
 * A closed three-dimensional region aligned with the world coordinate system.
 * <p>
 * Implementations are closed sets: points on a boundary belong to the region, vertical
 * ranges are inclusive, and shapes that only touch are considered intersecting.
 */
public sealed interface RegionShape permits Cuboid, Cylinder, Polygon {

    /**
     * Returns the minimum X coordinate of the region.
     *
     * @return inclusive minimum X coordinate
     */
    float minX();

    /**
     * Returns the minimum Y coordinate of the region.
     *
     * @return inclusive minimum Y coordinate
     */
    float minY();

    /**
     * Returns the minimum Z coordinate of the region.
     *
     * @return inclusive minimum Z coordinate
     */
    float minZ();

    /**
     * Returns the maximum X coordinate of the region.
     *
     * @return inclusive maximum X coordinate
     */
    float maxX();

    /**
     * Returns the maximum Y coordinate of the region.
     *
     * @return inclusive maximum Y coordinate
     */
    float maxY();

    /**
     * Returns the maximum Z coordinate of the region.
     *
     * @return inclusive maximum Z coordinate
     */
    float maxZ();

    /**
     * Checks whether the given point lies inside or on the boundary of this region.
     *
     * @param x X coordinate to test
     * @param y Y coordinate to test
     * @param z Z coordinate to test
     * @return {@code true} if the point belongs to this closed region
     */
    boolean contains(float x, float y, float z);

    /**
     * Checks whether this region intersects another region.
     * <p>
     * The check is inclusive: regions that only touch are considered intersecting.
     *
     * @param other region to test against
     * @return {@code true} if the regions share at least one point
     * @throws NullPointerException if {@code other} is {@code null}
     */
    default boolean intersects(RegionShape other) {
        Objects.requireNonNull(other, "other");
        return ShapeIntersections.intersects(this, other);
    }
}
