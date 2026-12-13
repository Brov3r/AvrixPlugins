package io.github.brov3r.survivex.travel;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that random travel samples stay inside town zones and the bounded search limits.
 */
class TownZonesTest {

    /**
     * Checks that samples belong to a town rectangle and to the zone polygon.
     */
    @Test
    void pickKeepsSamplesInsideZoneAndPolygon() {
        TownZones.TownZone left = new TownZones.TownZone(0, 0, 10, 10, (x, y, z) -> x < 5);
        TownZones.TownZone right = new TownZones.TownZone(100, 100, 10, 10, (x, y, z) -> x >= 105);

        List<TownZones.TownSample> samples = TownZones.pick(new Random(42L),
                List.of(left, right), 40, (x, y) -> true);

        assertEquals(40, samples.size());
        Set<String> unique = new HashSet<>();
        for (TownZones.TownSample sample : samples) {
            assertEquals(0, sample.z());
            assertTrue(sample.zone() == left || sample.zone() == right);
            assertTrue(sample.zone().contains(sample.x(), sample.y(), 0));
            if (sample.zone() == left) {
                assertTrue(sample.x() < 5);
            } else {
                assertTrue(sample.x() >= 105);
            }
            assertTrue(unique.add(sample.x() + ":" + sample.y()));
        }
    }

    /**
     * Checks that a missing zone, a zero count or a zone without area yields no samples.
     */
    @Test
    void pickReturnsEmptyWithoutZonesOrArea() {
        TownZones.TownZone zone = new TownZones.TownZone(0, 0, 10, 10, (x, y, z) -> true);

        assertTrue(TownZones.pick(new Random(1L), List.of(), 5, (x, y) -> true).isEmpty());
        assertTrue(TownZones.pick(new Random(1L), List.of(zone), 0, (x, y) -> true).isEmpty());

        TownZones.TownZone flat = new TownZones.TownZone(0, 0, 0, 10, (x, y, z) -> true);
        assertTrue(TownZones.pick(new Random(1L), List.of(flat), 5, (x, y) -> true).isEmpty());
    }

    /**
     * Checks that invalid map cells and an empty polygon reject every candidate.
     */
    @Test
    void pickRejectsInvalidCellsAndExhaustedPolygon() {
        TownZones.TownZone zone = new TownZones.TownZone(0, 0, 10, 10, (x, y, z) -> true);

        assertTrue(TownZones.pick(new Random(1L), List.of(zone), 5, (x, y) -> false).isEmpty());

        TownZones.TownZone empty = new TownZones.TownZone(0, 0, 10, 10, (x, y, z) -> false);
        assertTrue(TownZones.pick(new Random(1L), List.of(empty), 5, (x, y) -> true).isEmpty());
    }

    /**
     * Checks that a single tile zone yields exactly one sample even when more are requested.
     */
    @Test
    void pickDeduplicatesTinyZone() {
        TownZones.TownZone zone = new TownZones.TownZone(7, 9, 1, 1, (x, y, z) -> true);

        List<TownZones.TownSample> samples = TownZones.pick(new Random(1L), List.of(zone), 10,
                (x, y) -> true);

        assertEquals(1, samples.size());
        assertEquals(7, samples.get(0).x());
        assertEquals(9, samples.get(0).y());
        assertSame(zone, samples.get(0).zone());
    }

    /**
     * Checks that zone containment combines rectangle bounds, floor and polygon shape.
     */
    @Test
    void townZoneContainsUsesBoundsFloorAndPolygon() {
        TownZones.TownZone zone = new TownZones.TownZone(10, 20, 3, 4, (x, y, z) -> x + y >= 35);

        assertTrue(zone.contains(12, 23, 0));
        assertFalse(zone.contains(10, 20, 0));
        assertFalse(zone.contains(11, 24, 0));
        assertFalse(zone.contains(13, 23, 0));
        assertFalse(zone.contains(9, 23, 0));
        assertFalse(zone.contains(12, 23, 1));
    }

    /**
     * Checks that an impossible search stops at the hard pick limit.
     */
    @Test
    void pickIsBoundedWhenNoCellIsValid() {
        TownZones.TownZone zone = new TownZones.TownZone(0, 0, 1000, 1000, (x, y, z) -> true);
        AtomicInteger calls = new AtomicInteger();

        List<TownZones.TownSample> samples = TownZones.pick(new Random(1L), List.of(zone),
                1_000_000, (x, y) -> {
                    calls.incrementAndGet();
                    return false;
                });

        assertTrue(samples.isEmpty());
        assertEquals(TownZones.MAX_PICKS, calls.get());
    }
}
