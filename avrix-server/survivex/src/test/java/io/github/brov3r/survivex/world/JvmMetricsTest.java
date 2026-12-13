package io.github.brov3r.survivex.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the JVM metric formatting and snapshot used by the uptime and performance commands.
 */
class JvmMetricsTest {

    @Test
    void formatsDurationsWithTheLargestNonzeroUnits() {
        assertEquals("0s", JvmMetrics.formatDuration(0L));
        assertEquals("0s", JvmMetrics.formatDuration(-1L));
        assertEquals("5s", JvmMetrics.formatDuration(5_999L));
        assertEquals("1m 5s", JvmMetrics.formatDuration(65_000L));
        assertEquals("1h", JvmMetrics.formatDuration(3_600_000L));
        assertEquals("2h 3m 4s", JvmMetrics.formatDuration((2 * 3_600L + 3 * 60L + 4L) * 1_000L));
        assertEquals("1d 1h 1m 1s",
                JvmMetrics.formatDuration((86_400L + 3_600L + 60L + 1L) * 1_000L));
    }

    @Test
    void formatsBytesAsMebibytes() {
        assertEquals("0.0 MiB", JvmMetrics.formatBytes(-1L));
        assertEquals("0.0 MiB", JvmMetrics.formatBytes(0L));
        assertEquals("1.0 MiB", JvmMetrics.formatBytes(1024L * 1024L));
        assertEquals("1.5 MiB", JvmMetrics.formatBytes(1024L * 1024L + 512L * 1024L));
    }

    @Test
    void formatsCpuRatiosAsPercentages() {
        assertEquals("0.0%", JvmMetrics.formatPercent(0.0));
        assertEquals("12.3%", JvmMetrics.formatPercent(0.1234));
        assertEquals("100.0%", JvmMetrics.formatPercent(1.0));
    }

    @Test
    void snapshotReportsConsistentLiveValues() {
        JvmMetrics.Snapshot snapshot = JvmMetrics.snapshot();

        assertTrue(snapshot.uptimeMillis() >= 0L);
        assertTrue(snapshot.committedBytes() > 0L);
        assertTrue(snapshot.usedBytes() >= 0L);
        assertTrue(snapshot.usedBytes() <= snapshot.committedBytes());
        assertTrue(snapshot.threadCount() > 0);
        assertTrue(snapshot.gcCount() >= 0L);
        assertTrue(snapshot.gcTimeMillis() >= 0L);
    }
}
