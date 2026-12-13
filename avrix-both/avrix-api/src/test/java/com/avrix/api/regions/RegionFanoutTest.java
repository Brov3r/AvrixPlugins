package com.avrix.api.regions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.PluginData;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Measures one tracker sample pass fanned out over many plugins and shared players.
 *
 * <p>The fixture registers twenty plugins with five hundred cuboids each, one cuboid per player, and
 * samples five hundred shared player mocks through precomputed positions: stationary, jittering inside
 * the own region, and crossing to the region of a neighbouring player. Each scenario warms up and then
 * runs twenty measured passes whose latency percentiles and allocation are logged. Only the published
 * presence events are asserted, so the benchmark never fails on timing.</p>
 */
@DisplayName("RegionFanout")
class RegionFanoutTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegionFanoutTest.class);

    private static final String WORLD = "region-fanout-world";
    private static final float CELL = 100f;
    private static final float HALF = 5f;
    private static final float JITTER = 1f;
    private static final float GROUND = 0f;
    private static final int COLUMNS = 25;
    private static final int PLAYER_COUNT = 500;
    private static final int PLUGIN_COUNT = 20;
    private static final int REGION_COUNT = PLAYER_COUNT * PLUGIN_COUNT;
    private static final int WARMUP_PASSES = 6;
    private static final int MEASURED_PASSES = 20;
    private static final int MEDIAN_PERCENT = 50;
    private static final int TAIL_PERCENT = 95;
    private static final long NANOS_PER_MICRO = 1_000L;

    private static final ThreadMXBean ALLOCATION_BEAN = allocationBean();
    private static final List<PluginData> OWNERS = new ArrayList<>(PLUGIN_COUNT);

    private static List<RegionTracker.Positioned> home;
    private static List<RegionTracker.Positioned> away;
    private static List<RegionTracker.Positioned> jitterLeft;
    private static List<RegionTracker.Positioned> jitterRight;
    private static Counter counter;

    /**
     * Registers the fanout fixture and primes the tracker presence once.
     */
    @BeforeAll
    static void prepare() {
        for (int index = 0; index < PLUGIN_COUNT; index++) {
            PluginData owner = mock(PluginData.class);
            OWNERS.add(owner);
            for (int cell = 0; cell < PLAYER_COUNT; cell++) {
                Regions.register(owner, region(cell));
            }
        }

        home = new ArrayList<>(PLAYER_COUNT);
        away = new ArrayList<>(PLAYER_COUNT);
        jitterLeft = new ArrayList<>(PLAYER_COUNT);
        jitterRight = new ArrayList<>(PLAYER_COUNT);
        for (int index = 0; index < PLAYER_COUNT; index++) {
            IsoPlayer player = mock(IsoPlayer.class);
            float x = cellX(index);
            float y = cellY(index);
            int next = neighbour(index);
            home.add(new RegionTracker.Positioned(player, x, y, GROUND));
            away.add(new RegionTracker.Positioned(player, cellX(next), cellY(next), GROUND));
            jitterLeft.add(new RegionTracker.Positioned(player, x - JITTER, y, GROUND));
            jitterRight.add(new RegionTracker.Positioned(player, x + JITTER, y, GROUND));
        }

        counter = new Counter();
        EventManager.register(counter);
        RegionTracker.samplePositioned(WORLD, home);
        counter.reset();
    }

    /**
     * Unregisters the listener, detaches every plugin and stops the idle tracker task.
     */
    @AfterAll
    static void cleanUp() {
        if (counter != null) {
            EventManager.unregister(counter);
            counter = null;
        }
        for (PluginData owner : OWNERS) {
            Regions.closeAll(owner);
            RegionTracker.close(owner);
        }
        OWNERS.clear();
        home = null;
        away = null;
        jitterLeft = null;
        jitterRight = null;
        RegionTracker.tick();
    }

    @Test
    @DisplayName("keeps a stationary fanout free of presence events")
    void stationaryFanoutPublishesNothing() {
        warmUp(home, home);

        Fanout fanout = measure("stationary", home, home);

        assertThat(fanout.enters()).containsOnly(0L);
        assertThat(fanout.leaves()).containsOnly(0L);
    }

    @Test
    @DisplayName("keeps a fanout silent while players jitter inside their own regions")
    void jitterFanoutPublishesNothing() {
        warmUp(jitterLeft, jitterRight);

        Fanout fanout = measure("jitter", jitterLeft, jitterRight);

        assertThat(fanout.enters()).containsOnly(0L);
        assertThat(fanout.leaves()).containsOnly(0L);
    }

    @Test
    @DisplayName("publishes one leave and one enter per player and plugin for a crossing pass")
    void crossingFanoutPublishesExactTransitions() {
        warmUp(home, away);
        // Settle the roster on the neighbour positions so every measured pass crosses a boundary.
        RegionTracker.samplePositioned(WORLD, away);
        long expected = (long) PLAYER_COUNT * PLUGIN_COUNT;

        Fanout fanout = measure("crossing", home, away);

        assertThat(fanout.leaves()).containsOnly(expected);
        assertThat(fanout.enters()).containsOnly(expected);
    }

    private static void warmUp(List<RegionTracker.Positioned> even, List<RegionTracker.Positioned> odd) {
        for (int pass = 0; pass < WARMUP_PASSES; pass++) {
            RegionTracker.samplePositioned(WORLD, pass % 2 == 0 ? even : odd);
        }
    }

    /**
     * Runs the measured passes, logs their latency percentiles with the median allocation and returns
     * the presence events counted for each pass.
     */
    private static Fanout measure(String scenario, List<RegionTracker.Positioned> even,
                                  List<RegionTracker.Positioned> odd) {
        long[] nanos = new long[MEASURED_PASSES];
        long[] allocated = new long[MEASURED_PASSES];
        long[] enters = new long[MEASURED_PASSES];
        long[] leaves = new long[MEASURED_PASSES];
        for (int pass = 0; pass < MEASURED_PASSES; pass++) {
            List<RegionTracker.Positioned> roster = pass % 2 == 0 ? even : odd;
            counter.reset();
            long allocatedBefore = allocatedBytes();
            long started = System.nanoTime();
            RegionTracker.samplePositioned(WORLD, roster);
            nanos[pass] = System.nanoTime() - started;
            allocated[pass] = allocatedBytes() - allocatedBefore;
            enters[pass] = counter.enters;
            leaves[pass] = counter.leaves;
        }

        long median = percentile(nanos, MEDIAN_PERCENT) / NANOS_PER_MICRO;
        long tail = percentile(nanos, TAIL_PERCENT) / NANOS_PER_MICRO;
        LOGGER.info("REGION_FANOUT scenario={} plugins={} regions={} players={} passes={} p50Us={} p95Us={}"
                        + " allocBytesPerPass={}",
                scenario, PLUGIN_COUNT, REGION_COUNT, PLAYER_COUNT, MEASURED_PASSES, median, tail,
                allocationPerPass(allocated));
        return new Fanout(enters, leaves);
    }

    private static long percentile(long[] values, int percent) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        int rank = (int) Math.ceil(percent / 100.0 * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }

    private static String allocationPerPass(long[] allocated) {
        return ALLOCATION_BEAN == null ? "n/a" : Long.toString(percentile(allocated, MEDIAN_PERCENT));
    }

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null ? 0L : ALLOCATION_BEAN.getCurrentThreadAllocatedBytes();
    }

    private static ThreadMXBean allocationBean() {
        Object bean = ManagementFactory.getThreadMXBean();
        if (bean instanceof ThreadMXBean allocation && allocation.isThreadAllocatedMemorySupported()) {
            if (!allocation.isThreadAllocatedMemoryEnabled()) {
                allocation.setThreadAllocatedMemoryEnabled(true);
            }
            return allocation;
        }
        LOGGER.info("REGION_FANOUT allocation metrics are unavailable on this JVM");
        return null;
    }

    private static Region region(int cell) {
        float x = cellX(cell);
        float y = cellY(cell);
        Cuboid shape = new Cuboid(x - HALF, y - HALF, GROUND - HALF, x + HALF, y + HALF, GROUND + HALF);
        return new Region(WORLD, "region-" + cell, shape, 0);
    }

    private static float cellX(int cell) {
        return (cell % COLUMNS) * CELL + CELL / 2f;
    }

    private static float cellY(int cell) {
        return (cell / COLUMNS) * CELL + CELL / 2f;
    }

    private static int neighbour(int cell) {
        return cell + 1 < PLAYER_COUNT ? cell + 1 : cell - 1;
    }

    /**
     * Counts the presence events published by the tracker for all plugins.
     */
    private static final class Counter {

        private long enters;
        private long leaves;

        @SubscribeEvent(AvrixEvents.REGION_ENTER)
        void onEnter(PluginData owner, Region region, IsoPlayer player) {
            enters++;
        }

        @SubscribeEvent(AvrixEvents.REGION_LEAVE)
        void onLeave(PluginData owner, Region region, IsoPlayer player) {
            leaves++;
        }

        private void reset() {
            enters = 0L;
            leaves = 0L;
        }
    }

    private record Fanout(long[] enters, long[] leaves) {
    }
}
