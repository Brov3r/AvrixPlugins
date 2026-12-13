package io.github.brov3r.survivex.access;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses compact access durations such as {@code 1d12h}.
 * <p>
 * A duration consists of one or more number-unit pairs. The supported units are seconds
 * ({@code s}), minutes ({@code m}), hours ({@code h}), days ({@code d}) and weeks ({@code w});
 * units are case-insensitive. Empty, zero, malformed, overflowing and excessively long values
 * are rejected, so a typo never turns a timed role or permission grant into a permanent one.
 * Durations above {@code 36500d} are rejected because they cannot be stored safely as epoch
 * milliseconds.
 */
final class AccessDuration {

    private static final Pattern SEGMENT = Pattern.compile("([0-9]+)([smhdwSMHDW])");
    private static final int MAX_INPUT_LENGTH = 32;
    private static final Duration MAXIMUM = Duration.ofDays(36500L);
    private static final long SECONDS_PER_MINUTE = 60L;
    private static final long SECONDS_PER_HOUR = 3600L;
    private static final long SECONDS_PER_DAY = 86400L;
    private static final long SECONDS_PER_WEEK = 604800L;

    /**
     * Prevents instantiation of the parsing utility.
     *
     * @throws UnsupportedOperationException always
     */
    private AccessDuration() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Parses a positive compact duration.
     *
     * @param value user-supplied duration text, for example {@code 1d12h}
     * @return parsed duration, or empty when the text is invalid
     */
    static Optional<Duration> parse(String value) {
        String raw = value == null ? "" : value.strip();
        if (raw.isEmpty() || raw.length() > MAX_INPUT_LENGTH) {
            return Optional.empty();
        }

        Matcher matcher = SEGMENT.matcher(raw);
        int cursor = 0;
        long seconds = 0L;
        boolean matched = false;
        while (matcher.find()) {
            if (matcher.start() != cursor) {
                return Optional.empty();
            }
            long amount;
            try {
                amount = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException ex) {
                return Optional.empty();
            }
            try {
                seconds = Math.addExact(seconds, Math.multiplyExact(amount, unitSeconds(matcher.group(2))));
            } catch (ArithmeticException ex) {
                return Optional.empty();
            }
            matched = true;
            cursor = matcher.end();
        }
        if (!matched || cursor != raw.length() || seconds <= 0L) {
            return Optional.empty();
        }
        Duration duration = Duration.ofSeconds(seconds);
        return duration.compareTo(MAXIMUM) <= 0 ? Optional.of(duration) : Optional.empty();
    }

    private static long unitSeconds(String unit) {
        return switch (Character.toLowerCase(unit.charAt(0))) {
            case 's' -> 1L;
            case 'm' -> SECONDS_PER_MINUTE;
            case 'h' -> SECONDS_PER_HOUR;
            case 'd' -> SECONDS_PER_DAY;
            case 'w' -> SECONDS_PER_WEEK;
            default -> 0L;
        };
    }
}
