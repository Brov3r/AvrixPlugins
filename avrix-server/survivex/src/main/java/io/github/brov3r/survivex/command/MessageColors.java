package io.github.brov3r.survivex.command;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Pure color palette for the standard chat message catalog.
 * <p>
 * The palette classifies message keys into five soft colors that stay readable on the dark chat
 * background. {@link #style(String, String)} wraps every standard template in one outer tag and
 * accents each numeric placeholder with a nested tag; it leaves values that already contain markup
 * untouched. The class has no plugin or game dependencies, so configuration generators can call it
 * directly.
 */
final class MessageColors {

    /**
     * Soft coral used for errors, refusals and blocked actions.
     */
    private static final String ERROR = "#FF8585";

    /**
     * Soft mint used for successful actions.
     */
    private static final String SUCCESS = "#83E6A3";

    /**
     * Soft gold used for warnings, limits, waiting states and hints.
     */
    private static final String WARNING = "#FFD479";

    /**
     * Sky blue used for headers, destination names and server-wide notices.
     */
    private static final String HEADER = "#79CBFF";

    /**
     * Light cold tone used for every remaining informational message.
     */
    private static final String TEXT = "#D6E6F5";

    private static final Map<String, String> KEY_COLORS = Map.ofEntries(
            // Server information and subheaders that are not detected by the generic suffixes.
            Map.entry("sx-info", HEADER),
            Map.entry("travel-homes", HEADER),
            Map.entry("mod-banlist-permanent", HEADER),
            Map.entry("mod-banlist-temporary", HEADER),

            // Successful actions without a common success suffix.
            Map.entry("success", SUCCESS),
            Map.entry("health-cure-self", SUCCESS),
            Map.entry("health-cure-target", SUCCESS),
            Map.entry("health-feed-self", SUCCESS),
            Map.entry("health-feed-target", SUCCESS),
            Map.entry("health-heal-self", SUCCESS),
            Map.entry("health-heal-target", SUCCESS),
            Map.entry("health-extinguish-self", SUCCESS),
            Map.entry("health-extinguish-target", SUCCESS),
            Map.entry("health-burn", SUCCESS),
            Map.entry("health-kill", SUCCESS),
            Map.entry("resetcooldowns-all", SUCCESS),
            Map.entry("resetcooldowns-path", SUCCESS),
            Map.entry("kit-list-ready", SUCCESS),
            Map.entry("promo-delete-disabled", SUCCESS),
            Map.entry("info-reports-closed", SUCCESS),
            Map.entry("mod-mute-permanent", SUCCESS),
            Map.entry("mod-gag-permanent", SUCCESS),
            Map.entry("mod-freeze-permanent", SUCCESS),
            Map.entry("mod-freeze-timed", SUCCESS),
            Map.entry("mod-freeze-off", SUCCESS),
            Map.entry("mod-freeze-expired", SUCCESS),
            Map.entry("mod-jail-permanent", SUCCESS),
            Map.entry("mod-jail-timed", SUCCESS),
            Map.entry("mod-jail-expired", SUCCESS),

            // Warnings, hints and informational states without a common suffix.
            Map.entry("social-poll-vote-hint", WARNING),
            Map.entry("daily-status-ready", WARNING),
            Map.entry("daily-status-claimed", WARNING),
            Map.entry("daily-info-none", WARNING),
            Map.entry("travel-warp-none", WARNING),
            Map.entry("travel-homes-none", WARNING),
            Map.entry("travel-tpa-received", WARNING),
            Map.entry("travel-tpahere-received", WARNING),
            Map.entry("mail-unread", WARNING),
            Map.entry("social-staff-empty", WARNING),
            Map.entry("referral-claim-none", WARNING),
            Map.entry("referral-info-unbound", WARNING),
            Map.entry("referral-info-window-closed", WARNING),
            Map.entry("info-discord", WARNING),
            Map.entry("kit-list-empty", WARNING),
            Map.entry("resetcooldowns-all-none", WARNING),
            Map.entry("resetcooldowns-path-none", WARNING),
            Map.entry("mod-mute-status-active", WARNING),
            Map.entry("mod-gag-status-active", WARNING),
            Map.entry("promo-disabled", WARNING),
            Map.entry("promo-no-event", WARNING),
            Map.entry("vehicle-none-nearby", WARNING),

            // Personal statistics and status values that must not inherit a generic suffix color.
            Map.entry("stats-session-self", TEXT),
            Map.entry("stats-pstats-self", TEXT),
            Map.entry("history-playtime-self", TEXT),
            Map.entry("history-seen-offline", TEXT),
            Map.entry("health-infection-self", TEXT),
            Map.entry("health-infection-detected", ERROR),
            Map.entry("health-infection-not-detected", SUCCESS),
            Map.entry("world-info-on", SUCCESS),
            Map.entry("world-info-off", WARNING),

            // Errors, refusals and blocked actions without a common suffix.
            Map.entry("player-only", ERROR),
            Map.entry("not-found", ERROR),
            Map.entry("denied", ERROR),
            Map.entry("failed", ERROR),
            Map.entry("unknown", ERROR),
            Map.entry("landing-safehouse", ERROR),
            Map.entry("landing-unstuck-cancelled", ERROR),
            Map.entry("travel-shome-none", ERROR),
            Map.entry("travel-tpa-cancelled", ERROR),
            Map.entry("travel-tpa-cancelled-target", ERROR),
            Map.entry("travel-tpa-moved", ERROR),
            Map.entry("travel-tpa-interrupted", ERROR),
            Map.entry("travel-tpa-no-request", ERROR),
            Map.entry("travel-tpa-no-here-request", ERROR),
            Map.entry("tpoffline-online", ERROR),
            Map.entry("tpoffline-ambiguous", ERROR),
            Map.entry("health-cure-none-self", ERROR),
            Map.entry("health-cure-none-target", ERROR),
            Map.entry("health-target-dead", ERROR),
            Map.entry("createkit-empty", ERROR),
            Map.entry("social-helpop-empty", ERROR),
            Map.entry("social-vote-none", ERROR),
            Map.entry("chunk-capability", ERROR),
            Map.entry("chunk-wipe-pending", ERROR),
            Map.entry("world-wipe-triggered", ERROR),
            Map.entry("mod-tempkick-active", ERROR),
            Map.entry("mod-unwarn-none", ERROR),
            Map.entry("mod-freeze-notice", ERROR),
            Map.entry("mod-jail-notice", ERROR),
            Map.entry("mod-gag-blocked", ERROR),
            Map.entry("role-default", ERROR),
            Map.entry("role-referenced", ERROR),
            Map.entry("vehicle-action-spawn-player", ERROR),
            Map.entry("vehicle-action-spawn-model", ERROR),
            Map.entry("vehicle-action-spawn-floor", ERROR),
            Map.entry("vehicle-action-spawn-size", ERROR),
            Map.entry("referral-bind-late", ERROR),
            Map.entry("perm-revoke-none", ERROR)
    );

    private static final List<String> ERROR_MARKERS = List.of(
            "-failed", "-denied", "-invalid", "-not-found", "-unknown", "-unset",
            "-unavailable", "-disabled", "-busy", "-unsafe", "-out-of-bounds",
            "-no-space", "-broken", "-missing", "-protected", "-immutable",
            "-read-only", "-exists", "-already", "-self", "-cycle", "-dead",
            "-blocked", "-gagged", "-required", "-conflict", "-too-soon",
            "-too-far", "-offline", "-interrupted", "-moved", "-page-out",
            "-locked", "-error", "-ambiguous", "-too-large", "-no-tank",
            "-occupied", "-animals", "-towed", "-moving", "-client",
            "-console", "-exhausted", "-duplicate", "-incomplete"
    );

    private static final List<String> SUCCESS_MARKERS = List.of(
            "-success", "-allowed", "-created", "-deleted", "-removed", "-set",
            "-cleared", "-claimed", "-redeemed", "-arrived", "-sent", "-bound",
            "-done", "-added", "-lifted", "-grant", "-accepted", "-started",
            "-shown", "-completed"
    );

    private static final List<String> SUCCESS_SUFFIXES = List.of(
            "-cancel", "-cancelled", "-release", "-released"
    );

    private static final List<String> WARNING_MARKERS = List.of(
            "-usage", "-limit", "-cooldown", "-wait", "-hint", "-note", "-warning",
            "-uncertain", "-partial", "-retry", "-clock", "-unranked", "-truncated",
            "-pending", "-queued", "-staging", "-scheduled", "-overdue", "-status",
            "-page", "-more", "-idle", "-no-reward", "-running", "-start"
    );

    private static final List<String> STYLE_MARKERS = List.of(
            "<color", "<rgb", "<pushrgb", "<ghc", "<bhc", "<font", "<size",
            "<red>", "<green>", "<good>", "<bad>", "<orange>"
    );

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[0-9]+\\}");
    private static final String OPEN_TAG = "<color:";
    private static final String CLOSE_TAG = "</color>";

    private static final Map<String, String> LEGACY_DEFAULTS = Map.of(
            "landing-target-random", "Random location",
            "landing-random-failed", "No safe random landing spot was found.",
            "landing-random-wait", "Searching for a safe landing spot."
    );

    /**
     * Prevents instantiation of the static palette.
     *
     * @throws UnsupportedOperationException always
     */
    private MessageColors() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Wraps a standard message template in one soft color tag selected by its key.
     * <p>
     * Every numeric placeholder such as {@code {0}} receives a nested accent color. The accent is
     * gold for a template with a non-gold outer color and sky blue for a gold template. A template
     * without placeholders keeps a single outer tag. The text itself is never changed, and a value
     * that already contains readable or native color markup is returned unchanged to avoid a second
     * wrapper. Tags are produced only here and in the generated configuration; chat rendering stays
     * with the shared chat parser.
     *
     * @param key  message key inside the {@code messages} section
     * @param text configured or default template text
     * @return text wrapped in the palette color with nested placeholder accents
     */
    static String style(String key, String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (isAlreadyStyled(text)) {
            return text;
        }
        String color = colorFor(key);
        String accent = WARNING.equals(color) ? HEADER : WARNING;
        return OPEN_TAG + color + ">" + accentPlaceholders(text, accent) + CLOSE_TAG;
    }

    /**
     * Checks whether a configured value is an earlier plain default of a changed Java message.
     *
     * @param key  message key inside the {@code messages} section
     * @param text value read from the configuration
     * @return {@code true} when the value is an exact older default that may be upgraded
     */
    static boolean isLegacyDefault(String key, String text) {
        return key != null && text != null && text.equals(LEGACY_DEFAULTS.get(key));
    }

    private static String colorFor(String key) {
        if (key == null) {
            return TEXT;
        }
        String normalized = key.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return TEXT;
        }

        String explicit = KEY_COLORS.get(normalized);
        if (explicit != null) {
            return explicit;
        }

        if (isHeaderKey(normalized)) {
            return HEADER;
        }
        if (containsAny(normalized, ERROR_MARKERS)) {
            return ERROR;
        }
        if (containsAny(normalized, SUCCESS_MARKERS) || endsWithAny(normalized, SUCCESS_SUFFIXES)) {
            return SUCCESS;
        }
        if (containsAny(normalized, WARNING_MARKERS)) {
            return WARNING;
        }
        return TEXT;
    }

    private static boolean isHeaderKey(String key) {
        return key.startsWith("landing-target-")
                || key.contains("-alert-")
                || key.endsWith("-header")
                || key.endsWith("-list")
                || key.endsWith("-notify");
    }

    private static String accentPlaceholders(String text, String accent) {
        return PLACEHOLDER.matcher(text).replaceAll(OPEN_TAG + accent + ">$0" + CLOSE_TAG);
    }

    private static boolean containsAny(String value, List<String> markers) {
        for (String marker : markers) {
            if (value.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static boolean endsWithAny(String key, List<String> suffixes) {
        for (String suffix : suffixes) {
            if (key.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAlreadyStyled(String text) {
        return containsAny(text.toLowerCase(Locale.ROOT), STYLE_MARKERS);
    }
}
