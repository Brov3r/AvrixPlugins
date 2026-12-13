package io.github.brov3r.survivex.travel;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the pure candidate ordering and bounds used by travel searches.
 */
class LandingTest {

    /**
     * Checks that an area is bounded and ordered by distance and then coordinates.
     */
    @Test
    void areaOrdersCandidatesByDistanceThenCoordinates() {
        List<Landing> candidates = Landing.area(10, 10, 1, 2);

        assertEquals(25, candidates.size());
        Landing center = candidates.get(0);
        assertEquals(10, center.x());
        assertEquals(10, center.y());
        assertEquals(1, center.z());
        assertEquals(0, center.distanceSquared());

        assertEquals(9, candidates.get(1).x());
        assertEquals(10, candidates.get(1).y());
        assertEquals(10, candidates.get(2).x());
        assertEquals(9, candidates.get(2).y());
        assertEquals(10, candidates.get(3).x());
        assertEquals(11, candidates.get(3).y());
        assertEquals(11, candidates.get(4).x());
        assertEquals(10, candidates.get(4).y());

        for (int index = 1; index < candidates.size(); index++) {
            Landing previous = candidates.get(index - 1);
            Landing current = candidates.get(index);
            assertTrue(previous.distanceSquared() <= current.distanceSquared());
            if (previous.distanceSquared() == current.distanceSquared()) {
                assertTrue(previous.x() < current.x()
                        || (previous.x() == current.x() && previous.y() <= current.y()));
            }
            assertTrue(current.x() >= 8 && current.x() <= 12);
            assertTrue(current.y() >= 8 && current.y() <= 12);
        }
    }

    /**
     * Checks that the nearby ordering excludes the origin and stays inside the requested radius.
     */
    @Test
    void nearbyExcludesOriginAndKeepsNearestFirst() {
        List<Landing> candidates = Landing.nearby(5, 5, 0, 3);

        assertEquals(48, candidates.size());
        assertTrue(candidates.stream().noneMatch(candidate -> candidate.x() == 5 && candidate.y() == 5));
        assertEquals(1, candidates.get(0).distanceSquared());
        assertEquals(18, candidates.get(candidates.size() - 1).distanceSquared());
        for (Landing candidate : candidates) {
            assertTrue(candidate.x() >= 2 && candidate.x() <= 8);
            assertTrue(candidate.y() >= 2 && candidate.y() <= 8);
        }
    }

    /**
     * Checks that random samples stay inside the bounds and never repeat.
     */
    @Test
    void scatterStaysInsideBoundsAndHasNoDuplicates() {
        List<Landing> samples = Landing.scatter(new Random(42L), -20, 35, 30, 90, 200);

        assertEquals(200, samples.size());
        Set<String> unique = new HashSet<>();
        for (Landing sample : samples) {
            assertEquals(0, sample.z());
            assertTrue(Landing.inside(sample.x(), sample.y(), -20, 35, 30, 90));
            assertTrue(unique.add(sample.x() + ":" + sample.y()));
        }
    }

    /**
     * Checks that sampling more tiles than an area holds returns every tile once.
     */
    @Test
    void scatterNeverExceedsAreaCapacity() {
        List<Landing> samples = Landing.scatter(new Random(7L), 1, 1, 3, 2, 100);

        assertEquals(6, samples.size());
        Set<String> unique = new HashSet<>();
        for (Landing sample : samples) {
            assertTrue(sample.x() >= 1 && sample.x() <= 3);
            assertTrue(sample.y() >= 1 && sample.y() <= 2);
            assertTrue(unique.add(sample.x() + ":" + sample.y()));
        }
    }

    /**
     * Checks that the bounds check includes both edges.
     */
    @Test
    void insideUsesInclusiveBounds() {
        assertTrue(Landing.inside(1, 2, 1, 2, 1, 2));
        assertTrue(Landing.inside(0, 0, -1, -1, 1, 1));
        assertFalse(Landing.inside(0, 0, 1, 1, 2, 2));
        assertFalse(Landing.inside(-1, 0, 0, 0, 1, 1));
    }
}
