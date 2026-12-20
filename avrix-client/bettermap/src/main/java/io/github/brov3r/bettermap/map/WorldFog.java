package io.github.brov3r.bettermap.map;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of world fog sampled at block centers for a clamped cell region.
 */
final class WorldFog {
    private static final int CELL_SIZE = 256;
    static final int BLOCK_SIZE = 32;
    private static final int BLOCKS_PER_CELL = 8;
    private static final int MAX_CELLS = 32;
    private static final int OVERVIEW_MAX_CELLS = 128;

    private static final byte UNKNOWN = 0;
    private static final byte KNOWN = 1;
    private static final byte VISITED = 2;

    private final int minCellX;
    private final int minCellY;
    private final int maxCellX;
    private final int maxCellY;
    private final int columns;
    private final int rows;
    private final FogMask mask;
    private final byte[] states;
    private final int[] summed;
    private final List<PreviewDiscovery.Band> bands;

    private WorldFog(int minCellX, int minCellY, int maxCellX, int maxCellY,
                     int columns, int rows, byte[] states) {
        this.minCellX = minCellX;
        this.minCellY = minCellY;
        this.maxCellX = maxCellX;
        this.maxCellY = maxCellY;
        this.columns = columns;
        this.rows = rows;
        this.states = states;
        this.summed = buildSummed(states, columns, rows);
        this.bands = buildBands();
        this.mask = FogMask.create(this);
    }

    FogMask mask() {
        return mask;
    }

    int opacity(int col, int row) {
        if (col < 0 || row < 0 || col >= columns || row >= rows) {
            return 255;
        }
        return switch (states[row * columns + col]) {
            case VISITED -> 0;
            case KNOWN -> 128;
            default -> 255;
        };
    }

    /**
     * Captures a fog snapshot from visited and known world-point predicates.
     *
     * @param minCellX first inclusive cell column of the clamped region
     * @param minCellY first inclusive cell row of the clamped region
     * @param maxCellX last inclusive cell column of the clamped region
     * @param maxCellY last inclusive cell row of the clamped region
     * @param visited predicate reporting visited world points
     * @param known predicate reporting known world points
     * @return immutable fog snapshot for the requested region
     * @throws IllegalArgumentException when the inclusive region is empty or larger than 32 by 32 cells
     */
    static WorldFog capture(int minCellX, int minCellY, int maxCellX, int maxCellY,
                            Probe visited, Probe known) {
        return capture(minCellX, minCellY, maxCellX, maxCellY, visited, known, null, MAX_CELLS);
    }

    /**
     * Captures a fog snapshot, reusing the previous snapshot when bounds and sampled states are unchanged.
     *
     * @param minCellX first inclusive cell column of the clamped region
     * @param minCellY first inclusive cell row of the clamped region
     * @param maxCellX last inclusive cell column of the clamped region
     * @param maxCellY last inclusive cell row of the clamped region
     * @param visited predicate reporting visited world points
     * @param known predicate reporting known world points
     * @param previous previously captured snapshot to reuse when unchanged, may be null
     * @return immutable fog snapshot for the requested region, or the previous snapshot when equal
     * @throws IllegalArgumentException when the inclusive region is empty or larger than 32 by 32 cells
     */
    static WorldFog capture(int minCellX, int minCellY, int maxCellX, int maxCellY,
                            Probe visited, Probe known, WorldFog previous) {
        return capture(minCellX, minCellY, maxCellX, maxCellY, visited, known, previous, MAX_CELLS);
    }

    /**
     * Captures an overview fog snapshot covering at most 128 by 128 cells.
     *
     * @param minCellX first inclusive cell column of the clamped region
     * @param minCellY first inclusive cell row of the clamped region
     * @param maxCellX last inclusive cell column of the clamped region
     * @param maxCellY last inclusive cell row of the clamped region
     * @param visited predicate reporting visited world points
     * @param known predicate reporting known world points
     * @param previous previously captured snapshot to reuse when unchanged, may be null
     * @return immutable fog snapshot for the requested region, or the previous snapshot when equal
     * @throws IllegalArgumentException when the inclusive region is empty or larger than 128 by 128 cells
     */
    static WorldFog captureOverview(int minCellX, int minCellY, int maxCellX, int maxCellY,
                                    Probe visited, Probe known, WorldFog previous) {
        return capture(minCellX, minCellY, maxCellX, maxCellY, visited, known,
                previous, OVERVIEW_MAX_CELLS);
    }

