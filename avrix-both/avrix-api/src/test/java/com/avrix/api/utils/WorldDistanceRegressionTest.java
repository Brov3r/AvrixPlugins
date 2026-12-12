package com.avrix.api.utils;

import org.junit.jupiter.api.Test;
import zombie.iso.IsoObject;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorldDistanceRegressionTest {

    @Test
    void distinguishesTheInclusiveRadiusBoundaryFromTheNextFloatAtLargeAndTinyScales() {
        float large = Math.scalb(1.0f, 100);
        assertThat(WorldDistanceUtils.isWithinRadius(0.0f, 0.0f, large, 0.0f, large)).isTrue();
        assertThat(WorldDistanceUtils.isWithinRadius(0.0f, 0.0f, Math.nextUp(large), 0.0f, large)).isFalse();
        assertThat(WorldDistanceUtils.isWithinRadius(0.0f, 0.0f, Float.MIN_VALUE, 0.0f, 0.0f)).isFalse();
    }

    @Test
    void sortsLargeDistancesAndPreservesInputOrderForTies() {
        float large = Math.scalb(1.0f, 100);
        IsoObject origin = objectAt(0.0f, 0.0f);
        IsoObject far = objectAt(2.0f * large, 0.0f);
        IsoObject firstTie = objectAt(0.0f, -large);
        IsoObject secondTie = objectAt(large, 0.0f);
        List<IsoObject> candidates = List.of(far, firstTie, secondTie);

        assertThat(WorldDistanceUtils.getWithinRadius(origin, candidates, large))
                .containsExactly(firstTie, secondTie).isUnmodifiable();
        assertThat(WorldDistanceUtils.sortByDistance(origin, candidates)).containsExactly(firstTie, secondTie, far);
        assertThat(WorldDistanceUtils.getClosest(origin, candidates, large)).containsSame(firstTie);
    }

    @Test
    void findsTheClosestCandidateEvenWhenEveryCoordinateDifferenceExceedsFloatRange() {
        IsoObject origin = objectAt(-Float.MAX_VALUE, 0.0f);
        IsoObject far = objectAt(Float.MAX_VALUE, 0.0f);
        IsoObject near = objectAt(Float.MAX_VALUE / 2.0f, 0.0f);
        List<IsoObject> candidates = List.of(far, near);

        assertThat(WorldDistanceUtils.getClosest(origin, candidates)).containsSame(near);
        assertThat(WorldDistanceUtils.getClosest(origin, candidates, Float.MAX_VALUE)).isEmpty();
        assertThat(WorldDistanceUtils.isWithinRadius(origin, near, Float.MAX_VALUE)).isFalse();
    }

    @Test
    void rejectsNonFiniteRadiiAndSkipsObjectsWithoutFiniteHorizontalCoordinates() {
        IsoObject origin = objectAt(0.0f, 0.0f);
        IsoObject valid = objectAt(3.0f, 4.0f);
        IsoObject infinite = objectAt(Float.NEGATIVE_INFINITY, 0.0f);
        IsoObject undefined = objectAt(0.0f, Float.NaN);
        List<IsoObject> candidates = List.of(infinite, undefined, valid);

        assertThat(WorldDistanceUtils.isWithinRadius(origin, valid, Float.POSITIVE_INFINITY)).isFalse();
        assertThat(WorldDistanceUtils.getWithinRadius(origin, candidates, Float.NaN)).isEmpty();
        assertThat(WorldDistanceUtils.getClosest(origin, candidates, Float.POSITIVE_INFINITY)).isEmpty();
        assertThat(WorldDistanceUtils.getClosest(undefined, candidates)).isEmpty();
        assertThat(WorldDistanceUtils.sortByDistance(origin, candidates)).containsExactly(valid);
        assertThat(WorldDistanceUtils.getWithinRadius(origin, candidates, Float.MAX_VALUE)).containsExactly(valid);
    }

    private static IsoObject objectAt(float x, float y) {
        IsoObject object = mock(IsoObject.class);
        when(object.getX()).thenReturn(x);
        when(object.getY()).thenReturn(y);
        return object;
    }
}
