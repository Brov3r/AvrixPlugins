package io.github.brov3r.survivex.moderation;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies parsing, normalization and overflow handling of limited sanction durations.
 */
class SanctionDurationTest {

    private static final Duration MAXIMUM = Duration.ofDays(30L);

    @Test
    void parsesEverySupportedUnit() {
        assertEquals(Duration.ofSeconds(30), required("30s"));
        assertEquals(Duration.ofMinutes(15), required("15m"));
        assertEquals(Duration.ofHours(2), required("2h"));
        assertEquals(Duration.ofDays(7), required("7d"));
        assertEquals(Duration.ofDays(7), required("1w"));
        assertEquals(Duration.ofHours(1), required("1H"));
    }

    @Test
    void combinesMultipleSegments() {
        assertEquals(Duration.ofMinutes(90), required("1h30m"));
        assertEquals(Duration.ofDays(8), required("1w1d"));
    }

    @Test
    void acceptsExactMaximumAndRejectsLongerDurations() {
        assertEquals(Duration.ofDays(30), required("30d"));
        assertTrue(SanctionDuration.parse("31d", MAXIMUM).isEmpty());
        assertTrue(SanctionDuration.parse("1w1d", Duration.ofDays(7L)).isEmpty());
    }

    @Test
    void rejectsZeroAndMalformedValues() {
        String[] malformed = {"", "  ", "0s", "0", "10", "m", "1x", "1h30", "1.5h", "-1h", "1 h", "h1"};
        for (String raw : malformed) {
            assertTrue(SanctionDuration.parse(raw, MAXIMUM).isEmpty(), raw);
        }
        assertTrue(SanctionDuration.parse(null, MAXIMUM).isEmpty());
    }

    @Test
    void rejectsOverflowingAmounts() {
        Duration unbounded = Duration.ofSeconds(Long.MAX_VALUE);

        assertTrue(SanctionDuration.parse("99999999999999999999s", unbounded).isEmpty());
        assertTrue(SanctionDuration.parse("9223372036854775807w", unbounded).isEmpty());
        assertTrue(SanctionDuration.parse("9223372036854775807s1s", unbounded).isEmpty());
    }

    @Test
    void acceptsLargestRepresentableSecondCount() {
        Duration unbounded = Duration.ofSeconds(Long.MAX_VALUE);

        assertEquals(unbounded, SanctionDuration.parse("9223372036854775807s", unbounded).orElseThrow());
    }

    @Test
    void recognisesPermanentMarkersOnlyAsWholeWords() {
        assertTrue(SanctionDuration.isPermanent("permanent"));
        assertTrue(SanctionDuration.isPermanent(" PERM "));
        assertTrue(SanctionDuration.isPermanent("forever"));
        assertFalse(SanctionDuration.isPermanent("permanentban"));
        assertFalse(SanctionDuration.isPermanent("30d"));
        assertFalse(SanctionDuration.isPermanent(null));
        assertTrue(SanctionDuration.parse("permanent", MAXIMUM).isEmpty());
    }

    @Test
    void rejectsInvalidMaximum() {
        assertTrue(SanctionDuration.parse("1h", null).isEmpty());
        assertTrue(SanctionDuration.parse("1h", Duration.ZERO).isEmpty());
        assertTrue(SanctionDuration.parse("1h", Duration.ofMinutes(-5L)).isEmpty());
    }

    @Test
    void describesDurationsInTheLargestWholeUnit() {
        assertEquals("2w", SanctionDuration.describe(Duration.ofDays(14L)));
        assertEquals("30d", SanctionDuration.describe(Duration.ofDays(30L)));
        assertEquals("2h", SanctionDuration.describe(Duration.ofHours(2L)));
        assertEquals("90m", SanctionDuration.describe(Duration.ofMinutes(90L)));
        assertEquals("61m", SanctionDuration.describe(Duration.ofMinutes(61L)));
        assertEquals("45s", SanctionDuration.describe(Duration.ofSeconds(45L)));
    }

    @Test
    void rendersRemainingTimeWithTheTwoLargestUnits() {
        assertEquals("0s", SanctionDuration.remaining(1_000L, 1_000L));
        assertEquals("0s", SanctionDuration.remaining(2_000L, 1_000L));
        assertEquals("1s", SanctionDuration.remaining(0L, 500L));
        assertEquals("45s", SanctionDuration.remaining(0L, 45_000L));
        assertEquals("1m 30s", SanctionDuration.remaining(0L, 90_000L));
        assertEquals("1h 1m", SanctionDuration.remaining(0L, 3_660_000L));
        assertEquals("2d 3h", SanctionDuration.remaining(0L, 183_600_000L));
        assertEquals("7d", SanctionDuration.remaining(0L, 604_800_000L));
    }

    private static Duration required(String raw) {
        return SanctionDuration.parse(raw, MAXIMUM).orElseThrow();
    }
}
