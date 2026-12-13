package io.github.brov3r.survivex.moderation;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses limited sanction durations and recognises permanent sanctions.
 * <p>
 * A duration consists of one or more number-unit pairs such as {@code 30m}, {@code 2h} or
 * {@code 1d12h}. The supported units are seconds ({@code s}), minutes ({@code m}), hours ({@code h}),
 * days ({@code d}) and weeks ({@code w}); units are case-insensitive. Empty, zero, malformed,
 * overflowing and over-limit values are rejected, so a typo can never silently turn into an
 * unintended or permanent sanction.
 */
final class SanctionDuration {

    /**
     * Expiry value that marks a sanction as permanent.
     */
    static final long PERMANENT_EXPIRY = Long.MAX_VALUE;

    /**
     * Default upper bound applied to a limited sanction.
     */
    static final Duration DEFAULT_MAXIMUM = Duration.ofDays(30);

    private static final Pattern SEGMENT = Pattern.compile("([0-9]+)([smhdwSMHDW])");
    private static final int MAX_INPUT_LENGTH = 32;
    private static final long SECONDS_PER_MINUTE = 60L;
    private static final long SECONDS_PER_HOUR = 3600L;
    private static final long SECONDS_PER_DAY = 86400L;
    private static final long SECONDS_PER_WEEK = 604800L;

    /**
     * Prevents instantiation of the parsing utility.
     *
     * @throws UnsupportedOperationException always
     */
    private SanctionDuration() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Checks whether the value denotes a permanent sanction.
     * <p>
     * Recognised markers are {@code permanent}, {@code perm} and {@code forever}, ignoring case and
     * surrounding whitespace.
     *
     * @param raw user-supplied duration text
     * @return {@code true} if the value is a permanent marker
     */
    static boolean isPermanent(String raw) {
        if (raw == null) {
            return false;
        }
        String value = raw.strip();
        return value.equalsIgnoreCase("permanent")
                || value.equalsIgnoreCase("perm")
                || value.equalsIgnoreCase("forever");
    }

    /**
     * Parses a limited duration that must not exceed the given maximum.
     * <p>
     * The method never throws on malformed input and never maps a value to a permanent sanction.
     * A value that is zero, larger than the maximum or not representable as a duration is rejected.
     *
     * @param raw     user-supplied duration text, for example {@code 1h30m}
     * @param maximum inclusive upper bound for the parsed duration
     * @return parsed duration, or empty when the text is invalid or exceeds the maximum
     */
    static Optional<Duration> parse(String raw, Duration maximum) {
        if (raw == null || maximum == null || maximum.isZero() || maximum.isNegative()) {
            return Optional.empty();
        }
        String value = raw.strip();
        if (value.isEmpty() || value.length() > MAX_INPUT_LENGTH) {
            return Optional.empty();
        }

        Matcher matcher = SEGMENT.matcher(value);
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
        if (!matched || cursor != value.length() || seconds <= 0L) {
            return Optional.empty();
        }

        Duration duration = Duration.ofSeconds(seconds);
        return duration.compareTo(maximum) <= 0 ? Optional.of(duration) : Optional.empty();
    }

    /**
     * Renders a duration using the largest whole supported unit.
     * <p>
     * Values that are not a whole number of seconds are truncated to seconds.
     *
     * @param duration duration to render
     * @return compact representation such as {@code 30m}, {@code 2h} or {@code 7d}
     * @throws NullPointerException if {@code duration} is {@code null}
     */
    static String describe(Duration duration) {
        Objects.requireNonNull(duration, "Duration cannot be null");
        long seconds = duration.getSeconds();
        if (seconds <= 0L) {
            return "0s";
        }
        if (seconds % SECONDS_PER_WEEK == 0L) {
            return seconds / SECONDS_PER_WEEK + "w";
        }
        if (seconds % SECONDS_PER_DAY == 0L) {
            return seconds / SECONDS_PER_DAY + "d";
        }
        if (seconds % SECONDS_PER_HOUR == 0L) {
            return seconds / SECONDS_PER_HOUR + "h";
        }
        if (seconds % SECONDS_PER_MINUTE == 0L) {
            return seconds / SECONDS_PER_MINUTE + "m";
        }
        return seconds + "s";
    }

    /**
     * Renders the time left until a deadline using the two largest non-zero units.
     * <p>
     * The result is meant for moderation listings: {@code 2d 3h}, {@code 5h 10m}, {@code 1m 30s} or
     * {@code 45s}. Sub-second remainders are rounded up, and a deadline that is already reached
     * renders as {@code 0s}.
     *
     * @param now      current time in epoch milliseconds
     * @param deadline deadline in epoch milliseconds
     * @return compact remaining time
     */
    static String remaining(final long now, final long deadline) {
        if (deadline <= now) {
            return "0s";
        }
        long seconds = Math.ceilDiv(deadline - now, 1000L);
        long[] values = {
                seconds / SECONDS_PER_DAY,
                seconds % SECONDS_PER_DAY / SECONDS_PER_HOUR,
                seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE,
                seconds % SECONDS_PER_MINUTE
        };
        char[] units = {'d', 'h', 'm', 's'};
        StringBuilder result = new StringBuilder();
        int rendered = 0;
        for (int index = 0; index < values.length && rendered < 2; index++) {
            if (values[index] == 0L) {
                continue;
            }
            if (rendered > 0) {
                result.append(' ');
            }
            result.append(values[index]).append(units[index]);
            rendered++;
        }
        return result.isEmpty() ? "0s" : result.toString();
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
