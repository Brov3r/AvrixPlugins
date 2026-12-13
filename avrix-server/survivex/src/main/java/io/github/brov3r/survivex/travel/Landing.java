package io.github.brov3r.survivex.travel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * Candidate landing tile with a deterministic preference order.
 * <p>
 * Candidates are ordered by their squared tile distance from a reference tile and then by
 * their coordinates, so equal-distance results are stable between calls.
 *
 * @param x               world tile X
 * @param y               world tile Y
 * @param z               world floor level
 * @param distanceSquared squared tile distance from the reference tile
 */
record Landing(int x, int y, int z, int distanceSquared) implements Comparable<Landing> {

    private static final Comparator<Landing> ORDER = Comparator
            .comparingInt(Landing::distanceSquared)
            .thenComparingInt(Landing::x)
            .thenComparingInt(Landing::y)
            .thenComparingInt(Landing::z);

    /**
     * Validates the candidate distance.
     *
     * @throws IllegalArgumentException if the squared distance is negative
     */
    Landing {
        if (distanceSquared < 0) {
            throw new IllegalArgumentException("Squared distance cannot be negative");
        }
    }

    /**
     * Compares candidates by distance and then by coordinates.
     *
     * @param other candidate to compare with
     * @return a negative value, zero or a positive value for the default ordering
     */
    @Override
    public int compareTo(Landing other) {
        return ORDER.compare(this, other);
    }

    /**
     * Creates a candidate positioned relative to a reference tile.
     *
     * @param x          world tile X
     * @param y          world tile Y
     * @param z          world floor level
     * @param referenceX reference tile X
     * @param referenceY reference tile Y
     * @return candidate with its squared distance from the reference tile
     */
    static Landing at(int x, int y, int z, int referenceX, int referenceY) {
        long dx = (long) x - referenceX;
        long dy = (long) y - referenceY;
        long distance = dx * dx + dy * dy;
        return new Landing(x, y, z, (int) Math.min(Integer.MAX_VALUE, distance));
    }

    /**
     * Builds a square area around a center tile, including the center itself.
     *
     * @param centerX center tile X
     * @param centerY center tile Y
     * @param z       world floor level
     * @param radius  non-negative tile radius
     * @return ordered candidates covering {@code [-radius, radius]} on both axes
     * @throws IllegalArgumentException if the radius is negative
     */
    static List<Landing> area(int centerX, int centerY, int z, int radius) {
        if (radius < 0) {
            throw new IllegalArgumentException("Radius cannot be negative");
        }
        List<Landing> candidates = new ArrayList<>();
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                candidates.add(at(centerX + dx, centerY + dy, z, centerX, centerY));
            }
        }
        candidates.sort(null);
        return List.copyOf(candidates);
    }

    /**
     * Builds an ordered area around a center tile without the center itself.
     *
     * @param centerX center tile X
     * @param centerY center tile Y
     * @param z       world floor level
     * @param radius  non-negative tile radius
     * @return ordered candidates excluding the center tile
     * @throws IllegalArgumentException if the radius is negative
     */
    static List<Landing> nearby(int centerX, int centerY, int z, int radius) {
        List<Landing> candidates = new ArrayList<>();
        for (Landing candidate : area(centerX, centerY, z, radius)) {
            if (candidate.x() != centerX || candidate.y() != centerY) {
                candidates.add(candidate);
            }
        }
        return List.copyOf(candidates);
    }

    /**
     * Samples unique tiles from an inclusive rectangular area.
     * <p>
     * Samples are returned in the order they were selected. When the requested count exceeds
     * the area capacity, every tile of the area is returned once.
     *
     * @param random random source
     * @param minX   inclusive minimum tile X
     * @param minY   inclusive minimum tile Y
     * @param maxX   inclusive maximum tile X
     * @param maxY   inclusive maximum tile Y
     * @param count  requested sample count, zero or greater
     * @return unique sampled tiles at floor level {@code 0}
     * @throws NullPointerException     if the random source is {@code null}
     * @throws IllegalArgumentException if the bounds are inverted or the count is negative
     */
    static List<Landing> scatter(Random random, int minX, int minY, int maxX, int maxY, int count) {
        Objects.requireNonNull(random, "random");
        if (minX > maxX || minY > maxY) {
            throw new IllegalArgumentException("Invalid sample bounds");
        }
        if (count < 0) {
            throw new IllegalArgumentException("Sample count cannot be negative");
        }

        long width = (long) maxX - minX + 1;
        long height = (long) maxY - minY + 1;
        long capacity = width * height;
        int wanted = (int) Math.min((long) count, capacity);
        List<Landing> samples = new ArrayList<>(wanted);
        Set<Long> seen = new HashSet<>();
        long attempts = (long) wanted * 8 + 64;
        while (samples.size() < wanted && attempts-- > 0) {
            addSample(seen, samples, Math.floorMod(random.nextLong(), capacity), width, minX, minY);
        }
        long cursor = Math.floorMod(random.nextLong(), capacity);
        while (samples.size() < wanted) {
            addSample(seen, samples, cursor, width, minX, minY);
            cursor = (cursor + 1) % capacity;
        }
        return List.copyOf(samples);
    }

    /**
     * Checks whether a tile lies inside inclusive map bounds.
     *
     * @param x    tile X
     * @param y    tile Y
     * @param minX inclusive minimum X
     * @param minY inclusive minimum Y
     * @param maxX inclusive maximum X
     * @param maxY inclusive maximum Y
     * @return {@code true} if both coordinates are within the bounds
     */
    static boolean inside(int x, int y, int minX, int minY, int maxX, int maxY) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY;
    }

    /**
     * Adds a sampled tile unless it was already selected.
     *
     * @param seen    keys of the tiles selected so far
     * @param samples selected tiles in insertion order
     * @param index   linear index inside the sampled area
     * @param width   area width in tiles
     * @param minX    inclusive minimum tile X
     * @param minY    inclusive minimum tile Y
     */
    private static void addSample(Set<Long> seen, List<Landing> samples, long index, long width,
                                  int minX, int minY) {
        int x = (int) (minX + index % width);
        int y = (int) (minY + index / width);
        long key = ((long) x << Integer.SIZE) ^ (y & 0xFFFFFFFFL);
        if (seen.add(key)) {
            samples.add(new Landing(x, y, 0, 0));
        }
    }
}