    private static WorldFog capture(int minCellX, int minCellY, int maxCellX, int maxCellY,
                                    Probe visited, Probe known, WorldFog previous, int limit) {
        long widthCells = (long) maxCellX - minCellX + 1L;
        long heightCells = (long) maxCellY - minCellY + 1L;
        if (widthCells <= 0 || widthCells > limit || heightCells <= 0 || heightCells > limit) {
            throw new IllegalArgumentException(
                    "World fog region must cover between 1 and " + limit + " cells per axis");
        }
        Objects.requireNonNull(visited, "visited");
        Objects.requireNonNull(known, "known");

        int columns = (int) widthCells * BLOCKS_PER_CELL;
        int rows = (int) heightCells * BLOCKS_PER_CELL;
        byte[] states = new byte[columns * rows];
        int minBlockX = minCellX * BLOCKS_PER_CELL;
        int minBlockY = minCellY * BLOCKS_PER_CELL;
        for (int row = 0; row < rows; row++) {
            int sampleY = (minBlockY + row) * BLOCK_SIZE + BLOCK_SIZE / 2;
            for (int column = 0; column < columns; column++) {
                int sampleX = (minBlockX + column) * BLOCK_SIZE + BLOCK_SIZE / 2;
                byte state = UNKNOWN;
                if (visited.test(sampleX, sampleY)) {
                    state = VISITED;
                } else if (known.test(sampleX, sampleY)) {
                    state = KNOWN;
                }
                states[row * columns + column] = state;
            }
        }
        if (sameSnapshot(previous, minCellX, minCellY, maxCellX, maxCellY, states)) {
            return previous;
        }
        return new WorldFog(minCellX, minCellY, maxCellX, maxCellY, columns, rows, states);
    }

    /**
     * Reports whether a world point lies inside the snapshot bounds.
     *
     * @param point world map point to test
     * @return true when the point lies in the half-open snapshot region
     */
    boolean contains(MapScene.Point point) {
        double x = point.x();
        double y = point.y();
        return x >= left() && x < right() && y >= top() && y < bottom();
    }

    /**
     * Reports whether a world point is visited or known inside the snapshot bounds.
     *
     * @param point world map point to test
     * @return true when the enclosing block is known or visited and lies inside the snapshot
     */
    boolean known(MapScene.Point point) {
        return known(point.x(), point.y());
    }

    boolean known(double x, double y) {
        if (!(x >= left() && x < right() && y >= top() && y < bottom())) {
            return false;
        }
        int column = (int) Math.floor(x / BLOCK_SIZE) - minCellX * BLOCKS_PER_CELL;
        int row = (int) Math.floor(y / BLOCK_SIZE) - minCellY * BLOCKS_PER_CELL;
        return states[row * columns + column] != UNKNOWN;
    }

    /**
     * Returns the cached immutable discovery bands of the snapshot.
     *
     * @return unmodifiable list of consecutive unknown or known runs, skipping visited blocks
     */
    List<PreviewDiscovery.Band> bands() {
        return bands;
    }

    /**
     * Reports whether an inclusive world AABB intersects at least one known or visited block.
     *
     * @param minX inclusive left world coordinate of the rectangle
     * @param minY inclusive top world coordinate of the rectangle
     * @param maxX inclusive right world coordinate of the rectangle
     * @param maxY inclusive bottom world coordinate of the rectangle
     * @return true when the clipped rectangle contains a non-unknown block, false outside the snapshot,
     *         for inverted bounds or when any coordinate is NaN
     */
    boolean intersectsKnown(double minX, double minY, double maxX, double maxY) {
        if (Double.isNaN(minX) || Double.isNaN(minY) || Double.isNaN(maxX) || Double.isNaN(maxY)
                || minX > maxX || minY > maxY) {
            return false;
        }
        if (maxX < left() || minX >= right() || maxY < top() || minY >= bottom()) {
            return false;
        }
        double clippedMinX = Math.max(minX, left());
        double clippedMaxX = Math.min(maxX, right());
        double clippedMinY = Math.max(minY, top());
        double clippedMaxY = Math.min(maxY, bottom());
        int colMin = (int) Math.floor((clippedMinX - left()) / BLOCK_SIZE);
        int colMax = Math.min(columns - 1, (int) Math.floor((clippedMaxX - left()) / BLOCK_SIZE));
        int rowMin = (int) Math.floor((clippedMinY - top()) / BLOCK_SIZE);
        int rowMax = Math.min(rows - 1, (int) Math.floor((clippedMaxY - top()) / BLOCK_SIZE));
        int stride = columns + 1;
        int count = summed[(rowMax + 1) * stride + colMax + 1]
                - summed[rowMin * stride + colMax + 1]
                - summed[(rowMax + 1) * stride + colMin]
                + summed[rowMin * stride + colMin];
        return count > 0;
    }

    /**
     * Reports whether another snapshot has identical cell bounds and block states.
     *
     * @param other snapshot to compare with, may be null
     * @return true when both snapshots cover the same bounds and contain equal states
     */
    boolean sameAs(WorldFog other) {
        return sameSnapshot(other, minCellX, minCellY, maxCellX, maxCellY, states);
    }

