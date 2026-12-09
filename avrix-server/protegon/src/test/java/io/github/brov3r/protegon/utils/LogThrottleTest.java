package io.github.brov3r.protegon.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the per-key log throttle used by noisy packet diagnostics.
 */
class LogThrottleTest {

    @Test
    void firstCallIsAllowedAndRepeatsAreSuppressedInsideTheInterval() {
        LogThrottle throttle = new LogThrottle(1_000L);

        assertThat(throttle.allow("connection:type", 0L)).isTrue();
        assertThat(throttle.allow("connection:type", 500L)).isFalse();
        assertThat(throttle.allow("connection:type", 1_000L)).isTrue();
    }

    @Test
    void throttlingIsIndependentPerKey() {
        LogThrottle throttle = new LogThrottle(1_000L);

        assertThat(throttle.allow("first", 0L)).isTrue();
        assertThat(throttle.allow("second", 0L))
                .as("another connection or message type is not throttled")
                .isTrue();
        assertThat(throttle.allow("first", 10L)).isFalse();
    }

    @Test
    void nullKeyAlwaysPassesAndClearResetsState() {
        LogThrottle throttle = new LogThrottle(1_000L);

        assertThat(throttle.allow(null, 0L)).isTrue();
        assertThat(throttle.allow(null, 0L)).isTrue();

        assertThat(throttle.allow("key", 0L)).isTrue();
        throttle.clear();
        assertThat(throttle.allow("key", 0L)).isTrue();
    }
}
