package com.avrix.api.regions;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegionShapeTest {

    @Test
    void cuboidContainsInclusiveBoundariesAndRejectsOutsidePoints() {
        Cuboid cuboid = new Cuboid(0, 0, 0, 10, 10, 10);

        assertThat(cuboid.contains(5, 5, 5)).isTrue();
        assertThat(cuboid.contains(0, 0, 0)).isTrue();
        assertThat(cuboid.contains(10, 10, 10)).isTrue();
        assertThat(cuboid.contains(-0.001f, 5, 5)).isFalse();
        assertThat(cuboid.contains(10.001f, 5, 5)).isFalse();
        assertThat(cuboid.contains(5, -0.001f, 5)).isFalse();
        assertThat(cuboid.contains(5, 10.001f, 5)).isFalse();
        assertThat(cuboid.contains(5, 5, -0.001f)).isFalse();
        assertThat(cuboid.contains(5, 5, 10.001f)).isFalse();
        assertThat(cuboid.contains(Float.NaN, 5, 5)).isFalse();
        assertThat(cuboid.contains(Float.POSITIVE_INFINITY, 5, 5)).isFalse();
    }

    @Test
    void cuboidRejectsInvertedAndInvalidBounds() {
        assertThatThrownBy(() -> new Cuboid(1, 0, 0, 0, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cuboid(0, 1, 0, 1, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cuboid(0, 0, 1, 1, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cuboid(Float.NaN, 0, 0, 1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cuboid(0, 0, 0, Float.POSITIVE_INFINITY, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cuboid(0, 0, 0, 10_000_001f, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);

        Cuboid degenerate = new Cuboid(1, 1, 1, 1, 1, 1);
        assertThat(degenerate.contains(1, 1, 1)).isTrue();
        assertThat(degenerate.contains(1.001f, 1, 1)).isFalse();
    }

    @Test
    void cuboidIntersectsTouchingAndSeparatedRegions() {
        Cuboid first = new Cuboid(0, 0, 0, 1, 1, 1);
        Cuboid touching = new Cuboid(1, 0, 0, 2, 1, 1);
        Cuboid separated = new Cuboid(1.001f, 0, 0, 2, 1, 1);
        Cuboid verticalTouch = new Cuboid(0, 0, 1, 1, 1, 2);
        Cuboid verticalGap = new Cuboid(0, 0, 1.001f, 1, 1, 2);

        assertThat(first.intersects(touching)).isTrue();
        assertThat(touching.intersects(first)).isTrue();
        assertThat(first.intersects(separated)).isFalse();
        assertThat(first.intersects(verticalTouch)).isTrue();
        assertThat(first.intersects(verticalGap)).isFalse();
    }

    @Test
    void cylinderContainsInclusiveRadiusAndVerticalBoundaries() {
        Cylinder cylinder = new Cylinder(0, 0, 2, 1, 3);

        assertThat(cylinder.minX()).isEqualTo(-2f);
        assertThat(cylinder.maxX()).isEqualTo(2f);
        assertThat(cylinder.minY()).isEqualTo(-2f);
        assertThat(cylinder.maxY()).isEqualTo(2f);
        assertThat(cylinder.contains(0, 0, 2)).isTrue();
        assertThat(cylinder.contains(2, 0, 1)).isTrue();
        assertThat(cylinder.contains(0, 2, 3)).isTrue();
        assertThat(cylinder.contains(1.999f, 0, 2)).isTrue();
        assertThat(cylinder.contains(2.001f, 0, 2)).isFalse();
        assertThat(cylinder.contains(0, 0, 0.999f)).isFalse();
        assertThat(cylinder.contains(0, 0, 3.001f)).isFalse();
        assertThat(cylinder.contains(Float.NaN, 0, 2)).isFalse();
    }

    @Test
    void cylinderRejectsInvalidParameters() {
        assertThatThrownBy(() -> new Cylinder(0, 0, 0, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cylinder(0, 0, -1, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cylinder(0, 0, Float.NaN, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cylinder(0, 0, 10_000_001f, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cylinder(0, 0, 1, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cylinder(10_000_001f, 0, 1, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cylinderIntersectsCuboidAtTangency() {
        Cylinder cylinder = new Cylinder(0, 0, 1, 0, 1);
        Cuboid tangent = new Cuboid(1, 0, 0, 2, 1, 1);
        Cuboid overlap = new Cuboid(0.5f, 0, 0, 2, 1, 1);
        Cuboid separated = new Cuboid(1.001f, 0, 0, 2, 1, 1);
        Cuboid above = new Cuboid(0, 0, 1.001f, 1, 1, 2);

        assertThat(cylinder.intersects(tangent)).isTrue();
        assertThat(tangent.intersects(cylinder)).isTrue();
        assertThat(cylinder.intersects(overlap)).isTrue();
        assertThat(cylinder.intersects(separated)).isFalse();
        assertThat(cylinder.intersects(above)).isFalse();
    }

    @Test
    void cylindersIntersectAtTangency() {
        Cylinder first = new Cylinder(0, 0, 1, 0, 1);
        Cylinder tangent = new Cylinder(2, 0, 1, 0, 1);
        Cylinder overlapping = new Cylinder(1, 0, 1, 0, 1);
        Cylinder separated = new Cylinder(2.001f, 0, 1, 0, 1);
        Cylinder verticalGap = new Cylinder(0, 0, 1, 1.001f, 2);

        assertThat(first.intersects(tangent)).isTrue();
        assertThat(tangent.intersects(first)).isTrue();
        assertThat(first.intersects(overlapping)).isTrue();
        assertThat(first.intersects(separated)).isFalse();
        assertThat(first.intersects(verticalGap)).isFalse();
    }

    @Test
    void polygonContainsConcaveShapeAndBoundaries() {
        Polygon polygon = new Polygon(List.of(
                new Point(0, 0),
                new Point(4, 0),
                new Point(4, 2),
                new Point(2, 2),
                new Point(2, 4),
                new Point(0, 4)
        ), 0, 5);

        assertThat(polygon.contains(1, 1, 0)).isTrue();
        assertThat(polygon.contains(3, 1, 5)).isTrue();
        assertThat(polygon.contains(1, 3, 2)).isTrue();
        assertThat(polygon.contains(3, 3, 2)).isFalse();
        assertThat(polygon.contains(4, 3, 2)).isFalse();
        assertThat(polygon.contains(2, 3, 0)).isTrue();
        assertThat(polygon.contains(2.5f, 2, 0)).isTrue();
        assertThat(polygon.contains(4, 1, 0)).isTrue();
        assertThat(polygon.contains(0, 2, 0)).isTrue();
        assertThat(polygon.contains(2, 2, 0)).isTrue();
        assertThat(polygon.contains(1, 1, -0.001f)).isFalse();
        assertThat(polygon.contains(1, 1, 5.001f)).isFalse();
        assertThat(polygon.contains(Float.NaN, 1, 0)).isFalse();
    }

    @Test
    void polygonContainsPointOnDiagonalBoundary() {
        Polygon triangle = new Polygon(List.of(
                new Point(0, 0),
                new Point(4, 0),
                new Point(0, 4)
        ), 0, 1);

        assertThat(triangle.contains(1, 1, 0)).isTrue();
        assertThat(triangle.contains(2, 2, 0)).isTrue();
        assertThat(triangle.contains(2.001f, 2, 0)).isFalse();
    }

    @Test
    void polygonRejectsInvalidVertexLists() {
        assertThatThrownBy(() -> new Polygon(null, 0, 1))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Polygon(Arrays.asList(
                new Point(0, 0), null, new Point(1, 1)), 0, 1))
                .isInstanceOf(NullPointerException.class);

        List<Point> tooFew = List.of(new Point(0, 0), new Point(1, 0));
        assertThatThrownBy(() -> new Polygon(tooFew, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);

        List<Point> tooMany = new ArrayList<>();
        for (int i = 0; i <= 1024; i++) {
            tooMany.add(new Point(i, 0));
        }
        assertThatThrownBy(() -> new Polygon(tooMany, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);

        List<Point> duplicate = List.of(
                new Point(0, 0), new Point(1, 0), new Point(0, 0), new Point(1, 1));
        assertThatThrownBy(() -> new Polygon(duplicate, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);

        List<Point> repeatedFirst = List.of(
                new Point(0, 0), new Point(1, 0), new Point(1, 1), new Point(0, 1), new Point(0, 0));
        assertThatThrownBy(() -> new Polygon(repeatedFirst, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);

        List<Point> zeroArea = List.of(new Point(0, 0), new Point(1, 0), new Point(2, 0));
        assertThatThrownBy(() -> new Polygon(zeroArea, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);

        List<Point> selfIntersecting = List.of(
                new Point(0, 0), new Point(4, 0), new Point(4, 3), new Point(2, -1), new Point(0, 3));
        assertThatThrownBy(() -> new Polygon(selfIntersecting, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);

        List<Point> triangle = List.of(new Point(0, 0), new Point(1, 0), new Point(0, 1));
        assertThatThrownBy(() -> new Polygon(triangle, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pointRejectsInvalidCoordinates() {
        Point boundary = new Point(10_000_000f, -10_000_000f);
        assertThat(boundary.x()).isEqualTo(10_000_000f);
        assertThat(boundary.y()).isEqualTo(-10_000_000f);

        assertThatThrownBy(() -> new Point(Float.NaN, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Point(0, Float.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Point(10_000_001f, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void polygonsIntersectOnEdgesAndContainment() {
        Polygon base = square(0, 0, 2, 2, 0, 1);
        Polygon touching = square(2, 0, 4, 2, 0, 1);
        Polygon overlapping = square(1, 1, 3, 3, 0, 1);
        Polygon contained = square(0.5f, 0.5f, 1, 1, 0, 1);
        Polygon separated = square(2.001f, 0, 3, 1, 0, 1);
        Polygon above = square(0, 0, 2, 2, 1.001f, 2);
        Polygon cornerTouch = square(2, 2, 3, 3, 0, 1);

        assertThat(base.intersects(touching)).isTrue();
        assertThat(touching.intersects(base)).isTrue();
        assertThat(base.intersects(overlapping)).isTrue();
        assertThat(base.intersects(contained)).isTrue();
        assertThat(contained.intersects(base)).isTrue();
        assertThat(base.intersects(separated)).isFalse();
        assertThat(base.intersects(above)).isFalse();
        assertThat(base.intersects(cornerTouch)).isTrue();
        assertThat(cornerTouch.intersects(base)).isTrue();
    }

    @Test
    void concavePolygonDoesNotIntersectNotch() {
        Polygon polygon = new Polygon(List.of(
                new Point(0, 0),
                new Point(4, 0),
                new Point(4, 2),
                new Point(2, 2),
                new Point(2, 4),
                new Point(0, 4)
        ), 0, 1);
        Polygon notch = square(2.5f, 2.5f, 3.5f, 3.5f, 0, 1);
        Polygon arm = square(2.5f, 0.5f, 3.5f, 1.5f, 0, 1);

        assertThat(polygon.intersects(notch)).isFalse();
        assertThat(polygon.intersects(arm)).isTrue();
        assertThat(arm.intersects(polygon)).isTrue();
    }

    @Test
    void polygonIntersectsCuboid() {
        Polygon base = square(0, 0, 2, 2, 0, 1);
        Cuboid inside = new Cuboid(0.5f, 0.5f, 0, 1.5f, 1.5f, 1);
        Cuboid containing = new Cuboid(-1, -1, -1, 3, 3, 2);
        Cuboid touching = new Cuboid(2, 0, 0, 3, 2, 1);
        Cuboid separated = new Cuboid(2.001f, 0, 0, 3, 2, 1);
        Cuboid verticalGap = new Cuboid(0.5f, 0.5f, 1.001f, 1.5f, 1.5f, 2);

        assertThat(base.intersects(inside)).isTrue();
        assertThat(base.intersects(containing)).isTrue();
        assertThat(base.intersects(touching)).isTrue();
        assertThat(touching.intersects(base)).isTrue();
        assertThat(base.intersects(separated)).isFalse();
        assertThat(base.intersects(verticalGap)).isFalse();
    }

    @Test
    void cylinderIntersectsPolygonIncludingTangency() {
        Cylinder cylinder = new Cylinder(0, 0, 1, 0, 1);
        Polygon tangent = square(1, -1, 2, 1, 0, 1);
        Polygon separated = square(1.001f, -1, 2, 1, 0, 1);
        Polygon containingCenter = square(-2, -2, 2, 2, 0, 1);
        Polygon insideCylinder = square(-0.1f, -0.1f, 0.1f, 0.1f, 0, 1);
        Cylinder above = new Cylinder(0, 0, 1, 1.001f, 2);

        assertThat(cylinder.intersects(tangent)).isTrue();
        assertThat(tangent.intersects(cylinder)).isTrue();
        assertThat(cylinder.intersects(separated)).isFalse();
        assertThat(cylinder.intersects(containingCenter)).isTrue();
        assertThat(cylinder.intersects(insideCylinder)).isTrue();
        assertThat(above.intersects(containingCenter)).isFalse();
    }

    @Test
    void polygonValueEqualityAndImmutability() {
        Polygon first = new Polygon(List.of(
                new Point(0, 0), new Point(1, 0), new Point(0, 1)), 0, 1);
        Polygon second = new Polygon(List.of(
                new Point(0, 0), new Point(1, 0), new Point(0, 1)), 0, 1);
        Polygon differentZ = new Polygon(List.of(
                new Point(0, 0), new Point(1, 0), new Point(0, 1)), 0, 2);

        assertThat(first).isEqualTo(second);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
        assertThat(first).isNotEqualTo(differentZ);
        assertThat(first.equals(null)).isFalse();
        assertThatThrownBy(() -> first.points().add(new Point(1, 1)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void intersectsRejectsNullRegion() {
        Cuboid cuboid = new Cuboid(0, 0, 0, 1, 1, 1);

        assertThatThrownBy(() -> cuboid.intersects(null))
                .isInstanceOf(NullPointerException.class);
    }

    private static Polygon square(
            float minX, float minY, float maxX, float maxY, float minZ, float maxZ) {
        return new Polygon(List.of(
                new Point(minX, minY),
                new Point(maxX, minY),
                new Point(maxX, maxY),
                new Point(minX, maxY)
        ), minZ, maxZ);
    }
}
