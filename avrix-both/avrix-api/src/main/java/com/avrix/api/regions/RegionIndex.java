package com.avrix.api.regions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Mutable spatial index of regions grouped by world.
 * <p>
 * Each world uses a uniform 32-tile XY grid. Regions that would occupy more than the allowed number
 * of cells are kept in a per-world fallback list that point queries scan; shape queries that span
 * too many cells scan the whole world. Lookup results are immutable, contain no duplicates and are
 * ordered by descending priority, then by region identifier.
 * <p>
 * The index is not thread-safe. The owning plugin must synchronize access externally.
 */
final class RegionIndex {

    private static final float CELL_SIZE = 32.0f;
    private static final int MAX_CELLS_PER_REGION = 1_024;
    private static final int MAX_QUERY_CELLS = 4_096;
    private static final Comparator<Region> ORDER = Comparator
            .comparingInt(Region::priority)
            .reversed()
            .thenComparing(Region::id);

    private final Map<String, WorldIndex> worlds = new HashMap<>();

    /**
     * Inserts a region or replaces the region with the same world and identifier.
     *
     * @param region region to insert
     * @return previously indexed region with the same world and identifier, or {@code null}
     */
    Region put(Region region) {
        Objects.requireNonNull(region, "Region cannot be null");
        WorldIndex worldIndex = worlds.computeIfAbsent(region.world(), key -> new WorldIndex());
        Region previous = worldIndex.byId.get(region.id());
        if (previous != null) {
            unindex(worldIndex, previous);
        }
        index(worldIndex, region);
        worldIndex.byId.put(region.id(), region);
        return previous;
    }

    /**
     * Removes a region from a world.
     *
     * @param world world identifier
     * @param id    region identifier
     * @return removed region, or {@code null} if the region is not indexed
     */
    Region remove(String world, String id) {
        Objects.requireNonNull(world, "World cannot be null");
        Objects.requireNonNull(id, "Region id cannot be null");
        WorldIndex worldIndex = worlds.get(world);
        if (worldIndex == null) {
            return null;
        }
        Region removed = worldIndex.byId.remove(id);
        if (removed == null) {
            return null;
        }
        unindex(worldIndex, removed);
        if (worldIndex.byId.isEmpty()) {
            worlds.remove(world);
        }
        return removed;
    }

    /**
     * Looks up a region by world and identifier.
     *
     * @param world world identifier
     * @param id    region identifier
     * @return indexed region, or {@code null} if the region is not indexed
     */
    Region get(String world, String id) {
        Objects.requireNonNull(world, "World cannot be null");
        Objects.requireNonNull(id, "Region id cannot be null");
        WorldIndex worldIndex = worlds.get(world);
        return worldIndex == null ? null : worldIndex.byId.get(id);
    }

    /**
     * Finds all regions whose shape contains a point.
     *
     * @param world world identifier
     * @param x     world x coordinate
     * @param y     world y coordinate
     * @param z     world z coordinate
     * @return immutable matching regions ordered by descending priority, then identifier
     */
    List<Region> at(String world, float x, float y, float z) {
        Objects.requireNonNull(world, "World cannot be null");
        WorldIndex worldIndex = worlds.get(world);
        if (worldIndex == null) {
            return List.of();
        }
        Set<Region> cellRegions = worldIndex.cells.get(cellKey(cellCoordinate(x), cellCoordinate(y)));
        if ((cellRegions == null || cellRegions.isEmpty()) && worldIndex.oversized.isEmpty()) {
            return List.of();
        }
        Region single = null;
        List<Region> matches = null;
        for (int pass = 0; pass < 2; pass++) {
            Set<Region> source = pass == 0 ? cellRegions : worldIndex.oversized;
            if (source == null || source.isEmpty()) {
                continue;
            }
            for (Region region : source) {
                if (!region.shape().contains(x, y, z)) {
                    continue;
                }
                if (single == null) {
                    single = region;
                } else {
                    if (matches == null) {
                        matches = new ArrayList<>(4);
                        matches.add(single);
                    }
                    matches.add(region);
                }
            }
        }
        if (matches != null) {
            return sorted(matches);
        }
        return single == null ? List.of() : List.of(single);
    }

