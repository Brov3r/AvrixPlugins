package com.avrix.api.regions;

import com.avrix.api.data.DataKey;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link Region} and {@link RegionIndex}.
 */
class RegionIndexTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegionIndexTest.class);
    private static final String WORLD = "world";

    @Test
    void isolatesWorlds() {
        RegionIndex index = new RegionIndex();
        Region alpha = region("alpha", "zone", 0, 0, 0, 10, 10);
        Region beta = region("beta", "zone", 0, 0, 0, 10, 10);

        assertThat(index.put(alpha)).isNull();
        assertThat(index.put(beta)).isNull();
        assertThat(index.get("alpha", "zone")).isSameAs(alpha);
        assertThat(index.get("beta", "zone")).isSameAs(beta);
        assertThat(index.at("alpha", 5, 5, 0)).containsExactly(alpha);
        assertThat(index.at("beta", 5, 5, 0)).containsExactly(beta);
        assertThat(index.at("gamma", 5, 5, 0)).isEmpty();
        assertThat(index.all("alpha")).containsExactly(alpha);

        assertThat(index.remove("alpha", "zone")).isSameAs(alpha);
        assertThat(index.at("alpha", 5, 5, 0)).isEmpty();
        assertThat(index.at("beta", 5, 5, 0)).containsExactly(beta);
        assertThat(index.isEmpty()).isFalse();

        assertThat(index.remove("beta", "zone")).isSameAs(beta);
        assertThat(index.isEmpty()).isTrue();
    }

    @Test
    void reindexesMovedAndReplacedRegions() {
        RegionIndex index = new RegionIndex();
        Region original = region(WORLD, "zone", 0, 0, 0, 10, 10);
        Region moved = region(WORLD, "zone", 0, 100, 100, 110, 110);

        assertThat(index.put(original)).isNull();
        assertThat(index.put(moved)).isSameAs(original);

        assertThat(index.get(WORLD, "zone")).isSameAs(moved);
        assertThat(index.at(WORLD, 5, 5, 0)).isEmpty();
        assertThat(index.at(WORLD, 105, 105, 0)).containsExactly(moved);
        assertThat(index.all(WORLD)).containsExactly(moved);

        assertThat(index.remove(WORLD, "zone")).isSameAs(moved);
        assertThat(index.get(WORLD, "zone")).isNull();
        assertThat(index.at(WORLD, 105, 105, 0)).isEmpty();
        assertThat(index.all(WORLD)).isEmpty();
        assertThat(index.isEmpty()).isTrue();
        assertThat(index.remove(WORLD, "zone")).isNull();
    }

    @Test
    void storesTypedDataImmutably() {
        DataKey<Integer> level = DataKey.of("level", Integer.class);
        DataKey<String> owner = DataKey.of("owner", String.class);
        Region base = new Region(WORLD, "zone", cuboid(0, 0, 10, 10), 3);

        Region leveled = base.withData(level, 7);
        Region owned = leveled.withData(owner, "Brov3r");

        assertThat(leveled).isNotSameAs(base);
        assertThat(base.data()).isEmpty();
        assertThat(base.get(level, -1)).isEqualTo(-1);
        assertThat(leveled.get(level, -1)).isEqualTo(7);
        assertThat(leveled.get(owner, "none")).isEqualTo("none");
        assertThat(owned.get(level, -1)).isEqualTo(7);
        assertThat(owned.get(owner, "none")).isEqualTo("Brov3r");
        assertThat(owned.data()).containsEntry("level", 7).containsEntry("owner", "Brov3r");
        assertThatThrownBy(() -> owned.data().put("other", 1))
                .isInstanceOf(UnsupportedOperationException.class);

        DataKey<String> wrongType = DataKey.of("level", String.class);
        assertThat(owned.get(wrongType, "fallback")).isEqualTo("fallback");

        @SuppressWarnings("unchecked")
        DataKey<Integer> incompatible = (DataKey<Integer>) (DataKey<?>) wrongType;
        assertThatThrownBy(() -> owned.withData(incompatible, 7))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base.withData(null, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> base.withData(level, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void validatesIdentityAndData() {
        Cuboid shape = cuboid(0, 0, 10, 10);

        assertThatThrownBy(() -> new Region(null, "id", shape, 0))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Region(" ", "id", shape, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Region(WORLD, "", shape, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Region(WORLD, "id", null, 0))
                .isInstanceOf(NullPointerException.class);

        Map<String, Object> source = new HashMap<>();
        source.put("level", 1);
        Region copied = new Region(WORLD, "id", shape, 0, source);
        source.put("level", 2);

        assertThat(copied.data()).containsEntry("level", 1);
        assertThatThrownBy(() -> new Region(WORLD, "id", shape, 0, Map.of("bad", new Object())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Region(WORLD, "id", shape, 0, Map.of(" ", 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Region(WORLD, "id", shape, 0, Collections.singletonMap(null, 1)))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new Cuboid(10, 0, 0, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cuboid(Float.NaN, 0, 0, 1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void indexesGiantRegionsThroughFallback() {
        RegionIndex index = new RegionIndex();
        Region giant = new Region(WORLD, "giant",
                new Cuboid(-100_000, -100_000, -1_000, 100_000, 100_000, 1_000), 0);
        Region small = region(WORLD, "small", 1, 50, 50, 60, 60);
        Region detached = region(WORLD, "detached", 2, 200_000, 200_000, 200_010, 200_010);
        index.put(giant);
        index.put(small);
        index.put(detached);

        assertThat(index.at(WORLD, 55, 55, 0)).containsExactly(small, giant);
        assertThat(index.at(WORLD, -99_999, -99_999, 0)).containsExactly(giant);
        assertThat(index.at(WORLD, 200_005, 200_005, 0)).containsExactly(detached);
        assertThat(index.at(WORLD, 300_000, 0, 0)).isEmpty();

        assertThat(index.intersecting(WORLD,
                new Cuboid(-1_000_000, -1_000_000, -1_000, 1_000_000, 1_000_000, 1_000)))
                .containsExactly(detached, small, giant);

        assertThat(index.remove(WORLD, "giant")).isSameAs(giant);
        assertThat(index.at(WORLD, -99_999, -99_999, 0)).isEmpty();
        assertThat(index.at(WORLD, 55, 55, 0)).containsExactly(small);
    }

    @Test
    void handlesNegativeCoordinates() {
        RegionIndex index = new RegionIndex();
        Region negative = region(WORLD, "negative", 0, -70, -40, -50, -20);
        index.put(negative);

        assertThat(index.at(WORLD, -60, -30, 0)).containsExactly(negative);
        assertThat(index.at(WORLD, -70, -40, 0)).containsExactly(negative);
        assertThat(index.at(WORLD, -50, -20, 0)).containsExactly(negative);
        assertThat(index.at(WORLD, -64, -32, 0)).containsExactly(negative);
        assertThat(index.at(WORLD, -70.5f, -30, 0)).isEmpty();
        assertThat(index.at(WORLD, -49.5f, -20, 0)).isEmpty();
        assertThat(index.at(WORLD, -80, -30, 0)).isEmpty();

        assertThat(index.intersecting(WORLD, cuboid(-65, -35, -55, -25))).containsExactly(negative);
        assertThat(index.intersecting(WORLD, cuboid(-80, -40, -71, -20))).isEmpty();
    }

    @Test
    void filtersByExactIntersection() {
        RegionIndex index = new RegionIndex();
        Region left = region(WORLD, "left", 0, 0, 0, 10, 10);
        Region right = region(WORLD, "right", 0, 10, 0, 20, 10);
        Region far = region(WORLD, "far", 0, 30, 0, 40, 10);
        index.put(left);
        index.put(right);
        index.put(far);

        assertThat(left.contains(10, 10, 0)).isTrue();
        assertThat(left.contains(10.001f, 10, 0)).isFalse();
        assertThat(index.at(WORLD, 10, 5, 0)).containsExactly(left, right);
        assertThat(index.at(WORLD, 10.005f, 5, 0)).containsExactly(right);
        assertThat(index.at(WORLD, 20, 5, 0)).containsExactly(right);
        assertThat(index.at(WORLD, 29.999f, 5, 0)).isEmpty();
        assertThat(index.at(WORLD, 30, 5, 0)).containsExactly(far);

        assertThat(index.intersecting(WORLD, cuboid(10.001f, 0, 29.999f, 10)))
                .containsExactly(right);
        assertThat(index.intersecting(WORLD, cuboid(20.001f, 0, 29.999f, 10))).isEmpty();
        assertThat(index.intersecting(WORLD, cuboid(20, 0, 30, 10))).containsExactly(far, right);
        assertThat(index.intersecting(WORLD, cuboid(40.001f, 0, 50, 10))).isEmpty();
    }

    @Test
    void sortsByPriorityThenIdAndReturnsImmutableResults() {
        RegionIndex index = new RegionIndex();
        Region low = region(WORLD, "low", 1, 0, 0, 10, 10);
        Region second = region(WORLD, "second", 5, 0, 0, 10, 10);
        Region first = region(WORLD, "first", 5, 0, 0, 10, 10);
        index.put(low);
        index.put(second);
        index.put(first);

        List<Region> found = index.at(WORLD, 5, 5, 0);
        assertThat(found).containsExactly(first, second, low);
        assertThatThrownBy(() -> found.add(low)).isInstanceOf(UnsupportedOperationException.class);

        List<Region> all = index.all(WORLD);
        assertThat(all).containsExactly(first, second, low);
        assertThatThrownBy(() -> all.clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void loadsSyntheticRegionGrid() {
        int gridSize = 100;
        int regionCount = gridSize * gridSize;
        int players = 500;
        int positions = 100;
        float regionSize = 64.0f;
        float origin = -3_200.0f;

        RegionIndex index = new RegionIndex();
        Region[][] regions = new Region[gridSize][gridSize];

        long insertStart = System.nanoTime();
        for (int gridX = 0; gridX < gridSize; gridX++) {
            for (int gridY = 0; gridY < gridSize; gridY++) {
                float minX = origin + gridX * regionSize;
                float minY = origin + gridY * regionSize;
                Region region = region(WORLD, "r-" + gridX + "-" + gridY, 0, minX, minY,
                        minX + regionSize, minY + regionSize);
                regions[gridX][gridY] = region;
                index.put(region);
            }
        }
        long insertUs = elapsedMicros(insertStart);

        assertThat(index.all(WORLD)).hasSize(regionCount).doesNotHaveDuplicates();
        assertThat(index.get(WORLD, "r-0-0")).isSameAs(regions[0][0]);
        assertThat(index.get(WORLD, "r-99-99")).isSameAs(regions[99][99]);

        Random random = new Random(42L);
        long expectedHits = 0L;
        long returnedHits = 0L;
        int mismatches = 0;

        long queryStart = System.nanoTime();
        for (int player = 0; player < players; player++) {
            for (int position = 0; position < positions; position++) {
                boolean inside = random.nextInt(10) != 0;
                float x;
                float y;
                Region expected = null;
                if (inside) {
                    int gridX = random.nextInt(gridSize);
                    int gridY = random.nextInt(gridSize);
                    x = origin + gridX * regionSize + 0.5f + random.nextFloat() * (regionSize - 1.0f);
                    y = origin + gridY * regionSize + 0.5f + random.nextFloat() * (regionSize - 1.0f);
                    expected = regions[gridX][gridY];
                    expectedHits++;
                } else {
                    x = origin + gridSize * regionSize + 1.0f + random.nextFloat() * 1_000.0f;
                    y = origin + random.nextFloat() * gridSize * regionSize;
                }

                List<Region> found = index.at(WORLD, x, y, 0.0f);
                returnedHits += found.size();
                if (found.size() != (inside ? 1 : 0)) {
                    mismatches++;
                } else if (inside && !found.get(0).equals(expected)) {
                    mismatches++;
                }
            }
        }
        long queriesUs = elapsedMicros(queryStart);

        LOGGER.info("REGION_LOAD regions=10000 players=500 insertUs={} queries50kUs={}",
                insertUs, queriesUs);

        assertThat(expectedHits).isPositive();
        assertThat(mismatches).isZero();
        assertThat(returnedHits).isEqualTo(expectedHits);
    }

    private static Region region(String world, String id, int priority, float minX, float minY,
                                 float maxX, float maxY) {
        return new Region(world, id, cuboid(minX, minY, maxX, maxY), priority);
    }

    private static Cuboid cuboid(float minX, float minY, float maxX, float maxY) {
        return new Cuboid(minX, minY, -100.0f, maxX, maxY, 100.0f);
    }

    private static long elapsedMicros(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000L;
    }
}
