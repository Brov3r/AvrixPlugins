package io.github.brov3r.protegon.utils;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Per-key throttle for repeated diagnostic log messages.
 *
 * <p>The first call for a key is always accepted. Further calls are rejected until the
 * configured interval has elapsed. Keys are held weakly, so state for a disconnected
 * connection is released together with the connection object.</p>
 */
public final class LogThrottle {
    private final long intervalMillis;
    private final Map<Object, Long> lastAcceptedAt = new WeakHashMap<>();

    /**
     * Creates a throttle with the given minimum interval.
     *
     * @param intervalMillis minimum time between accepted calls, or a negative value for zero
     */
    public LogThrottle(long intervalMillis) {
        this.intervalMillis = Math.max(0L, intervalMillis);
    }

    /**
     * Checks whether a message for the key may be logged at this time.
     *
     * @param key       connection or message identity
     * @param nowMillis current time in milliseconds
     * @return {@code true} for the first call and after the interval elapsed
     */
    public synchronized boolean allow(Object key, long nowMillis) {
        if (key == null) {
            return true;
        }

        Long previous = lastAcceptedAt.get(key);
        if (previous != null && nowMillis - previous < intervalMillis) {
            return false;
        }

        lastAcceptedAt.put(key, nowMillis);
        return true;
    }

    /**
     * Checks whether a message for the key may be logged using the current time.
     *
     * @param key connection or message identity
     * @return {@code true} for the first call and after the interval elapsed
     */
    public boolean allow(Object key) {
        return allow(key, System.currentTimeMillis());
    }

    /**
     * Forgets all throttle state.
     */
    public synchronized void clear() {
        lastAcceptedAt.clear();
    }
}
