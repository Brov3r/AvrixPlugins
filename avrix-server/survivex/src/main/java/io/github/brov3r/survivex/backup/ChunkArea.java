package io.github.brov3r.survivex.backup;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Inclusive rectangle of chunk coordinates.
 * <p>
 * Coordinates are normalized so the minimum corner always precedes the maximum corner. Negative
 * coordinates are rejected because the Project Zomboid chunk grid starts at zero. The size is
 * computed with {@code long} arithmetic so extreme input can never overflow into a small count.
 *
 * @param minX smallest horizontal chunk index
 * @param minY smallest vertical chunk index
 * @param maxX largest horizontal chunk index
 * @param maxY largest vertical chunk index
 */
record ChunkArea(int minX, int minY, int maxX, int maxY) {

    private static final int MAX_EXPANDED_POINTS = 1_000_000;

    /**
     * Validates that the rectangle is ordered and non-negative.
     *
     * @throws IllegalArgumentException if a coordinate is negative or the corners are reversed
     */
    ChunkArea {
        if (minX < 0 || minY < 0 || maxX < 0 || maxY < 0) {
            throw new IllegalArgumentException("Chunk coordinates cannot be negative");
        }
        if (maxX < minX || maxY < minY) {
            throw new IllegalArgumentException("Chunk rectangle corners are reversed");
        }
    }

    /**
     * Creates a one-chunk rectangle.
     *
     * @param point chunk coordinate
     * @return rectangle containing only the supplied chunk
     * @throws NullPointerException if {@code point} is null
     */
    static ChunkArea single(ChunkPoint point) {
        return new ChunkArea(point.x(), point.y(), point.x(), point.y());
    }

    /**
     * Creates a normalized rectangle from two opposite corners.
     *
     * @param first  first corner
     * @param second opposite corner
     * @return inclusive rectangle that covers both corners
     * @throws NullPointerException     if a corner is null
     * @throws IllegalArgumentException if a coordinate is negative
     */
    static ChunkArea between(ChunkPoint first, ChunkPoint second) {
        return new ChunkArea(
                Math.min(first.x(), second.x()),
                Math.min(first.y(), second.y()),
                Math.max(first.x(), second.x()),
                Math.max(first.y(), second.y()));
    }

    /**
     * Parses two opposite corners from command arguments.
     *
     * @param x1 text of the first horizontal coordinate
     * @param y1 text of the first vertical coordinate
     * @param x2 text of the second horizontal coordinate
     * @param y2 text of the second vertical coordinate
     * @return parsed rectangle, or empty when a value is not a non-negative integer
     */
    static Optional<ChunkArea> parse(String x1, String y1, String x2, String y2) {
        if (x1 == null || y1 == null || x2 == null || y2 == null) {
            return Optional.empty();
        }
        try {
            ChunkPoint first = new ChunkPoint(Integer.parseInt(x1.strip()), Integer.parseInt(y1.strip()));
            ChunkPoint second = new ChunkPoint(Integer.parseInt(x2.strip()), Integer.parseInt(y2.strip()));
            return Optional.of(between(first, second));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /**
     * Returns the number of chunks on the horizontal axis.
     *
     * @return positive width in chunks
     */
    long width() {
        return (long) maxX - minX + 1L;
    }

    /**
     * Returns the number of chunks on the vertical axis.
     *
     * @return positive height in chunks
     */
    long height() {
        return (long) maxY - minY + 1L;
    }

    /**
     * Returns the total number of chunks in the rectangle.
     *
     * @return product of {@link #width()} and {@link #height()}
     */
    long count() {
        return width() * height();
    }

    /**
     * Expands the rectangle into individual chunk coordinates in row-major order.
     *
     * @return immutable list of every chunk in the rectangle
     * @throws IllegalArgumentException if the rectangle is too large to materialize in memory
     */
    List<ChunkPoint> points() {
        long count = count();
        if (count > MAX_EXPANDED_POINTS) {
            throw new IllegalArgumentException("Chunk rectangle is too large to expand: " + count);
        }
        List<ChunkPoint> result = new ArrayList<>((int) count);
        for (long y = minY; y <= maxY; y++) {
            for (long x = minX; x <= maxX; x++) {
                result.add(new ChunkPoint((int) x, (int) y));
            }
        }
        return List.copyOf(result);
    }
}
