package io.github.brov3r.survivex.reward;

import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One promotional code definition created from command arguments or stored parameters.
 * <p>
 * The code spelling is trimmed but otherwise preserved, so the original value can be shown back
 * to the player. Optional command arguments may appear in any order and are validated strictly:
 * unknown, duplicated and malformed options are rejected instead of being ignored.
 *
 * @param code         trimmed code identifier of 1-64 ASCII letters, digits, underscores or hyphens
 * @param type         one of {@code kit}, {@code permission} or {@code event}
 * @param value        kit identifier, permission node or event name
 * @param maxUses      maximum redemptions across all accounts, {@code 0} for unlimited
 * @param perAccount   positive maximum redemptions per account
 * @param expires      expiry instant relative to the supplied current time, or {@code null}
 * @param grantSeconds permission grant duration in seconds, {@code 0} for a permanent grant
 */
record PromoDefinition(String code, String type, String value, int maxUses, int perAccount,
                       Instant expires, int grantSeconds) {

    private static final Pattern CODE_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern PERMISSION_PATTERN =
            Pattern.compile("[A-Za-z0-9_*][A-Za-z0-9_.*-]*");
    private static final Pattern DURATION_PATTERN = Pattern.compile("[0-9]+[smhdwSMHDW]");
    private static final int MAX_VALUE_LENGTH = 128;
    private static final String HELP_CODE = "help";

    /**
     * Parses promotional code command arguments.
     *
     * @param args code, type and value followed by any number of {@code key=value} options
     * @param now  current instant used to resolve the relative {@code expires} option
     * @return validated definition
     * @throws IllegalArgumentException if the arguments are missing or any field is invalid
     */
    static PromoDefinition parse(String[] args, Instant now) {
        if (args == null || args.length < 3) {
            throw new IllegalArgumentException(
                    "Promo definition requires a code, a type and a value");
        }
        if (now == null) {
            throw new IllegalArgumentException("Current time cannot be null");
        }
        String code = args[0] == null ? "" : args[0].strip();
        if (!CODE_PATTERN.matcher(code).matches() || HELP_CODE.equalsIgnoreCase(code)) {
            throw new IllegalArgumentException(
                    "Promo code must match [A-Za-z0-9_-]{1,64} and cannot be 'help'");
        }
        String type = args[1] == null ? "" : args[1];
        if (!type.equals("kit") && !type.equals("permission") && !type.equals("event")) {
            throw new IllegalArgumentException("Promo type must be kit, permission or event");
        }
        String value = validateValue(type, args[2]);

        int maxUses = 0;
        int perAccount = 1;
        Instant expires = null;
        int grantSeconds = 0;
        Set<String> seen = new HashSet<>();
        for (int index = 3; index < args.length; index++) {
            String token = args[index];
            int separator = token == null ? -1 : token.indexOf('=');
            if (separator <= 0 || separator == token.length() - 1
                    || token.indexOf('=', separator + 1) >= 0) {
                throw new IllegalArgumentException("Malformed promo option: " + token);
            }
            String key = token.substring(0, separator);
            String optionValue = token.substring(separator + 1);
            if (!seen.add(key)) {
                throw new IllegalArgumentException("Duplicate promo option: " + key);
            }
            switch (key) {
                case "uses" -> maxUses = parseCount(optionValue, 0, "uses");
                case "per-account" -> perAccount = parseCount(optionValue, 1, "per-account");
                case "expires" -> expires = resolveExpiry(now, optionValue);
                case "duration" -> {
                    if (!type.equals("permission")) {
                        throw new IllegalArgumentException(
                                "Promo duration is only valid for permission codes");
                    }
                    grantSeconds = parseDuration(optionValue, "duration");
                }
                default -> throw new IllegalArgumentException("Unknown promo option: " + key);
            }
        }
        return new PromoDefinition(code, type, value, maxUses, perAccount, expires, grantSeconds);
    }

    /**
     * Converts this definition into a validated promotional code.
     *
     * @return code definition parsed and validated by the regular promo code loader
     */
    PromoCode toPromoCode() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        if (type.equals("event")) {
            node.node("event").raw(value);
        } else {
            node.node("reward", type).raw(value);
            if (type.equals("permission") && grantSeconds > 0) {
                node.node("reward", "duration-seconds").raw(grantSeconds);
            }
        }
        node.node("max-uses").raw(maxUses);
        node.node("max-uses-per-account").raw(perAccount);
        if (expires != null) {
            node.node("available-until").raw(expires.toString());
        }
        return PromoCode.parse(code, node);
    }

    private static String validateValue(String type, String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_VALUE_LENGTH
                || containsWhitespace(raw)) {
            throw new IllegalArgumentException(
                    "Promo value must be nonblank, contain no whitespace and have at most 128 characters");
        }
        if (type.equals("event")) {
            PromoCode.validateEventName(raw);
        }
        if (type.equals("permission")
                && (!PERMISSION_PATTERN.matcher(raw).matches() || raw.startsWith("-"))) {
            throw new IllegalArgumentException("Invalid promo permission node: " + raw);
        }
        return raw;
    }

    private static int parseCount(String text, int minimum, String option) {
        if (!digits(text)) {
            throw new IllegalArgumentException("Promo " + option + " must be an integer");
        }
        long value;
        try {
            value = Long.parseLong(text);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Promo " + option + " is out of range", ex);
        }
        if (value < minimum || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Promo " + option + " is out of range");
        }
        return (int) value;
    }

    private static Instant resolveExpiry(Instant now, String text) {
        long seconds = parseDuration(text, "expires");
        try {
            return now.plusSeconds(seconds);
        } catch (DateTimeException | ArithmeticException ex) {
            throw new IllegalArgumentException("Promo expires is out of range", ex);
        }
    }

    private static int parseDuration(String text, String option) {
        if (!DURATION_PATTERN.matcher(text).matches()) {
            throw new IllegalArgumentException(
                    "Promo " + option + " must be a positive number followed by s, m, h, d or w");
        }
        long amount;
        try {
            amount = Long.parseLong(text.substring(0, text.length() - 1));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Promo " + option + " is out of range", ex);
        }
        long seconds;
        try {
            seconds = Math.multiplyExact(amount, unitSeconds(text.charAt(text.length() - 1)));
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Promo " + option + " is out of range", ex);
        }
        if (seconds < 1 || seconds > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Promo " + option + " is out of range");
        }
        return (int) seconds;
    }

    private static long unitSeconds(char unit) {
        return switch (Character.toLowerCase(unit)) {
            case 's' -> 1L;
            case 'm' -> 60L;
            case 'h' -> 3600L;
            case 'd' -> 86400L;
            case 'w' -> 604800L;
            default -> 0L;
        };
    }

    private static boolean digits(String text) {
        if (text.isEmpty()) {
            return false;
        }
        for (int index = 0; index < text.length(); index++) {
            if (!Character.isDigit(text.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}
