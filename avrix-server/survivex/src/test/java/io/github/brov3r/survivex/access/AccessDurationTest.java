package io.github.brov3r.survivex.access;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies parsing, normalization and overflow handling of compact access durations.
 */
class AccessDurationTest {

    @Test
    void parsesEverySupportedUnit() {
        assertEquals(Duration.ofSeconds(30), required("30s"));
        assertEquals(Duration.ofMinutes(15), required("15m"));
        assertEquals(Duration.ofHours(2), required("2h"));
        assertEquals(Duration.ofDays(7), required("7d"));
        assertEquals(Duration.ofDays(7), required("1w"));
        assertEquals(Duration.ofHours(1), required(" 1H "));
    }

    @Test
    void combinesMultipleSegments() {
        assertEquals(Duration.ofMinutes(90), required("1h30m"));
        assertEquals(Duration.ofDays(8), required("1w1d"));
        assertEquals(Duration.ofHours(36), required("1d12h"));
        assertEquals(Duration.ofSeconds(90), required("1m30s"));
    }

    @Test
    void rejectsEmptyZeroAndMalformedValues() {
        String[] malformed = {"", "  ", "0s", "0", "10", "m", "1x", "1h30", "1.5h", "-1h", "1 h", "h1"};
        for (String raw : malformed) {
            assertTrue(AccessDuration.parse(raw).isEmpty(), raw);
        }
        assertTrue(AccessDuration.parse(null).isEmpty());
        assertTrue(AccessDuration.parse("1h30m1").isEmpty());
    }

    @Test
    void rejectsOverflowingAmounts() {
        assertTrue(AccessDuration.parse("99999999999999999999s").isEmpty());
        assertTrue(AccessDuration.parse("9223372036854775807w").isEmpty());
        assertTrue(AccessDuration.parse("9223372036854775807s1s").isEmpty());
    }

    @Test
    void capsDurationsToTheSupportedEpochRange() {
        assertEquals(Duration.ofDays(36500L), required("36500d"));
        assertTrue(AccessDuration.parse("36501d").isEmpty());
        assertTrue(AccessDuration.parse("9999999999999999s").isEmpty());
    }

    private static Duration required(String raw) {
        return AccessDuration.parse(raw).orElseThrow();
    }
}
