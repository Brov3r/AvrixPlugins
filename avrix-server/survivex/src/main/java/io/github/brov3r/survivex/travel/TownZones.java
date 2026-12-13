package io.github.brov3r.survivex.travel;

import zombie.iso.IsoMetaGrid;
import zombie.iso.zones.Zone;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * Snapshot of town zones and bounded sampling used by the random teleport command.
 * <p>
 * Only zones reported as {@value #TOWN_TYPE} on floor {@value #TOWN_Z} are kept. Sampling picks
 * random tiles inside those zones and rejects tiles that the zone polygon or the map does not
 * contain, so a random teleport never requests a chunk outside a town.
 */
final class TownZones {

    /**
     * Zone type accepted as a random teleport destination.
     */
    static final String TOWN_TYPE = "TownZone";

    /**
     * Floor level used by random teleports and town zones.
     */
    static final int TOWN_Z = 0;

    /**
     * Upper bound of random picks performed by one selection.
     */
    static final int MAX_PICKS = 1024;

    private static final int MIN_PICKS = 64;
    private static final int PICKS_PER_SAMPLE = 16;

    /**
     * Prevents instantiation of the sampling utility.
     *
     * @throws UnsupportedOperationException always
     */
    private TownZones() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated.");
    }

    /**
     * Copies the town zones of the map metadata to an immutable list.
     *
     * @param grid map metadata that owns the zones
     * @return immutable town zones on floor zero, in metadata order
     * @throws NullPointerException if the metadata is {@code null}
     */
    static List<TownZone> load(IsoMetaGrid grid) {
        Objects.requireNonNull(grid, "grid");
        List<Zone> source = grid.getZones();
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<TownZone> towns = new ArrayList<>();
        for (Zone zone : source) {
            if (zone == null || !TOWN_TYPE.equals(zone.getType()) || zone.getZ() != TOWN_Z) {
                continue;
            }
            if (zone.getWidth() <= 0 || zone.getHeight() <= 0) {
                continue;
            }
            towns.add(new TownZone(zone.getX(), zone.getY(), zone.getWidth(), zone.getHeight(),
                    zone::contains));
        }
        return List.copyOf(towns);
    }

    /**
     * Picks distinct random tiles strictly inside town zones.
     * <p>
     * At most {@code count} samples are returned. The search is bounded by
     * {@code min(MAX_PICKS, max(64, count * 16))} random picks, so an empty or highly irregular
     * zone cannot make the command walk the whole map.
     *
     * @param random    random source
     * @param zones     town zones to sample
     * @param count     requested sample count, zero or greater
     * @param validator map validity check applied to a candidate tile
     * @return distinct samples inside town polygons, in selection order
     * @throws NullPointerException if a reference argument is {@code null}
     */
    static List<TownSample> pick(Random random, List<TownZone> zones, int count,
                                 SquareValidator validator) {
        Objects.requireNonNull(random, "random");
        Objects.requireNonNull(zones, "zones");
        Objects.requireNonNull(validator, "validator");
        if (count <= 0 || zones.isEmpty()) {
            return List.of();
        }

        List<TownSample> samples = new ArrayList<>(Math.min(count, MAX_PICKS));
        Set<Long> seen = new HashSet<>();
        long budget = Math.min((long) MAX_PICKS,
                Math.max(MIN_PICKS, (long) count * PICKS_PER_SAMPLE));
        while (samples.size() < count && budget-- > 0) {
            TownZone zone = zones.get(random.nextInt(zones.size()));
            if (!zone.pickable()) {
                continue;
            }
            int x = zone.x() + random.nextInt(zone.width());
            int y = zone.y() + random.nextInt(zone.height());
            if (!zone.contains(x, y, TOWN_Z) || !validator.isValid(x, y)) {
                continue;
            }
            long key = ((long) x << Integer.SIZE) ^ (y & 0xFFFFFFFFL);
            if (seen.add(key)) {
                samples.add(new TownSample(x, y, TOWN_Z, zone));
            }
        }
        return List.copyOf(samples);
    }

    /**
     * Immutable town zone bounds and polygon shape.
     *
     * @param x      minimum tile X
     * @param y      minimum tile Y
     * @param width  horizontal size in tiles
     * @param height vertical size in tiles
     * @param shape  polygon check in world coordinates
     */
    record TownZone(int x, int y, int width, int height, Shape shape) {

        /**
         * Validates the polygon reference.
         *
         * @throws NullPointerException if the shape is {@code null}
         */
        TownZone {
            Objects.requireNonNull(shape, "shape");
        }

        /**
         * Checks whether a tile is inside both the bounds and the zone polygon.
         *
         * @param px tile X
         * @param py tile Y
         * @param pz floor level
         * @return {@code true} if the floor matches and the polygon contains the tile
         */
        boolean contains(int px, int py, int pz) {
            return pz == TOWN_Z
                    && px >= x && px < x + width
                    && py >= y && py < y + height
                    && shape.contains(px, py, pz);
        }

        /**
         * Checks whether the zone has a positive area to sample.
         *
         * @return {@code true} if width and height are positive
         */
        boolean pickable() {
            return width > 0 && height > 0;
        }
    }

    /**
     * Selected random tile together with the town zone that contains it.
     *
     * @param x    tile X
     * @param y    tile Y
     * @param z    floor level
     * @param zone town zone used for the sample and its neighbouring search
     */
    record TownSample(int x, int y, int z, TownZone zone) {

        /**
         * Validates the zone reference.
         *
         * @throws NullPointerException if the zone is {@code null}
         */
        TownSample {
            Objects.requireNonNull(zone, "zone");
        }
    }

    /**
     * Polygon check of a town zone.
     */
    @FunctionalInterface
    interface Shape {

        /**
         * Checks whether the polygon contains a tile.
         *
         * @param x tile X
         * @param y tile Y
         * @param z floor level
         * @return {@code true} if the tile is inside the polygon
         */
        boolean contains(int x, int y, int z);
    }

    /**
     * Map validity check for a candidate tile.
     */
    @FunctionalInterface
    interface SquareValidator {

        /**
         * Checks whether the map has a valid square at the coordinates.
         *
         * @param x tile X
         * @param y tile Y
         * @return {@code true} if the coordinates belong to a valid map square
         */
        boolean isValid(int x, int y);
    }
}
