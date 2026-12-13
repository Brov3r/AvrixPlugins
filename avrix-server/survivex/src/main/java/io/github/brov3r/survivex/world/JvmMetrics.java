package io.github.brov3r.survivex.world;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.util.Locale;

/**
 * Reads and formats the live JVM values used by the uptime and performance commands.
 */
final class JvmMetrics {
    /**
     * Heap size at or above this value is reported as unlimited instead of a byte count.
     */
    static final long UNLIMITED_THRESHOLD = Long.MAX_VALUE / 2;

    private static final long MILLIS_PER_SECOND = 1_000L;
    private static final long SECONDS_PER_MINUTE = 60L;
    private static final long SECONDS_PER_HOUR = 3_600L;
    private static final long SECONDS_PER_DAY = 86_400L;
    private static final double BYTES_PER_MEBIBYTE = 1024.0 * 1024.0;

    /**
     * Prevents instantiation of the metric helper.
     *
     * @throws UnsupportedOperationException always
     */
    private JvmMetrics() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns the uptime of the running JVM process.
     *
     * @return uptime in milliseconds
     */
    static long uptimeMillis() {
        return ManagementFactory.getRuntimeMXBean().getUptime();
    }

    /**
     * Captures the current JVM memory, CPU, thread and garbage collection values.
     *
     * @return immutable snapshot of the live metrics
     */
    static Snapshot snapshot() {
        Runtime runtime = Runtime.getRuntime();
        long committedBytes = runtime.totalMemory();
        long usedBytes = Math.max(0L, committedBytes - runtime.freeMemory());
        long maxBytes = runtime.maxMemory();

        double processCpuLoad = -1.0;
        double systemCpuLoad = -1.0;
        OperatingSystemMXBean operatingSystem = ManagementFactory.getOperatingSystemMXBean();
        if (operatingSystem instanceof com.sun.management.OperatingSystemMXBean extended) {
            processCpuLoad = extended.getProcessCpuLoad();
            systemCpuLoad = extended.getCpuLoad();
        }

        long gcCount = 0L;
        long gcTimeMillis = 0L;
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = collector.getCollectionCount();
            if (count > 0L) {
                gcCount += count;
            }
            long time = collector.getCollectionTime();
            if (time > 0L) {
                gcTimeMillis += time;
            }
        }

        return new Snapshot(uptimeMillis(), usedBytes, committedBytes, maxBytes, processCpuLoad, systemCpuLoad,
                ManagementFactory.getThreadMXBean().getThreadCount(), gcCount, gcTimeMillis);
    }

    /**
     * Formats a duration as the largest nonzero day, hour, minute and second units.
     *
     * @param millis duration in milliseconds, negative values are treated as zero
     * @return compact duration such as {@code 1d 2h 3m 4s}
     */
    static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis) / MILLIS_PER_SECOND;
        long days = totalSeconds / SECONDS_PER_DAY;
        long hours = totalSeconds % SECONDS_PER_DAY / SECONDS_PER_HOUR;
        long minutes = totalSeconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE;
        long seconds = totalSeconds % SECONDS_PER_MINUTE;
        StringBuilder result = new StringBuilder();
        appendUnit(result, days, "d");
        appendUnit(result, hours, "h");
        appendUnit(result, minutes, "m");
        appendUnit(result, seconds, "s");
        return result.length() == 0 ? "0s" : result.toString();
    }

    /**
     * Formats a byte count as mebibytes with one decimal digit.
     *
     * @param bytes byte count, negative values are treated as zero
     * @return locale-independent mebibyte text
     */
    static String formatBytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f MiB", Math.max(0L, bytes) / BYTES_PER_MEBIBYTE);
    }

    /**
     * Formats a CPU load ratio as a percentage with one decimal digit.
     *
     * @param ratio CPU load in the range {@code 0-1}
     * @return locale-independent percentage text
     */
    static String formatPercent(double ratio) {
        return String.format(Locale.ROOT, "%.1f%%", ratio * 100.0);
    }

    /**
     * Appends a nonzero duration unit to a result builder.
     *
     * @param result builder that receives the unit
     * @param value  unit value
     * @param suffix unit suffix such as {@code h}
     */
    private static void appendUnit(StringBuilder result, long value, String suffix) {
        if (value <= 0L) {
            return;
        }
        if (result.length() > 0) {
            result.append(' ');
        }
        result.append(value).append(suffix);
    }

    /**
     * Immutable values read from the JVM for one performance report.
     *
     * @param uptimeMillis    JVM uptime in milliseconds
     * @param usedBytes       heap bytes in use
     * @param committedBytes  heap bytes committed by the JVM
     * @param maxBytes        maximum heap bytes, or a very large value when unlimited
     * @param processCpuLoad  process CPU load in the range {@code 0-1}, negative when unavailable
     * @param systemCpuLoad   system CPU load in the range {@code 0-1}, negative when unavailable
     * @param threadCount     live thread count
     * @param gcCount         total garbage collection count
     * @param gcTimeMillis    total garbage collection time in milliseconds
     */
    record Snapshot(long uptimeMillis, long usedBytes, long committedBytes, long maxBytes,
                    double processCpuLoad, double systemCpuLoad, int threadCount,
                    long gcCount, long gcTimeMillis) {
    }
}
