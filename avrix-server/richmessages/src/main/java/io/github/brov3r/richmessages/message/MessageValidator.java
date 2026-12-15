package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.AdvertisementSettings;
import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.GeneralSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.TextChunker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates and normalizes a loaded configuration snapshot without touching the files on disk.
 */
final class MessageValidator {
    private static final Logger LOGGER = LoggerFactory.getLogger(MessageValidator.class);
    private static final String FALLBACK_DISTANCE_FORMAT = "%.1f";
    private static final int MAX_DISTANCE_WIDTH = 128;
    private static final int MAX_DISTANCE_PRECISION = 32;
    private static final Pattern PLACEHOLDER = Pattern.compile("<([A-Za-z0-9_]+)>");
    private static final Pattern DISTANCE_CONVERSION = Pattern.compile(
            "%(?:1\\$)?[-+ 0,#(]*([0-9]{0,3})(?:\\.([0-9]{1,3}))?[feEgG]");
    private static final List<String> DEATH_CAUSES = List.of(
            "pvp", "zombie", "fire", "fall", "environment");
    private static final Set<String> BASE_PLACEHOLDERS = Set.of(
            "PLAYER", "ROLE", "PING", "STEAMID",
            "SERVERNAME", "ONLINE", "MAXPLAYERS", "DATE", "TIME"
    );
    private static final Set<String> ADVERTISEMENT_PLACEHOLDERS = Set.of(
            "SERVERNAME", "ONLINE", "MAXPLAYERS", "DATE", "TIME"
    );
    private static final Set<String> DEATH_PLACEHOLDERS = Set.of(
            "PLAYER", "ROLE", "PING", "STEAMID",
            "SERVERNAME", "ONLINE", "MAXPLAYERS", "DATE", "TIME",
            "VICTIM", "ATTACKER", "KILLER", "WEAPON", "DISTANCE", "CAUSE",
            "VICTIM_ROLE", "VICTIM_PING", "VICTIM_STEAMID",
            "ATTACKER_ROLE", "ATTACKER_PING", "ATTACKER_STEAMID"
    );
    private static final Set<String> NATIVE_TAGS = Set.of(
            "COLOR", "RED", "ORANGE", "GREEN", "GOOD", "BAD",
            "LINE", "NEWLINE", "NL", "BR", "PARAGRAPH", "P", "SPACE",
            "SIZE", "FONT", "H1", "H2", "TEXT", "CENTER", "CENTRE", "LEFT", "RIGHT",
            "ALIGN", "INDENT", "X", "SETX", "IMAGE", "IMG", "IMAGECENTRE", "IMGCENTRE",
            "VIDEOCENTRE", "JOYPAD", "PAD", "KEY", "KEYBIND",
            "RGB", "PUSHRGB", "POPRGB", "GHC", "BHC"
    );

    private MessageValidator() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Validates and normalizes a configuration snapshot.
     * <p>
     * Blank message templates are removed, every section and override is checked for placeholder
     * and byte-length problems, and the distance format is normalized. Unrelated fields, roles,
     * and player lists are preserved.
     *
     * @param config loaded configuration, or {@code null}
     * @return normalized configuration snapshot, or {@code null} when the input is {@code null}
     */
    static RichMessagesConfig validate(RichMessagesConfig config) {
        if (config == null) {
            return null;
        }

        GeneralSettings general = config.general();
        RichMessagesConfig normalized = new RichMessagesConfig(
                new GeneralSettings(
                        general.colorsEnabled(),
                        general.defaultColor(),
                        general.bareHands(),
                        general.unknownAttacker(),
                        general.zombieAttacker(),
                        general.environmentAttacker(),
                        normalizeDistanceFormat(general.distanceFormat())
                ),
                normalizeSection("join", config.join()),
                normalizeSection("leave", config.leave()),
                normalizeDeath(config.death()),
                normalizeSection("kill", config.kill()),
                normalizeMotd(config.motd()),
                normalizeAdvertisements(config.advertisements()),
                normalizeSection("kick", config.kick()),
                normalizeSection("ban", config.ban())
        );

        warnMotdOverrideOnly(normalized.motd());
        warnDeathCoverage(normalized.death());
        return normalized;
    }

    /**
     * Validates a distance format used for the {@code <DISTANCE>} placeholder.
     * <p>
     * The format may contain literals, escaped percents, and exactly one floating-point
     * conversion with an optional argument index, flags, width, and precision. Invalid,
     * oversized, repeated, or line-breaking formats fall back to {@code %.1f} with a warning.
     *
     * @param format configured format, or {@code null}
     * @return the original format when it is valid, or {@code %.1f} otherwise
     */
    static String normalizeDistanceFormat(String format) {
        if (format == null || format.isBlank()) {
            return FALLBACK_DISTANCE_FORMAT;
        }
        String problem = distanceFormatProblem(format);
        if (problem == null) {
            try {
                String formatted = String.format(Locale.ROOT, format, 1.0f);
                if (formatted.indexOf('\n') < 0 && formatted.indexOf('\r') < 0) {
                    return format;
                }
                problem = "line breaks are not allowed";
            } catch (IllegalFormatException exception) {
                LOGGER.warn("Invalid distanceFormat '{}'; using {}", format, FALLBACK_DISTANCE_FORMAT, exception);
                return FALLBACK_DISTANCE_FORMAT;
            }
        }
        LOGGER.warn("Invalid distanceFormat '{}': {}; using {}", format, problem, FALLBACK_DISTANCE_FORMAT);
        return FALLBACK_DISTANCE_FORMAT;
    }