    /**
     * Reports whether another snapshot covers identical bounds and has the same known-or-visited availability.
     *
     * @param other snapshot to compare with, may be null
     * @return true when both snapshots cover the same bounds and every block has equal availability,
     *         regardless of whether it is known or visited
     */
    boolean sameKnowledge(WorldFog other) {
        if (this == other) {
            return true;
        }
        return other != null
                && minCellX == other.minCellX
                && minCellY == other.minCellY
                && maxCellX == other.maxCellX
                && maxCellY == other.maxCellY
                && Arrays.equals(summed, other.summed);
    }

    /**
     * Returns the inclusive left world coordinate of the snapshot.
     *
     * @return left world boundary
     */
    int left() {
        return minCellX * CELL_SIZE;
    }

    /**
     * Returns the inclusive top world coordinate of the snapshot.
     *
     * @return top world boundary
     */
    int top() {
        return minCellY * CELL_SIZE;
    }

    /**
     * Returns the exclusive right world coordinate of the snapshot.
     *
     * @return right world boundary
     */
    int right() {
        return (maxCellX + 1) * CELL_SIZE;
    }

    /**
     * Returns the exclusive bottom world coordinate of the snapshot.
     *
     * @return bottom world boundary
     */
    int bottom() {
        return (maxCellY + 1) * CELL_SIZE;
    }

    private static boolean sameSnapshot(WorldFog snapshot, int minCellX, int minCellY,
                                        int maxCellX, int maxCellY, byte[] states) {
        return snapshot != null
                && snapshot.minCellX == minCellX
                && snapshot.minCellY == minCellY
                && snapshot.maxCellX == maxCellX
                && snapshot.maxCellY == maxCellY
                && Arrays.equals(snapshot.states, states);
    }

    private static int[] buildSummed(byte[] states, int columns, int rows) {
        int stride = columns + 1;
        int[] summed = new int[(rows + 1) * stride];
        for (int row = 0; row < rows; row++) {
            int rowTotal = 0;
            for (int column = 0; column < columns; column++) {
                if (states[row * columns + column] != UNKNOWN) {
                    rowTotal++;
                }
                summed[(row + 1) * stride + column + 1] =
                        summed[row * stride + column + 1] + rowTotal;
            }
        }
        return summed;
    }

    private List<PreviewDiscovery.Band> buildBands() {
        byte uniform = states[0];
        boolean allSame = true;
        for (int index = 1; index < states.length; index++) {
            if (states[index] != uniform) {
                allSame = false;
                break;
            }
        }
        if (allSame) {
            if (uniform == VISITED) {
                return List.of();
            }
            return List.of(new PreviewDiscovery.Band(
                    left(), top(), right() - left(), bottom() - top(), uniform == KNOWN));
        }
        boolean mergeRows = columns > MAX_CELLS * BLOCKS_PER_CELL || rows > MAX_CELLS * BLOCKS_PER_CELL;
        List<PreviewDiscovery.Band> result = new ArrayList<>();
        int minBlockX = minCellX * BLOCKS_PER_CELL;
        int minBlockY = minCellY * BLOCKS_PER_CELL;
        for (int row = 0; row < rows; ) {
            int rowSpan = 1;
            if (mergeRows) {
                while (row + rowSpan < rows && rowsEqual(row, row + rowSpan)) {
                    rowSpan++;
                }
            }
            int column = 0;
            while (column < columns) {
                byte state = states[row * columns + column];
                if (state == VISITED) {
                    column++;
                    continue;
                }
                int start = column;
                while (column < columns && states[row * columns + column] == state) {
                    column++;
                }
                result.add(new PreviewDiscovery.Band(
                        (minBlockX + start) * BLOCK_SIZE,
                        (minBlockY + row) * BLOCK_SIZE,
                        (column - start) * BLOCK_SIZE,
                        rowSpan * BLOCK_SIZE,
                        state == KNOWN));
            }
            row += rowSpan;
        }
        return List.copyOf(result);
    }

    private boolean rowsEqual(int firstRow, int secondRow) {
        int firstStart = firstRow * columns;
        int secondStart = secondRow * columns;
        return Arrays.equals(states, firstStart, firstStart + columns,
                states, secondStart, secondStart + columns);
    }

    /**
     * Box-free predicate over world sample coordinates.
     */
    @FunctionalInterface
    interface Probe {
        /**
         * Tests a world sample point.
         *
         * @param x world horizontal coordinate
         * @param y world vertical coordinate
         * @return true when the sample point satisfies the predicate
         */
        boolean test(int x, int y);
    }
}
