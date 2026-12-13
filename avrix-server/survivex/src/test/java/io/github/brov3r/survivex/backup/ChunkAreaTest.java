package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies inclusive chunk rectangle normalization, parsing and overflow-safe size calculation.
 */
class ChunkAreaTest {

    @Test
    void normalizesOppositeCornersAndCountsInclusively() {
        ChunkArea area = ChunkArea.between(new ChunkPoint(5, 7), new ChunkPoint(2, 3));

        assertEquals(2, area.minX());
        assertEquals(3, area.minY());
        assertEquals(5, area.maxX());
        assertEquals(7, area.maxY());
        assertEquals(4L, area.width());
        assertEquals(5L, area.height());
        assertEquals(20L, area.count());
        assertEquals(20, area.points().size());
        assertTrue(area.points().contains(new ChunkPoint(2, 3)));
        assertTrue(area.points().contains(new ChunkPoint(5, 7)));
    }

    @Test
    void singleChunkExpandsToOnePoint() {
        ChunkArea area = ChunkArea.single(new ChunkPoint(11, 13));

        assertEquals(1L, area.count());
        assertEquals(List.of(new ChunkPoint(11, 13)), area.points());
    }

    @Test
    void parsesCoordinatesAndRejectsMalformedOrNegativeValues() {
        assertTrue(ChunkArea.parse("1", "2", "3", "4").isPresent());
        assertEquals(new ChunkArea(1, 2, 3, 4), ChunkArea.parse("3", "4", "1", "2").orElseThrow());
        assertFalse(ChunkArea.parse("-1", "2", "3", "4").isPresent());
        assertFalse(ChunkArea.parse("one", "2", "3", "4").isPresent());
        assertFalse(ChunkArea.parse(null, "2", "3", "4").isPresent());
    }

    @Test
    void rejectsReversedRectangleConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new ChunkArea(5, 5, 4, 4));
    }

    @Test
    void sizeCalculationCannotOverflow() {
        ChunkArea area = new ChunkArea(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE);
        long side = (long) Integer.MAX_VALUE + 1L;

        assertEquals(side * side, area.count());
        assertTrue(area.count() > 0L);
    }
}