    /**
     * Finds all regions whose shape intersects another shape.
     *
     * @param world world identifier
     * @param shape shape to test against indexed regions
     * @return immutable matching regions ordered by descending priority, then identifier
     */
    List<Region> intersecting(String world, RegionShape shape) {
        Objects.requireNonNull(world, "World cannot be null");
        Objects.requireNonNull(shape, "Shape cannot be null");
        WorldIndex worldIndex = worlds.get(world);
        if (worldIndex == null) {
            return List.of();
        }
        Set<Region> candidates = identitySet();
        CellRange range = CellRange.of(shape);
        if (range.exceeds(MAX_QUERY_CELLS)) {
            candidates.addAll(worldIndex.byId.values());
        } else {
            for (int cellY = range.minCellY; cellY <= range.maxCellY; cellY++) {
                for (int cellX = range.minCellX; cellX <= range.maxCellX; cellX++) {
                    Set<Region> cellRegions = worldIndex.cells.get(cellKey(cellX, cellY));
                    if (cellRegions != null) {
                        candidates.addAll(cellRegions);
                    }
                }
            }
            candidates.addAll(worldIndex.oversized);
        }
        List<Region> matches = new ArrayList<>(candidates.size());
        for (Region region : candidates) {
            if (region.shape().intersects(shape)) {
                matches.add(region);
            }
        }
        return sorted(matches);
    }

    /**
     * Returns all regions of a world.
     *
     * @param world world identifier
     * @return immutable regions ordered by descending priority, then identifier
     */
    List<Region> all(String world) {
        Objects.requireNonNull(world, "World cannot be null");
        WorldIndex worldIndex = worlds.get(world);
        if (worldIndex == null) {
            return List.of();
        }
        return sorted(new ArrayList<>(worldIndex.byId.values()));
    }

    /**
     * Tests whether the index contains no regions in any world.
     *
     * @return {@code true} if no region is indexed
     */
    boolean isEmpty() {
        return worlds.isEmpty();
    }

    private static void index(WorldIndex worldIndex, Region region) {
        CellRange range = CellRange.of(region.shape());
        if (range.exceeds(MAX_CELLS_PER_REGION)) {
            worldIndex.oversized.add(region);
            return;
        }
        for (int cellY = range.minCellY; cellY <= range.maxCellY; cellY++) {
            for (int cellX = range.minCellX; cellX <= range.maxCellX; cellX++) {
                worldIndex.cells.computeIfAbsent(cellKey(cellX, cellY), key -> smallIdentitySet())
                        .add(region);
            }
        }
    }

    private static void unindex(WorldIndex worldIndex, Region region) {
        CellRange range = CellRange.of(region.shape());
        if (range.exceeds(MAX_CELLS_PER_REGION)) {
            worldIndex.oversized.remove(region);
            return;
        }
        for (int cellY = range.minCellY; cellY <= range.maxCellY; cellY++) {
            for (int cellX = range.minCellX; cellX <= range.maxCellX; cellX++) {
                long cell = cellKey(cellX, cellY);
                Set<Region> cellRegions = worldIndex.cells.get(cell);
                if (cellRegions != null) {
                    cellRegions.remove(region);
                    if (cellRegions.isEmpty()) {
                        worldIndex.cells.remove(cell);
                    }
                }
            }
        }
    }

    private static List<Region> sorted(List<Region> matches) {
        if (matches.isEmpty()) {
            return List.of();
        }
        matches.sort(ORDER);
        return List.copyOf(matches);
    }

    private static <T> Set<T> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static <T> Set<T> smallIdentitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>(2));
    }

    private static int cellCoordinate(float value) {
        return (int) Math.floor(value / CELL_SIZE);
    }

    private static long cellKey(int cellX, int cellY) {
        long key = ((long) cellX << 32) | (cellY & 0xFFFFFFFFL);
        // Mix the packed pair so Long.hashCode (high ^ low) does not collapse diagonals into one bucket.
        key ^= key >>> 30;
        key *= 0xBF58476D1CE4E5B9L;
        key ^= key >>> 27;
        key *= 0x94D049BB133111EBL;
        key ^= key >>> 31;
        return key;
    }

    private static final class WorldIndex {
        private final Map<String, Region> byId = new HashMap<>();
        private final Map<Long, Set<Region>> cells = new HashMap<>();
        private final Set<Region> oversized = identitySet();
    }

    private static final class CellRange {
        private final int minCellX;
        private final int minCellY;
        private final int maxCellX;
        private final int maxCellY;

        private CellRange(int minCellX, int minCellY, int maxCellX, int maxCellY) {
            this.minCellX = minCellX;
            this.minCellY = minCellY;
            this.maxCellX = maxCellX;
            this.maxCellY = maxCellY;
        }

        private static CellRange of(RegionShape shape) {
            return new CellRange(cellCoordinate(shape.minX()), cellCoordinate(shape.minY()),
                    cellCoordinate(shape.maxX()), cellCoordinate(shape.maxY()));
        }

        private boolean exceeds(int limit) {
            if (minCellX > maxCellX || minCellY > maxCellY) {
                return true;
            }
            long width = (long) maxCellX - (long) minCellX + 1L;
            long height = (long) maxCellY - (long) minCellY + 1L;
            return width > limit || height > limit || width * height > limit;
        }
    }
}
