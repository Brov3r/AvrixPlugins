package io.github.brov3r.survivex.travel;

import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.Objects;

/**
 * Warmup settings applied after a teleport request is accepted.
 *
 * @param seconds      warmup duration in seconds, clamped to {@code 0..300}
 * @param cancelOnMove whether moving during the warmup cancels the teleport
 */
record TpaWarmup(int seconds, boolean cancelOnMove) {

    private static final int MAX_SECONDS = 300;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final double MOVE_THRESHOLD = 0.05;

    /**
     * Loads warmup settings and fills missing values in the travel section.
     *
     * @param root raw plugin configuration root
     * @return warmup settings with the delay clamped to the supported range
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static TpaWarmup load(CommentedConfigurationNode root) {
        Objects.requireNonNull(root, "Root node cannot be null");
        CommentedConfigurationNode travel = root.node("travel");

        CommentedConfigurationNode delay = travel.node("tpa-delay-seconds");
        Object delayRaw = delay.raw();
        if (delayRaw == null) {
            delay.raw(0);
        }
        long rawSeconds = delayRaw instanceof Number number ? number.longValue() : 0L;
        int seconds = (int) Math.max(0L, Math.min(MAX_SECONDS, rawSeconds));

        CommentedConfigurationNode cancel = travel.node("tpa-cancel-on-move");
        Object cancelRaw = cancel.raw();
        if (cancelRaw == null) {
            cancel.raw(true);
        }
        boolean cancelOnMove = !(cancelRaw instanceof Boolean value) || value;

        return new TpaWarmup(seconds, cancelOnMove);
    }

    /**
     * Checks whether the player moved far enough to cancel the warmup.
     * <p>
     * Small coordinate jitter up to {@code 0.05} tiles on any axis combination is ignored.
     * The check uses fractional X, Y and Z coordinates, so floor changes are detected.
     *
     * @param start   position captured when the warmup started
     * @param current current player position
     * @return {@code true} when cancellation is enabled and the distance exceeds the jitter threshold
     * @throws NullPointerException if {@code start} or {@code current} is {@code null}
     */
    boolean moved(Point start, Point current) {
        if (!cancelOnMove) {
            return false;
        }
        Objects.requireNonNull(start, "Start position cannot be null");
        Objects.requireNonNull(current, "Current position cannot be null");
        double dx = current.x() - start.x();
        double dy = current.y() - start.y();
        double dz = current.z() - start.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz) > MOVE_THRESHOLD;
    }

    /**
     * Checks whether the warmup duration has elapsed.
     *
     * @param elapsedNanos nanoseconds elapsed since the warmup started
     * @return {@code true} when the elapsed time reaches the configured duration
     */
    boolean ready(long elapsedNanos) {
        return elapsedNanos >= seconds * NANOS_PER_SECOND;
    }
}