    /**
     * Collects validation warnings for one message template.
     *
     * @param section section key used to resolve the documented placeholders
     * @param path    1-based YAML path of the template
     * @param text    template text to inspect
     * @return human-readable warnings including the supplied path; empty when the template is valid
     */
    static List<String> templateWarnings(String section, String path, String text) {
        List<String> warnings = new ArrayList<>();
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > TextChunker.MAX_MESSAGE_BYTES) {
            warnings.add("Message at '" + path + "' is " + bytes
                    + " bytes and will be split into multiple chat lines");
        }

        Set<String> allowed = placeholdersFor(section);
        Set<String> reported = new HashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            String name = matcher.group(1).toUpperCase(Locale.ROOT);
            if (NATIVE_TAGS.contains(name) || !reported.add(name) || allowed.contains(name)) {
                continue;
            }
            if (DEATH_PLACEHOLDERS.contains(name)) {
                warnings.add("Placeholder <" + name + "> is not available at '" + path + "'");
            } else {
                warnings.add("Unknown placeholder <" + name + "> at '" + path + "'");
            }
        }
        return List.copyOf(warnings);
    }

    private static MessageSection normalizeSection(String section, MessageSection value) {
        return new MessageSection(
                value.enabled(),
                normalizeTemplates(value.messages(), section + ".messages", section),
                normalizeOverrides(value.overrides(), section + ".overrides", section)
        );
    }

    private static MotdSettings normalizeMotd(MotdSettings motd) {
        return new MotdSettings(
                motd.enabled(),
                motd.disableVanilla(),
                motd.sendAll(),
                normalizeTemplates(motd.messages(), "motd.messages", "motd"),
                normalizeOverrides(motd.overrides(), "motd.overrides", "motd")
        );
    }

    private static AdvertisementSettings normalizeAdvertisements(AdvertisementSettings advertisements) {
        return new AdvertisementSettings(
                advertisements.enabled(),
                advertisements.intervalSeconds(),
                advertisements.initialDelaySeconds(),
                advertisements.order(),
                normalizeTemplates(
                        advertisements.messages(),
                        "advertisements.messages",
                        "advertisements"
                )
        );
    }

    private static DeathSettings normalizeDeath(DeathSettings death) {
        List<DeathOverride> overrides = new ArrayList<>(death.overrides().size());
        for (int index = 0; index < death.overrides().size(); index++) {
            DeathOverride override = death.overrides().get(index);
            String path = "death.overrides[" + (index + 1) + "]";
            if (!hasSelector(override)) {
                LOGGER.warn("Removing override without roles or players at '{}'", path);
                continue;
            }
            overrides.add(new DeathOverride(
                    override.roles(),
                    override.players(),
                    normalizeTemplates(override.pvp(), path + ".pvp", "death"),
                    normalizeTemplates(override.zombie(), path + ".zombie", "death"),
                    normalizeTemplates(override.environment(), path + ".environment", "death"),
                    normalizeTemplates(override.fallback(), path + ".fallback", "death"),
                    normalizeTemplates(override.fire(), path + ".fire", "death"),
                    normalizeTemplates(override.fall(), path + ".fall", "death")
            ));
        }

        return new DeathSettings(
                death.enabled(),
                death.skipWhenKill(),
                normalizeTemplates(death.pvp(), "death.pvp", "death"),
                normalizeTemplates(death.zombie(), "death.zombie", "death"),
                normalizeTemplates(death.environment(), "death.environment", "death"),
                normalizeTemplates(death.fallback(), "death.fallback", "death"),
                List.copyOf(overrides),
                normalizeTemplates(death.fire(), "death.fire", "death"),
                normalizeTemplates(death.fall(), "death.fall", "death")
        );
    }

    private static List<MessageOverride> normalizeOverrides(
            List<MessageOverride> overrides,
            String path,
            String section
    ) {
        List<MessageOverride> normalized = new ArrayList<>(overrides.size());
        for (int index = 0; index < overrides.size(); index++) {
            MessageOverride override = overrides.get(index);
            String overridePath = path + "[" + (index + 1) + "]";
            if (!hasSelector(override)) {
                LOGGER.warn("Removing override without roles or players at '{}'", overridePath);
                continue;
            }
            normalized.add(new MessageOverride(
                    override.roles(),
                    override.players(),
                    normalizeTemplates(override.messages(), overridePath + ".messages", section)
            ));
        }
        return List.copyOf(normalized);
    }

    private static List<MessageTemplate> normalizeTemplates(
            List<MessageTemplate> templates,
            String path,
            String section
    ) {
        List<MessageTemplate> normalized = new ArrayList<>(templates.size());
        for (int index = 0; index < templates.size(); index++) {
            MessageTemplate template = templates.get(index);
            String templatePath = path + "[" + (index + 1) + "].text";
            if (template == null || template.text().isBlank()) {
                LOGGER.warn("Removing blank message at '{}'", templatePath);
                continue;
            }
            for (String warning : templateWarnings(section, templatePath, template.text())) {
                LOGGER.warn("{}", warning);
            }
            normalized.add(template);
        }
        return List.copyOf(normalized);
    }

    private static Set<String> placeholdersFor(String section) {
        return switch (section) {
            case "kill", "death" -> DEATH_PLACEHOLDERS;
            case "advertisements" -> ADVERTISEMENT_PLACEHOLDERS;
            default -> BASE_PLACEHOLDERS;
        };
    }

    private static void warnMotdOverrideOnly(MotdSettings motd) {
        if (!motd.enabled() || !motd.disableVanilla() || !motd.messages().isEmpty()) {
            return;
        }
        for (MessageOverride override : motd.overrides()) {
            if (hasSelector(override) && !override.messages().isEmpty()) {
                LOGGER.warn("MOTD has only override messages while disableVanilla is enabled; players without "
                        + "a matching override receive no MOTD and the vanilla welcome stays disabled");
                return;
            }
        }
    }

    /**
     * Lists enabled death causes that have neither section messages nor an applicable fallback.
     *
     * @param death death settings to inspect
     * @return causes without a message for players who have no matching override;
     *         empty when death messages are disabled or absent
     */
    static List<String> uncoveredCauses(DeathSettings death) {
        if (!death.enabled() || !hasDeathMessages(death)) {
            return List.of();
        }
        List<String> uncovered = new ArrayList<>();
        for (String cause : DEATH_CAUSES) {
            if (MessageOverrideResolver.resolveDeath(death, cause, null).isEmpty()) {
                uncovered.add(cause);
            }
        }
        return List.copyOf(uncovered);
    }

    private static void warnDeathCoverage(DeathSettings death) {
        for (String cause : uncoveredCauses(death)) {
            LOGGER.warn("Death cause '{}' has no message and fallback is empty; the vanilla death announcement "
                    + "is suppressed and players without a matching override receive no death message", cause);
        }
    }

    private static boolean hasDeathMessages(DeathSettings death) {
        if (!death.pvp().isEmpty() || !death.zombie().isEmpty() || !death.fire().isEmpty()
                || !death.fall().isEmpty() || !death.environment().isEmpty()
                || !death.fallback().isEmpty()) {
            return true;
        }
        for (DeathOverride override : death.overrides()) {
            if (hasSelector(override)
                    && (!override.pvp().isEmpty() || !override.zombie().isEmpty() || !override.fire().isEmpty()
                    || !override.fall().isEmpty() || !override.environment().isEmpty()
                    || !override.fallback().isEmpty())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSelector(MessageOverride override) {
        return hasNonBlank(override.roles()) || hasNonBlank(override.players());
    }

    private static boolean hasSelector(DeathOverride override) {
        return hasNonBlank(override.roles()) || hasNonBlank(override.players());
    }

    private static boolean hasNonBlank(List<String> values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static String distanceFormatProblem(String format) {
        if (format.indexOf('\n') >= 0 || format.indexOf('\r') >= 0) {
            return "line breaks are not allowed";
        }

        Matcher matcher = DISTANCE_CONVERSION.matcher(format);
        int conversions = 0;
        int offset = 0;
        while (offset < format.length()) {
            int percent = format.indexOf('%', offset);
            if (percent < 0) {
                break;
            }
            if (percent + 1 < format.length() && format.charAt(percent + 1) == '%') {
                offset = percent + 2;
                continue;
            }
            matcher.region(percent, format.length());
            if (!matcher.lookingAt()) {
                return "expected one floating-point conversion";
            }
            if (!matcher.group(1).isEmpty()
                    && Integer.parseInt(matcher.group(1)) > MAX_DISTANCE_WIDTH) {
                return "width must not exceed " + MAX_DISTANCE_WIDTH;
            }
            String precision = matcher.group(2);
            if (precision != null && Integer.parseInt(precision) > MAX_DISTANCE_PRECISION) {
                return "precision must not exceed " + MAX_DISTANCE_PRECISION;
            }
            conversions++;
            if (conversions > 1) {
                return "exactly one floating-point conversion is required";
            }
            offset = matcher.end();
        }
        return conversions == 1 ? null : "exactly one floating-point conversion is required";
    }
}
