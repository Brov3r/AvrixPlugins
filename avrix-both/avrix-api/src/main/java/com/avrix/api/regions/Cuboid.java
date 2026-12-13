package com.avrix.api.regions;

/**
 * An axis-aligned box region with inclusive bounds.
 *
 * @param minX minimum X coordinate
 * @param minY minimum Y coordinate
 * @param minZ minimum Z coordinate
 * @param maxX maximum X coordinate
 * @param maxY maximum Y coordinate
 * @param maxZ maximum Z coordinate
 */
public record Cuboid(float minX, float minY, float minZ, float maxX, float maxY, float maxZ)
        implements RegionShape {

    /**
     * Creates a cuboid and validates its bounds.
     *
     * @throws IllegalArgumentException if a coordinate is not finite, is out of range,
     *                                  or a minimum exceeds its maximum
     */
    public Cuboid {
        ShapeIntersections.requireMinMax("minX", minX, "maxX", maxX);
        ShapeIntersections.requireMinMax("minY", minY, "maxY", maxY);
        ShapeIntersections.requireMinMax("minZ", minZ, "maxZ", maxZ);
    }

    /**
     * Checks whether the given point lies inside or on the boundary of this cuboid.
     *
     * @param x X coordinate to test
     * @param y Y coordinate to test
     * @param z Z coordinate to test
     * @return {@code true} if the point belongs to this cuboid
     */
    @Override
    public boolean contains(float x, float y, float z) {
        return x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && z >= minZ && z <= maxZ;
    }
}
