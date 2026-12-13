package io.github.brov3r.survivex.command;

import com.avrix.api.commands.CommandMetadata;
import com.avrix.api.commands.CommandScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.commands.CommandBase;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Reads and validates the raw {@code config.yml} section of a single command.
 * <p>
 * Missing settings are written into the supplied node tree; explicit user values are kept.
 * Invalid values are either rejected with a clear exception or degraded to a safe default,
 * so a malformed configuration can never widen command access.
 */
final class CommandSettings {

    /**
     * Root section that stores every generated command block.
     */
    static final String COMMANDS_NODE = "commands";

    /**
     * Prefix of a permission node used when the configured permission is malformed.
     * <p>
     * The resulting non-empty node lives outside the plugin namespace, so neither public access nor
     * a broad {@code survivex.*} grant can unlock the command; only an explicit global wildcard can.
     */
    static final String MALFORMED_PERMISSION_PREFIX = "<malformed-permission:";

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandSettings.class);
    private static final int MAX_TRIGGER_LENGTH = 32;

    // Cascade-chat commands: the client and server match these with startsWith, so any trigger with
    // such a prefix is intercepted before normal command dispatch.
    private static final List<String> RESERVED_PREFIXES = List.of("roll", "card", "list");

    // Client-side commands matched by exact name before the input is sent to the server.
    private static final Set<String> RESERVED_EXACT_TRIGGERS = Set.of("changepwd", "dragons", "dance", "log");

    // Safehouse keeps its own targeted mixin as a primary command and must not be reused as an alias.
    private static final String SAFEHOUSE_TRIGGER = "safehouse";

    // Only these Avrix commands intentionally replace a vanilla command of the same name.
    private static final Set<String> VANILLA_OVERRIDE_COMMANDS = Set.of("kick", "thunder");

    // Legacy alias of the heal command that now belongs to the separate cure command.
    private static final String LEGACY_CURE_OWNER = "heal";
    private static final String LEGACY_CURE_ALIAS = "cure";

    private final CommentedConfigurationNode node;
    private final String name;
    private final List<String> defaultAliases;
    private final String defaultUsage;
    private final String defaultPermission;
    private final int defaultCooldown;
    private final String defaultHelpText;

    /**
     * Creates settings bound to the {@code commands.<name>} block.
     *
     * @param root              raw root node of the plugin {@code config.yml}
     * @param name              normalized primary command name
     * @param aliases           comma-separated default aliases, or {@code null} for none
     * @param usage             default usage text, or {@code null} for an empty text
     * @param permission        default permission node, or {@code null} for public access
     * @param cooldownSeconds   default player cooldown in seconds, negative values are treated as zero
     * @throws NullPointerException     if {@code root} or {@code name} is null
     * @throws IllegalArgumentException if a default alias is not a valid trigger
     */
    CommandSettings(CommentedConfigurationNode root, String name, String aliases,
                    String usage, String permission, int cooldownSeconds) {
        this(Objects.requireNonNull(root, "Root node cannot be null")
                        .node(COMMANDS_NODE, Objects.requireNonNull(name, "Command name cannot be null")),
                name, parseAliases(aliases), usage, permission, cooldownSeconds, null);
    }

    /**
     * Creates settings for one existing command node without touching the shared command section.
     *
     * @param node            individual command definition node
     * @param name            normalized primary command name
     * @param usage           default usage text
     * @param permission      default permission node
     * @param cooldownSeconds default player cooldown in seconds
     * @return settings bound directly to the supplied definition node
     * @throws NullPointerException if {@code node} or {@code name} is null
     */
    static CommandSettings forNode(CommentedConfigurationNode node, String name, String usage,
                                   String permission, int cooldownSeconds) {
        return new CommandSettings(Objects.requireNonNull(node, "Command node cannot be null"), name, List.of(),
                usage, permission, cooldownSeconds, "");
    }

    private CommandSettings(CommentedConfigurationNode node, String name, List<String> defaultAliases,
                            String usage, String permission, int cooldownSeconds, String defaultHelpText) {
        this.node = Objects.requireNonNull(node, "Command node cannot be null");
        this.name = Objects.requireNonNull(name, "Command name cannot be null");
        this.defaultAliases = List.copyOf(defaultAliases);
        this.defaultUsage = usage != null ? usage.strip() : "";
        this.defaultPermission = permission != null ? permission : "";
        this.defaultCooldown = Math.max(0, cooldownSeconds);
        this.defaultHelpText = defaultHelpText;
    }

    /**
     * Writes every missing command setting into the node tree.
     * <p>
     * Existing values, including a disabled command, are preserved.
     */
    void ensureDefaults() {
        fill(node.node("enabled"), Boolean.TRUE);

        CommentedConfigurationNode aliasNode = node.node("aliases");
        if (aliasNode.virtual()) {
            aliasNode.raw(new ArrayList<>(defaultAliases));
        }
        migrateLegacyCureAlias(aliasNode);

        fill(node.node("usage"), defaultUsage);
        fill(node.node("help"), helpDefault());
        upgradeStaleBuiltInText();
        fill(node.node("permission"), defaultPermission);
        fill(node.node("cooldown-seconds"), defaultCooldown);
    }

    /**
     * Replaces untouched built-in help or usage text that still matches a value shipped by an older
     * version.
     * <p>
     * Only exact legacy strings of real built-in commands are upgraded. Manually edited values and
     * custom commands keep their text.
     */
    private void upgradeStaleBuiltInText() {
        if (defaultHelpText != null) {
            return;
        }
        upgrade(node.node("help"), helpDefault(), legacyHelp());
        upgrade(node.node("usage"), defaultUsage, legacyUsage());
    }

    /**
     * Returns the legacy default help text of this built-in command.
     *
     * @return exact text generated by an older version, or {@code null} when there is none
     */
    private String legacyHelp() {
        return switch (name) {
            case "tpr" -> "Teleports you to a random safe location in the world.";
            case "resetcooldowns" -> "Clears active command cooldowns for one player.";
            default -> null;
        };
    }

    /**
     * Returns the legacy default usage text of this built-in command.
     *
     * @return exact text generated by an older version, or {@code null} when there is none
     */
    private String legacyUsage() {
        return "resetcooldowns".equals(name)
                ? "/resetcooldowns <player> <all|command [subcommand]>"
                : null;
    }

    /**
     * Rewrites a configuration value only when it still equals the exact legacy default.
     *
     * @param target  configuration node holding the current value
     * @param current value that replaces the legacy text
     * @param legacy  legacy default text, or {@code null} when nothing should be upgraded
     */
    private static void upgrade(CommentedConfigurationNode target, String current, String legacy) {
        if (legacy != null && target.raw() instanceof String text && text.strip().equals(legacy)) {
            target.raw(current);
        }
    }

    /**
     * Removes the legacy {@code cure} alias of the heal command from an existing alias list.
     * <p>
     * Only string entries that normalize to {@code cure} after trimming, dropping a leading slash
     * and folding the case are removed. Every other entry is kept untouched, so malformed aliases
     * still fail validation instead of being silently ignored.
     *
     * @param aliasNode alias list node of the command being registered
     */
    private void migrateLegacyCureAlias(CommentedConfigurationNode aliasNode) {
        if (!LEGACY_CURE_OWNER.equals(name) || !(aliasNode.raw() instanceof List<?> values)) {
            return;
        }
        List<Object> retained = new ArrayList<>(values.size());
        boolean removed = false;
        for (Object value : values) {
            if (value instanceof String text && isLegacyCureAlias(text)) {
                removed = true;
            } else {
                retained.add(value);
            }
        }
        if (removed) {
            aliasNode.raw(retained);
            LOGGER.info("Removed legacy alias '{}' from command '{}'", LEGACY_CURE_ALIAS, name);
        }
    }

    private static boolean isLegacyCureAlias(String alias) {
        String value = alias.strip();
        if (value.startsWith("/")) {
            value = value.substring(1).stripLeading();
        }
        return LEGACY_CURE_ALIAS.equals(value.toLowerCase(Locale.ROOT));
    }

    /**
     * Returns whether the command is enabled in the configuration.
     * <p>
     * A non-boolean value disables the command, which keeps malformed configuration on the safe side.
     *
     * @return {@code true} only when the configured value is a boolean {@code true}
     */
    boolean enabled() {
        Object raw = node.node("enabled").raw();
        if (raw == null) {
            return true;
        }
        if (raw instanceof Boolean value) {
            return value;
        }
        LOGGER.warn("Invalid enabled value '{}' for command '{}'; command disabled",
                raw, name);
        return false;
    }

    /**
     * Returns the effective aliases from the configuration.
     *
     * @return immutable aliases without duplicates, without the primary name and without blank entries
     * @throws IllegalArgumentException if the aliases are not a string list or contain an invalid trigger
     */
    List<String> aliases() {
        Object raw = node.node("aliases").raw();
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> values)) {
            throw new IllegalArgumentException("Aliases of command '%s' must be a YAML list, but found %s"
                    .formatted(name, typeName(raw)));
        }

        Set<String> result = new LinkedHashSet<>();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException("Alias of command '%s' must be a string, but found %s"
                        .formatted(name, typeName(value)));
            }
            String alias = text.strip();
            if (alias.isEmpty()) {
                continue;
            }
            String normalized = normalizeAlias(alias, "Alias of command '" + name + "'");
            if (!normalized.equals(name)) {
                result.add(normalized);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Returns the effective usage text from the configuration.
     *
     * @return configured usage text or the default supplied to the constructor
     */
    String usage() {
        Object raw = node.node("usage").raw();
        if (raw == null) {
            return defaultUsage;
        }
        if (raw instanceof String text) {
            return text.strip();
        }
        LOGGER.warn("Invalid usage value '{}' for command '{}'; default usage used", raw, name);
        return defaultUsage;
    }

    /**
     * Returns the effective cooldown in seconds from the configuration.
     *
     * @return non-negative cooldown in seconds, or the default when the configured value is invalid
     */
    int cooldown() {
        Object raw = node.node("cooldown-seconds").raw();
        if (raw == null) {
            return defaultCooldown;
        }
        if (!(raw instanceof Number number)) {
            LOGGER.warn("Invalid cooldown-seconds value '{}' for command '{}'; default cooldown used", raw, name);
            return defaultCooldown;
        }
        double numeric = number.doubleValue();
        if (!Double.isFinite(numeric) || numeric != Math.floor(numeric)) {
            LOGGER.warn("Invalid cooldown-seconds value '{}' for command '{}'; default cooldown used", raw, name);
            return defaultCooldown;
        }
        long value = number.longValue();
        if (value < 0 || value > Integer.MAX_VALUE) {
            LOGGER.warn("Out of range cooldown-seconds value '{}' for command '{}'; default cooldown used", raw, name);
            return defaultCooldown;
        }
        return (int) value;
    }

    /**
     * Returns whether this command is allowed to replace a vanilla command.
     *
     * @return {@code true} only for the {@code kick} and {@code thunder} commands
     */
    boolean overridesVanilla() {
        return VANILLA_OVERRIDE_COMMANDS.contains(name);
    }

    /**
     * Returns the built-in one-sentence description shown by {@code /help <name>}.
     * <p>
     * Server owners can override the text in {@code commands.<name>.help}; an unknown command
     * keeps an empty description.
     *
     * @param name command name
     * @return English description, or an empty string for an unknown command
     */
    private static String defaultHelp(String name) {
        return switch (name) {
            case "tpr" -> "Teleports you to a safe outdoor spot in a random town.";
            case "unstuck" -> "Moves you to a nearby safe spot when you are stuck.";
            case "spawn" -> "Teleports you to the server spawn point.";
            case "setspawn" -> "Sets the server spawn point at your current position.";
            case "delspawn" -> "Removes the configured server spawn point.";
            case "back" -> "Teleports you back to your previous location.";
            case "home" -> "Teleports you to your saved home point, or to a named home when specified.";
            case "sethome" -> "Saves your current position as your home point, optionally under a name.";
            case "delhome" -> "Removes your saved home point, or one of your named homes.";
            case "homes" -> "Lists every home point you have saved.";
            case "tphere" -> "Teleports a player to your current position.";
            case "tpahere" -> "Requests a player to teleport to your current position.";
            case "shome" -> "Teleports you to your own safehouse.";
            case "warp" -> "Teleports you to a named warp or lists available warps.";
            case "setwarp" -> "Saves a named warp at your current position.";
            case "delwarp" -> "Removes a named warp.";
            case "warpinfo" -> "Shows the coordinates of a named warp.";
            case "tpoffline" -> "Teleports you to the last saved position of an offline player.";
            case "homeother" -> "Teleports you to a home saved by another account.";
            case "renamehome" -> "Renames one of your saved homes.";
            case "delhomeother" -> "Deletes a home saved by another account.";
            case "tpa" -> "Sends, accepts, denies or cancels a teleport request.";
            case "ban" -> "Permanently bans a player from the server.";
            case "tempban" -> "Temporarily bans a player for the given duration.";
            case "unban" -> "Lifts a temporary or permanent ban from a player.";
            case "kick" -> "Kicks a player from the server with an optional reason.";
            case "tempkick" -> "Temporarily bans a player and disconnects them immediately.";
            case "mute" -> "Mutes a player's voice chat, permanently or for a duration.";
            case "gag" -> "Blocks a player's text chat, permanently or for a duration.";
            case "unmute" -> "Lifts a player's voice chat mute.";
            case "ungag" -> "Lifts a player's text chat block.";
            case "warn" -> "Warns a player and records the warning.";
            case "unwarn" -> "Removes one recorded warning from a player.";
            case "warnings" -> "Lists the recorded warnings of a player.";
            case "mutelist" -> "Lists active voice restrictions by page.";
            case "gaglist" -> "Lists active text chat restrictions by page.";
            case "banlist" -> "Lists banned accounts in this world by page.";
            case "freeze" -> "Freezes a player in place or releases them.";
            case "setjail" -> "Sets the jail location at your current position.";
            case "jail" -> "Teleports a player to the jail location.";
            case "unjail" -> "Releases a player from jail.";
            case "kit" -> "Claim a kit with /kit starter or list available kits with /kits.";
            case "createkit" -> "Creates a kit from the items in your inventory.";
            case "delkit" -> "Disables a kit, including its config.yml entry.";
            case "resetkit" -> "Resets a kit's uses and cooldown for a player.";
            case "resetcooldowns" -> "Clears active command cooldowns and kit claim delays for one player.";
            case "item" -> "Gives a full item type to yourself or another player.";
            case "clearinventory" -> "Clears every top-level item from a player's inventory.";
            case "repair" -> "Repairs damaged items in your hand, all items, or a player's items.";
            case "feed" -> "Resets the hunger of yourself or another player.";
            case "heal" -> "Heals the wounds of yourself or another player.";
            case "infection" -> "Checks whether you or another player has the Knox infection.";
            case "cure" -> "Cures only the Knox infection of yourself or another player.";
            case "extinguish" -> "Puts out the fire on yourself or another player.";
            case "burn" -> "Sets a player on fire.";
            case "kill" -> "Kills a player.";
            case "suicide" -> "Ends the life of your own character.";
            case "broadcast" -> "Sends a server-wide announcement.";
            case "whois" -> "Shows role, ping and position details for a player.";
            case "getpos" -> "Shows coordinates for yourself or another player.";
            case "ping" -> "Shows connection latency for yourself or another player.";
            case "near" -> "Lists visible players within the given radius.";
            case "session" -> "Shows kills, deaths and time since the player connected.";
            case "staff" -> "Lists visible staff members who are online.";
            case "helpop" -> "Sends a help request to every online staff member.";
            case "vote" -> "Casts your yes or no vote in the active poll.";
            case "poll" -> "Shows, starts or cancels the server poll.";
            case "mail" -> "Sends, reads and deletes personal mail, including offline deliveries.";
            case "uptime" -> "Shows how long the server has been running.";
            case "performance" -> "Shows JVM memory and CPU usage.";
            case "countdown" -> "Starts, stops or reports a server countdown.";
            case "rules" -> "Displays the server rules message.";
            case "discord" -> "Displays the configured Discord invite.";
            case "report" -> "Submits a report about a player.";
            case "reports" -> "Lists, shows or closes player reports.";
            case "lastdeath" -> "Shows where you last died.";
            case "playtime" -> "Shows total playtime for yourself or another player.";
            case "seen" -> "Shows when a player was last online.";
            case "safehouse" -> "Shows your safehouse info or members.";
            case "weather" -> "Shows current weather or the forecast for today or tomorrow.";
            case "time" -> "Shows or sets the world clock.";
            case "thunder" -> "Triggers thunder at your position or a player's position.";
            case "vehicle" -> "Lists, inspects, spawns and manages loaded vehicles.";
            case "corpses" -> "Removes confirmed zombie corpses within a radius on your floor.";
            case "cleanitems" -> "Removes loose ground items within a radius on your floor.";
            case "chunkinfo" -> "Shows the coordinates and contents of your loaded chunk.";
            case "worldinfo" -> "Shows world age, time, utilities and current weather.";
            case "restart" -> "Schedules, cancels or reports a graceful server restart.";
            case "day" -> "Sets the world time to day when the server is empty.";
            case "night" -> "Sets the world time to night when the server is empty.";
            case "wipe" -> "Schedules or cancels a shutdown and full reset at the next boot.";
            case "wipeinfo" -> "Shows the wipe schedule and status.";
            case "sx" -> "Shows SurviveX info or commands, or reloads messages and commands.";
            case "backup" -> "Creates a backup of the world and player progress.";
            case "resetchunk" -> "Queues a map-only reset of one chunk or a rectangular group for the next start.";
            case "restorechunk" -> "Queues a map-only restore of one chunk or a rectangular group for the next start.";
            case "role" -> "Manages roles, inheritance and player assignments.";
            case "perm" -> "Lists, grants, revokes and checks personal permissions.";
            case "rank" -> "Shows the leaderboard ranks.";
            case "promo" -> "Redeems a promotional code for a reward.";
            case "createpromo" -> "Creates a promotional code for /promo.";
            case "daily" -> "Claims your daily reward and continues your streak.";
            case "delpromo" -> "Disables a promotional code while keeping its redemption history.";
            case "promoinfo" -> "Shows details and usage of a promotional code.";
            case "promos" -> "Lists all promotional codes.";
            case "promolog" -> "Shows the redemption history of a promotional code.";
            case "ref" -> "Shows your referral code, links an inviter or claims a reward.";
            case "refstats" -> "Shows server or player referral statistics.";
            case "pstats" -> "Shows kills, deaths and total playtime for a player.";
            case "top" -> "Lists the highest ranked players for a statistic.";
            default -> "";
        };
    }

    private String helpDefault() {
        return defaultHelpText != null ? defaultHelpText : defaultHelp(name);
    }

    /**
     * Rejects aliases of an overriding command that would replace another vanilla command.
     *
     * @param aliases effective aliases of this command
     * @throws IllegalArgumentException if an alias is a vanilla command and would be overridden
     */
    void validateVanillaAliases(List<String> aliases) {
        if (!overridesVanilla()) {
            return;
        }
        for (String alias : aliases) {
            if (isVanillaCommand(alias)) {
                throw new IllegalArgumentException("Alias '%s' of command '%s' conflicts with a vanilla command; "
                        .formatted(alias, name) + "choose another alias");
            }
        }
    }

    /**
     * Builds Avrix command metadata from the effective configuration.
     *
     * @return immutable metadata registered through {@code CommandManager}
     * @throws IllegalArgumentException if the configured aliases are malformed
     */
    CommandMetadata metadata() {
        return CommandMetadata.builder()
                .name(name)
                .aliases(aliases())
                .description(ChatOutput.metadata(node.node("help").getString(helpDefault()).strip()))
                .usage(ChatOutput.metadata(usage()))
                .permission(permissions())
                .scope(CommandScope.BOTH)
                .cooldown(cooldown())
                .cooldownUnit(TimeUnit.SECONDS)
                .overrideVanilla(overridesVanilla())
                .build();
    }

    /**
     * Checks that a command and its aliases do not reuse a trigger already owned by the same book.
     *
     * @param registered triggers already registered by the book
     * @param name       primary command name
     * @param aliases    aliases of the command
     * @throws IllegalArgumentException if the name or an alias is already registered
     */
    static void validateUniqueTriggers(Collection<String> registered, String name, List<String> aliases) {
        if (registered.contains(name)) {
            throw new IllegalArgumentException("Command '%s' is already registered in this command book"
                    .formatted(name));
        }
        for (String alias : aliases) {
            if (registered.contains(alias)) {
                throw new IllegalArgumentException("Alias '%s' of command '%s' is already registered in this "
                        .formatted(alias, name) + "command book");
            }
        }
    }

    /**
     * Parses a comma-separated alias list and validates every non-blank entry.
     *
     * @param aliases comma-separated aliases, or {@code null} for none
     * @return immutable normalized aliases without duplicates
     * @throws IllegalArgumentException if an alias is not a valid alias trigger
     */
    static List<String> parseAliases(String aliases) {
        if (aliases == null || aliases.isBlank()) {
            return List.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String part : aliases.split(",")) {
            String alias = part.strip();
            if (!alias.isEmpty()) {
                result.add(normalizeAlias(alias, "Command alias"));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Normalizes an alias and rejects names reserved for primary commands.
     *
     * @param raw   raw alias text, optionally prefixed with {@code /}
     * @param label human-readable name of the value used in error messages
     * @return lowercase alias without a leading slash
     * @throws IllegalArgumentException if the alias is invalid, contains parser-breaking characters,
     *                                  or is reserved for a primary command
     */
    static String normalizeAlias(String raw, String label) {
        String value = normalizeTrigger(raw, label);
        if (value.indexOf('"') >= 0 || value.indexOf('\\') >= 0) {
            throw new IllegalArgumentException(label + " '" + value
                    + "' cannot contain double quotes or backslashes");
        }
        if (SAFEHOUSE_TRIGGER.equals(value)) {
            throw new IllegalArgumentException(label + " '" + value
                    + "' is reserved for the primary safehouse command");
        }
        return value;
    }

    /**
     * Normalizes a trigger and validates it against the command trigger rules.
     *
     * @param raw   raw trigger text, optionally prefixed with {@code /}
     * @param label human-readable name of the value used in error messages
     * @return lowercase trigger without a leading slash
     * @throws IllegalArgumentException if the trigger is blank, too long, reserved or contains invalid characters
     */
    static String normalizeTrigger(String raw, String label) {
        String value = raw == null ? "" : raw.strip();
        if (value.startsWith("/")) {
            value = value.substring(1).stripLeading();
        }
        value = value.toLowerCase(Locale.ROOT);
        validateTrigger(value, label);
        return value;
    }

    /**
     * Validates an already normalized command trigger.
     *
     * @param trigger normalized trigger
     * @param label   human-readable name of the value used in error messages
     * @throws IllegalArgumentException if the trigger is blank, too long, reserved or contains invalid characters
     */
    static void validateTrigger(String trigger, String label) {
        if (trigger.isEmpty()) {
            throw new IllegalArgumentException(label + " cannot be blank");
        }
        if (trigger.length() > MAX_TRIGGER_LENGTH) {
            throw new IllegalArgumentException(label + " cannot be longer than " + MAX_TRIGGER_LENGTH + " characters");
        }
        if (containsWhitespace(trigger)) {
            throw new IllegalArgumentException(label + " cannot contain whitespace: '" + trigger + "'");
        }
        if (trigger.indexOf('/') >= 0) {
            throw new IllegalArgumentException(label + " cannot contain a slash: '" + trigger + "'");
        }
        for (String prefix : RESERVED_PREFIXES) {
            if (trigger.startsWith(prefix)) {
                throw new IllegalArgumentException(label + " '" + trigger
                        + "' conflicts with the vanilla '" + prefix + "' chat command");
            }
        }
        if (RESERVED_EXACT_TRIGGERS.contains(trigger)) {
            throw new IllegalArgumentException(label + " '" + trigger
                    + "' is reserved by a vanilla client command");
        }
    }

    private List<String> permissions() {
        Object raw = node.node("permission").raw();
        if (raw == null) {
            return permissionList(defaultPermission);
        }
        if (!(raw instanceof String text)) {
            LOGGER.warn("Invalid permission value '{}' for command '{}'; command stays restricted", raw, name);
            return List.of(MALFORMED_PERMISSION_PREFIX + name);
        }
        // Only an exactly empty string is public; whitespace-only text must stay restricted.
        if (text.isEmpty()) {
            return List.of();
        }
        String value = text.strip();
        if (value.isEmpty() || containsWhitespace(value)) {
            LOGGER.warn("Malformed permission '{}' for command '{}'; command stays restricted", text, name);
            return List.of(MALFORMED_PERMISSION_PREFIX + name);
        }
        return List.of(value);
    }

    private List<String> permissionList(String permission) {
        if (permission.isEmpty()) {
            return List.of();
        }
        String value = permission.strip();
        if (value.isEmpty() || containsWhitespace(value)) {
            LOGGER.warn("Malformed default permission '{}' for command '{}'; command stays restricted",
                    permission, name);
            return List.of(MALFORMED_PERMISSION_PREFIX + name);
        }
        return List.of(value);
    }

    private static void fill(CommentedConfigurationNode target, Object value) {
        if (target.virtual()) {
            target.raw(value);
        }
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    static boolean isVanillaCommand(String trigger) {
        try {
            return CommandBase.findCommandCls(trigger) != null;
        } catch (RuntimeException | LinkageError ex) {
            // A failed lookup must not allow an alias that could override a vanilla command.
            LOGGER.error("Failed to check vanilla command conflict for '/{}'; alias rejected", trigger, ex);
            return true;
        }
    }

    private static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
