package io.github.brov3r.survivex.world;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the strict clock parsing and restart countdown rules without a running game.
 */
class WorldCommandsTest {

    @Test
    void parseClockAcceptsStrictDayBoundaries() {
        assertEquals(Optional.of(LocalTime.MIDNIGHT), WorldCommands.parseClock("00:00"));
        assertEquals(Optional.of(LocalTime.of(23, 59)), WorldCommands.parseClock("23:59"));
        assertEquals(Optional.of(LocalTime.of(9, 30)), WorldCommands.parseClock("09:30"));
        assertEquals(Optional.of(LocalTime.NOON), WorldCommands.parseClock(" 12:00 "));
    }

    @Test
    void parseClockRejectsOutOfRangeAndNonStrictValues() {
        List<String> invalid = List.of("24:00", "23:60", "9:30", "09:5", "12:00:00", "", "noon", "-1:00", "09-30");
        for (String value : invalid) {
            assertTrue(WorldCommands.parseClock(value).isEmpty(), value);
        }
        assertTrue(WorldCommands.parseClock(null).isEmpty());
    }

    @Test
    void countdownWarnsAtEachMilestoneAndExpiresAfterTheFullDelay() {
        Restart.Countdown countdown = new Restart.Countdown(120);
        List<Integer> warnings = new ArrayList<>();
        int ticks = 0;
        while (!countdown.isExpired() && ticks <= 200) {
            if (countdown.tick() == Restart.Step.WARNING) {
                warnings.add(countdown.remainingSeconds());
            }
            ticks++;
        }
        assertTrue(countdown.isExpired());
        assertEquals(120, ticks);
        assertEquals(List.of(60, 30, 10, 5, 4, 3, 2, 1), warnings);
        assertEquals(0, countdown.remainingSeconds());
        assertFalse(countdown.isCancelled());
    }

    @Test
    void cancelledCountdownNeverExpires() {
        Restart.Countdown countdown = new Restart.Countdown(10);
        assertEquals(Restart.Step.NONE, countdown.tick());
        assertTrue(countdown.cancel());
        assertFalse(countdown.cancel());
        assertEquals(Restart.Step.NONE, countdown.tick());
        assertEquals(9, countdown.remainingSeconds());
        assertTrue(countdown.isCancelled());
        assertFalse(countdown.isExpired());
    }

    @Test
    void countdownRejectsDelaysOutsideTheSupportedRange() {
        assertThrows(IllegalArgumentException.class, () -> new Restart.Countdown(0));
        assertThrows(IllegalArgumentException.class, () -> new Restart.Countdown(86_401));
    }

    @Test
    void shortestCountdownExpiresOnTheFirstTick() {
        Restart.Countdown shortest = new Restart.Countdown(1);
        assertEquals(Restart.Step.EXPIRED, shortest.tick());
        assertEquals(0, shortest.remainingSeconds());
    }

    @Test
    void parseSecondsAcceptsOnlyWholeValuesInsideTheSupportedRange() {
        assertEquals(OptionalInt.of(1), Restart.parseSeconds("1"));
        assertEquals(OptionalInt.of(86_400), Restart.parseSeconds("86400"));
        assertEquals(OptionalInt.of(12), Restart.parseSeconds(" 12 "));
        for (String value : List.of("0", "86401", "-1", "1.5", "", "abc", "12s")) {
            assertTrue(Restart.parseSeconds(value).isEmpty(), value);
        }
        assertTrue(Restart.parseSeconds(null).isEmpty());
    }

    @Test
    void clampDelayKeepsConfiguredDefaultsInsideTheSupportedRange() {
        assertEquals(1, Restart.clampDelay(0));
        assertEquals(1, Restart.clampDelay(-5));
        assertEquals(86_400, Restart.clampDelay(90_000));
        assertEquals(60, Restart.clampDelay(60));
    }
}
