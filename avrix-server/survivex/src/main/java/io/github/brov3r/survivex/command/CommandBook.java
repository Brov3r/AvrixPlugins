package io.github.brov3r.survivex.command;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandMetadata;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import com.avrix.api.permissions.PermissionsManager;
import io.github.brov3r.survivex.kit.KitCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.core.raknet.UdpConnection;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Shared command registry and message catalog for a single plugin entrypoint.
 * <p>
 * Every command group registers its commands through one book so trigger collisions are detected
 * before Avrix registration. Missing settings are written into the raw configuration tree; the caller
 * persists that tree after all groups have been added. The book keeps the original command
 * declarations, so the {@code /sx reload} action can apply a validated configuration without
 * recreating handlers or services that own pending tasks.
 */
public final class CommandBook {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandBook.class);
    private static final String MESSAGES_NODE = "messages";
    private static final String CUSTOM_COMMANDS_NODE = "custom-commands";
    private static final String MESSAGE_COLOR_VERSION_NODE = "message-color-version";
    private static final int MESSAGE_COLOR_VERSION = 1;
    private static final Map<String, String> DEFAULT_MESSAGES = Map.of(
            "player-only", "This command can only be used by a player.",
            "not-found", "Player '{0}' was not found.",
            "denied", "You do not have permission to use this command.",
            "failed", "The command failed. Check the server log for details.",
            "success", "Command executed successfully.",
            "unknown", "Unknown command '{0}'."
    );
    private static final Map<String, String> MANAGEMENT_MESSAGES = Map.ofEntries(
            Map.entry("sx-usage", "Usage: {0}"),
            Map.entry("sx-unknown", "Unknown subcommand '{0}'. Usage: {1}"),
            Map.entry("sx-info", "SurviveX: {0} built-in command(s) enabled, {1} disabled, "
                    + "{2} custom command(s) registered."),
            Map.entry("sx-commands-header", "Registered SurviveX commands ({0}):"),
            Map.entry("sx-command", "{0} - aliases: {1}"),
            Map.entry("sx-command-no-aliases", "{0}"),
            Map.entry("sx-reload-success", "Configuration reloaded: {0} updated, {1} added, "
                    + "{2} removed, {3} unchanged, {4} skipped."),
            Map.entry("sx-reload-note", "Only messages, commands and custom-commands can be reloaded; "
                    + "other sections require a server restart."),
            Map.entry("sx-reload-failed", "Reload failed, the previous configuration is still active: {0}"),
            Map.entry("sx-reload-incomplete", "Reload failed and the previous command set could not be "
                    + "fully restored: {0}"),
            Map.entry("resetcooldowns-usage", "Usage: {0}"),
            Map.entry("resetcooldowns-all", "Reset {0} active cooldown timer(s) for {1}."),
            Map.entry("resetcooldowns-path", "Reset the active cooldown timer for {0} of {1}."),
            Map.entry("resetcooldowns-all-none", "No active cooldown timers were found for {0}."),
            Map.entry("resetcooldowns-path-none", "No active cooldown timer was found for {0} of {1}.")
    );

    private final Object owner;
    private final Map<String, Declaration> declarations = new LinkedHashMap<>();
    private final Map<String, RegisteredCommand> registered = new LinkedHashMap<>();
    private final Map<String, String> messageDefaults = new LinkedHashMap<>();
    private final Map<String, String> usages = new LinkedHashMap<>();
    private final Set<String> triggers = new LinkedHashSet<>();
    private final Object lock = new Object();
    private final CommentedConfigurationNode root;
    // Decided once so message maps registered later in the same startup still migrate old defaults.
    private final boolean legacyMessageColors;
    private Path configFile;

    /**
     * Creates a command book backed by the raw plugin configuration.
     *
     * @param owner owner token passed to Avrix for bulk unregistration, may be {@code null}
     * @param root  raw root node of the plugin {@code config.yml}
     * @throws NullPointerException if {@code root} is null
     */
    public CommandBook(Object owner, CommentedConfigurationNode root) {
        this.owner = owner;
        this.root = Objects.requireNonNull(root, "Root node cannot be null");
        this.legacyMessageColors = this.root.node(MESSAGE_COLOR_VERSION_NODE).virtual();
        ShortAliases.migrate(this.root);
        messages(DEFAULT_MESSAGES);
        if (legacyMessageColors) {
            this.root.node(MESSAGE_COLOR_VERSION_NODE).raw(MESSAGE_COLOR_VERSION);
        }
    }

    /**
     * Returns the owner token used for Avrix command registration.
     *
     * @return owner token, or {@code null} for unowned commands
     */
    public Object owner() {
        return owner;
    }

    /**
     * Returns the raw configuration root used by this book.
     * <p>
     * A successful reload updates the messages, commands and custom-commands sections of this same
     * node in place, so other sections and existing node handles stay untouched.
     *
     * @return configuration node passed to the constructor
     */
    public CommentedConfigurationNode root() {
        return root;
    }

    /**
     * Writes message defaults that are not present in the configuration yet.
     * <p>
     * Existing user values are preserved except for the one-time upgrade described below. On the first
     * start of this configuration version, an existing value that exactly matches a plain Java default
     * is upgraded to its styled form. The stored default is already styled, so a later reload only
     * fills genuinely missing keys and never wraps a value twice.
     *
     * @param defaults message key to default text mapping
     * @throws NullPointerException if {@code defaults} is null
     */
    public void messages(Map<String, String> defaults) {
        Objects.requireNonNull(defaults, "Message defaults cannot be null");
        synchronized (lock) {
            defaults.forEach((key, value) -> {
                if (key == null || key.isBlank() || value == null) {
                    return;
                }
                String styled = MessageColors.style(key, value);
                if (legacyMessageColors) {
                    upgradeLegacyMessage(key, value, styled);
                }
                CommentedConfigurationNode node = root.node(MESSAGES_NODE, key);
                if (node.virtual()) {
                    node.raw(styled);
                }
                messageDefaults.putIfAbsent(key, styled);
            });
        }
    }

    private void upgradeLegacyMessage(String key, String plain, String styled) {
        CommentedConfigurationNode node = root.node(MESSAGES_NODE, key);
        if (node.virtual()) {
            return;
        }
        Object raw = node.raw();
        if (raw instanceof String text
                && (plain.equals(text) || MessageColors.isLegacyDefault(key, text))) {
            node.raw(styled);
        }
    }

    private static void fillMessages(CommentedConfigurationNode target, Map<String, String> defaults) {
        defaults.forEach((key, value) -> {
            if (key == null || key.isBlank() || value == null) {
                return;
            }
            CommentedConfigurationNode node = target.node(MESSAGES_NODE, key);
            if (node.virtual()) {
                node.raw(value);
            }
        });
    }

    /**
     * Registers the {@code /sx} and {@code /resetcooldowns} management commands and remembers the
     * configuration file for reloads.
     * <p>
     * The {@code /sx} command exposes {@code info}, {@code commands} and {@code reload}. It is
     * registered with the {@code survivex.sx} permission; the {@code reload} action additionally
     * requires {@code survivex.sx.reload}. A reload applies only the {@code messages},
     * {@code commands} and {@code custom-commands} sections and leaves every other section for the
     * next server restart.
     * <p>
     * This method also registers {@code /resetcooldowns <player> <all|kit [id]|command [subcommand]>}
     * with the {@code survivex.resetcooldowns} permission. The {@code all} form clears every active
     * Avrix command cooldown and every active kit claim delay of the specified player only. The
     * {@code kit} form, its configured aliases and {@code kit <id>} clear kit claim delays without
     * changing kit usage counts or limits.
     *
     * @param config live plugin configuration backed by the same {@code config.yml} file
     * @throws NullPointerException     if {@code config} is null
     * @throws IllegalArgumentException if a management command name is already registered
     */
    public void registerManagement(Config<CommentedConfigurationNode> config) {
        Objects.requireNonNull(config, "Configuration cannot be null");
        synchronized (lock) {
            configFile = config.getFile();
            messages(MANAGEMENT_MESSAGES);
            add("sx", "survivex", "/sx [info|commands|reload]", "survivex.sx", 0, this::executeManagement);
            add("resetcooldowns", "resetcooldown,rcd",
                    "/resetcooldowns <player> <all|kit [id]|command [subcommand]>",
                    "survivex.resetcooldowns", 0, this::executeResetCooldowns);
        }
    }

    /**
     * Resolves a configured message and substitutes positional placeholders.
     * <p>
     * Placeholders are {@code {0}}, {@code {1}} and so on. Trusted template text keeps its
     * readable markup; literal {@code \n} sequences become real line breaks. Replacement is a
     * single literal pass outside tag parameters, so untrusted values cannot add markup, line
     * breaks or placeholder-like text inside another tag. Values returned by {@link #fragment(String)}
     * and {@link #syntax(String)} are inserted as trusted markup.
     *
     * @param key    message key inside the {@code messages} section
     * @param values positional values referenced by the placeholders
     * @return formatted message, or the key itself when no message is configured
     * @throws NullPointerException if {@code key} is null
     */
    public String text(String key, Object... values) {
        Objects.requireNonNull(key, "Message key cannot be null");
        String template;
        synchronized (lock) {
            Object raw = root.node(MESSAGES_NODE, key).raw();
            template = raw instanceof String value && !value.isBlank() ? value : key;
        }
        return interpolate(template.replace("\\n", "\n"), values);
    }

    /**
     * Wraps a configured message as trusted markup for use inside another message.
     * <p>
     * The returned object is recognized by {@code text(...)} and inserted without escaping, so
     * readable tags survive interpolation and are parsed once at the chat boundary.
     *
     * @param key message key inside the {@code messages} section
     * @return trusted fragment wrapper
     * @throws NullPointerException if {@code key} is null
     */
    public Object fragment(String key) {
        Objects.requireNonNull(key, "Message key cannot be null");
        return new Trusted(text(key));
    }

    /**
     * Wraps a configured message with substituted values as trusted markup for use inside another
     * message.
     * <p>
     * Markup of the template is kept readable, while the substituted values are escaped exactly as
     * in {@link #text(String, Object...)}. The returned object is recognized by {@code text(...)}
     * and inserted without escaping, so the readable tags survive interpolation and are parsed
     * once at the chat boundary.
     *
     * @param key    message key inside the {@code messages} section
     * @param values positional values referenced by the placeholders, always escaped
     * @return trusted fragment wrapper
     * @throws NullPointerException if {@code key} is null
     */
    public Object fragment(String key, Object... values) {
        Objects.requireNonNull(key, "Message key cannot be null");
        return new Trusted(text(key, values));
    }

    /**
     * Wraps the usage text of a registered command as trusted markup for use inside a message.
     *
     * @param name command name or alias
     * @return trusted usage wrapper
     */
    public Object syntax(String name) {
        return new Trusted(usage(name));
    }

    /**
     * Returns the usage text registered for a command.
     *
     * @param name command name or alias
     * @return registered usage text, or the localized unknown-command message
     */
    public String usage(String name) {
        String key = name == null ? "" : name.strip();
        if (key.startsWith("/")) {
            key = key.substring(1).stripLeading();
        }
        key = key.toLowerCase(Locale.ROOT);
        synchronized (lock) {
            String usage = usages.get(key);
            if (usage != null) {
                return usage;
            }
        }
        return text("unknown", key);
    }

    /**
     * Registers a command with its generated and configured settings.
     * <p>
     * A missing {@code commands.<name>} block is generated first. The command is skipped when it is
     * disabled. Trigger collisions inside this book are rejected with a clear exception; vanilla and
     * external collisions are handled by Avrix.
     *
     * @param name            primary command name
     * @param aliases         comma-separated default aliases, or {@code null} for none
     * @param usage           default usage text, or {@code null} for an empty text
     * @param permission      default permission node; empty or {@code null} means public access
     * @param cooldownSeconds default player cooldown in seconds, must not be negative
     * @param handler         command implementation
     * @throws NullPointerException     if {@code handler} is null
     * @throws IllegalArgumentException if the name or an alias is invalid, a trigger is already used by
     *                                  this book, the cooldown is negative, or an alias would override
     *                                  another vanilla command
     */
    public void add(String name, String aliases, String usage, String permission,
                    int cooldownSeconds, Command handler) {
        Objects.requireNonNull(handler, "Command handler cannot be null");
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("Cooldown cannot be negative: " + cooldownSeconds);
        }

        String primary = CommandSettings.normalizeTrigger(name, "Command name");
        Declaration declaration = new Declaration(primary, aliases, usage, permission, cooldownSeconds, handler);
        synchronized (lock) {
            if (declarations.containsKey(primary)) {
                throw new IllegalArgumentException("Command '%s' is already registered in this command book"
                        .formatted(primary));
            }
            declarations.put(primary, declaration);
            try {
                register(primary, settingsFor(root, declaration), handler);
            } catch (RuntimeException ex) {
                declarations.remove(primary);
                throw ex;
            }
        }
    }

    private static CommandSettings settingsFor(CommentedConfigurationNode target, Declaration declaration) {
        return new CommandSettings(target, declaration.name(), declaration.aliases(), declaration.usage(),
                declaration.permission(), declaration.cooldown());
    }

    /**
     * Registers one configured command through the shared command path.
     *
     * @param primary  normalized primary command name
     * @param settings settings bound to the command definition node
     * @param handler  command implementation
     */
    private void register(String primary, CommandSettings settings, Command handler) {
        register(primary, settings, handler, false, null);
    }

    private void register(String primary, CommandSettings settings, Command handler, boolean custom, String text) {
        synchronized (lock) {
            settings.ensureDefaults();
            if (!settings.enabled()) {
                LOGGER.info("Command '{}' is disabled in the configuration; registration skipped", primary);
                return;
            }

            List<String> effectiveAliases = settings.aliases();
            CommandSettings.validateUniqueTriggers(triggers, primary, effectiveAliases);
            settings.validateVanillaAliases(effectiveAliases);

            CommandMetadata metadata = settings.metadata();
            String configuredUsage = normalizeUsage(settings.usage());
            Command guarded = guard(primary, configuredUsage, handler);
            CommandManager.register(owner, guarded, metadata);

            Map<String, Command> installed = CommandManager.getCommands();
            if (installed.get(primary) != guarded) {
                LOGGER.warn("Command '{}' was not installed by Avrix due to a vanilla or external conflict; "
                        + "registration skipped", primary);
                return;
            }

            Set<String> installedAliases = new LinkedHashSet<>();
            usages.put(primary, configuredUsage);
            triggers.add(primary);
            for (String alias : effectiveAliases) {
                if (installed.get(alias) == guarded) {
                    installedAliases.add(alias);
                    usages.put(alias, configuredUsage);
                    triggers.add(alias);
                } else {
                    LOGGER.warn("Alias '{}' of command '{}' was not installed by Avrix; alias skipped",
                            alias, primary);
                }
            }
            registered.put(primary, new RegisteredCommand(primary, guarded, metadata, configuredUsage,
                    custom, text, Collections.unmodifiableSet(new LinkedHashSet<>(installedAliases))));
        }
    }

    private Command guard(String name, String usage, Command handler) {
        return context -> {
            String reply = executeGuarded(name, usage, handler, context);
            return context.isPlayer() ? ChatOutput.render(reply) : ChatOutput.plain(reply);
        };
    }

    /**
     * Registers configured text-only commands from the {@code custom-commands} section.
     * <p>
     * The section is created as an empty map when absent. Each entry must be a map with a nonblank
     * {@code text} field; the command replies with that text and falls back to its usage when
     * arguments are supplied. Invalid entries and names that conflict with a built-in, vanilla or
     * already registered command are logged and skipped without affecting other commands.
     */
    public void registerTextCommands() {
        synchronized (lock) {
            CommentedConfigurationNode custom = root.node(CUSTOM_COMMANDS_NODE);
            if (custom.virtual() || custom.raw() == null) {
                custom.raw(new LinkedHashMap<>());
            } else if (!custom.isMap()) {
                LOGGER.warn("'{}' must be a map of command names to definitions; custom commands skipped",
                        CUSTOM_COMMANDS_NODE);
                return;
            }

            Set<String> reserved = reservedTriggers();
            for (Map.Entry<Object, CommentedConfigurationNode> entry : custom.childrenMap().entrySet()) {
                registerTextCommand(entry.getKey(), entry.getValue(), reserved);
            }
        }
    }

    private void registerTextCommand(Object rawName, CommentedConfigurationNode definition,
                                     Set<String> reserved) {
        String label = String.valueOf(rawName);
        String primary;
        try {
            primary = CommandSettings.normalizeTrigger(label, "Custom command name");
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Custom command '{}' has an invalid name", label, ex);
            return;
        }
        if (reserved.contains(primary) || CommandManager.getCommands().containsKey(primary)
                || CommandSettings.isVanillaCommand(primary)) {
            LOGGER.warn("Custom command '{}' conflicts with an existing or reserved command; skipped", primary);
            return;
        }
        if (!definition.isMap()) {
            LOGGER.warn("Custom command '{}' must be a map with a text field; skipped", primary);
            return;
        }
        Object rawText = definition.node("text").raw();
        if (!(rawText instanceof String text)) {
            LOGGER.warn("Custom command '{}' has no text field; skipped", primary);
            return;
        }
        String configuredText = text.replace("\\n", "\n").strip();
        if (configuredText.isEmpty()) {
            LOGGER.warn("Custom command '{}' has blank text; skipped", primary);
            return;
        }

        CommandSettings settings = CommandSettings.forNode(definition, primary, "/" + primary,
                "survivex." + primary, 0);
        List<String> aliases;
        try {
            aliases = settings.aliases();
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Custom command '{}' has invalid aliases", primary, ex);
            return;
        }
        for (String alias : aliases) {
            if (reserved.contains(alias) || CommandSettings.isVanillaCommand(alias)) {
                LOGGER.warn("Alias '{}' of custom command '{}' conflicts with an existing or reserved "
                        + "command; custom command skipped", alias, primary);
                return;
            }
        }

        String usage = normalizeUsage(settings.usage());
        Command handler = textHandler(configuredText, usage);
        try {
            register(primary, settings, handler, true, configuredText);
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not register custom command '{}'", primary, ex);
            return;
        }
        reserved.add(primary);
        reserved.addAll(aliases);
    }

    private static Command textHandler(String configuredText, String usage) {
        return context -> context.length() == 0 ? configuredText : usage;
    }

    private Set<String> reservedTriggers() {
        Set<String> reserved = new LinkedHashSet<>(triggers);
        reserved.addAll(declarations.keySet());
        for (String trigger : CommandManager.getCommands().keySet()) {
            addReserved(reserved, trigger);
        }
        addConfiguredTriggers(root, reserved);
        return reserved;
    }

    private static void addConfiguredTriggers(CommentedConfigurationNode source, Set<String> reserved) {
        CommentedConfigurationNode commands = source.node(CommandSettings.COMMANDS_NODE);
        for (Map.Entry<Object, CommentedConfigurationNode> entry : commands.childrenMap().entrySet()) {
            addReserved(reserved, entry.getKey());
            Object rawAliases = entry.getValue().node("aliases").raw();
            if (rawAliases instanceof List<?> aliases) {
                for (Object alias : aliases) {
                    addReserved(reserved, alias);
                }
            }
        }
    }

    private static void addReserved(Set<String> reserved, Object trigger) {
        if (trigger == null) {
            return;
        }
        String value = String.valueOf(trigger);
        try {
            reserved.add(CommandSettings.normalizeTrigger(value, "Reserved trigger"));
        } catch (IllegalArgumentException ex) {
            reserved.add(value.strip().toLowerCase(Locale.ROOT));
        }
    }

    private String executeManagement(CommandContext context) {
        String[] args = context.args();
        if (args.length == 0 || args.length > 1) {
            return text("sx-usage", syntax("sx"));
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        if ("info".equals(action)) {
            return managementInfo();
        }
        if ("commands".equals(action)) {
            return managementCommands();
        }
        if ("reload".equals(action)) {
            return reloadFromDisk(context);
        }
        return text("sx-unknown", args[0], syntax("sx"));
    }

    /**
     * Clears active Avrix command cooldowns and kit claim delays for one player.
     * <p>
     * The form is {@code <player> all}, which resets every command timer and every active kit claim
     * delay of that player only, {@code <player> <kit trigger> [id]}, which resets one kit delay or
     * every kit delay, or {@code <player> <command> [subcommand]}, which resets one command path.
     * Kit triggers are the currently registered primary name and aliases, matched
     * case-insensitively with an optional leading slash. The mode keyword {@code all} is matched
     * case-insensitively and only in full; any trailing argument after it is rejected. A quoted
     * player login keeps its spaces.
     *
     * @param context execution context with the player and mode arguments
     * @return localized success, empty-result or usage reply
     */
    private String executeResetCooldowns(CommandContext context) {
        String[] args = context.args();
        if (args.length < 2 || args.length > 3) {
            return resetCooldownsUsage();
        }

        String username = args[0] == null ? "" : args[0].strip();
        if (username.isEmpty()) {
            return resetCooldownsUsage();
        }

        String mode = args[1] == null ? "" : args[1].strip();
        if (mode.isEmpty()) {
            return resetCooldownsUsage();
        }
        if (args.length == 3 && (args[2] == null || args[2].strip().isEmpty())) {
            return resetCooldownsUsage();
        }
        if ("all".equalsIgnoreCase(mode)) {
            if (args.length != 2) {
                return resetCooldownsUsage();
            }
            int removed = CommandManager.resetCooldowns(username);
            removed += KitCommands.resetClaimCooldowns(this, username, null, Instant.now());
            return removed > 0
                    ? text("resetcooldowns-all", removed, username)
                    : text("resetcooldowns-all-none", username);
        }

        String trigger = normalizeToken(mode);
        if (isKitTrigger(trigger)) {
            String kitId = args.length == 3 ? args[2] : null;
            String path = kitId == null ? trigger : trigger + " " + normalizeKitId(kitId);
            if (kitId != null && !KitCommands.kitExists(this, kitId)) {
                return text("resetcooldowns-path-none", path, username);
            }
            int removed = CommandManager.resetCooldown("kit", username);
            removed += KitCommands.resetClaimCooldowns(this, username, kitId, Instant.now());
            return removed > 0
                    ? text("resetcooldowns-path", path, username)
                    : text("resetcooldowns-path-none", path, username);
        }

        String commandPath = mode;
        if (args.length == 3) {
            commandPath = mode + " " + args[2].strip();
        }
        int removed = CommandManager.resetCooldown(commandPath, username);
        return removed > 0
                ? text("resetcooldowns-path", commandPath, username)
                : text("resetcooldowns-path-none", commandPath, username);
    }

    /**
     * Checks whether a normalized trigger belongs to the currently registered kit command.
     *
     * @param trigger normalized trigger without a leading slash
     * @return {@code true} for the kit primary name or one of its installed aliases
     */
    private boolean isKitTrigger(String trigger) {
        if (trigger.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            RegisteredCommand kit = registered.get("kit");
            return kit != null && (trigger.equals(kit.primary()) || kit.aliases().contains(trigger));
        }
    }

    /**
     * Normalizes a command trigger for case-insensitive matching and display.
     *
     * @param value raw trigger text, optionally prefixed with a slash
     * @return trimmed lowercase trigger without a leading slash
     */
    private static String normalizeToken(String value) {
        String token = value == null ? "" : value.strip();
        if (token.startsWith("/")) {
            token = token.substring(1).stripLeading();
        }
        return token.toLowerCase(Locale.ROOT);
    }

    /**
     * Normalizes a kit identifier for display without dropping a significant leading slash.
     *
     * @param value raw kit identifier
     * @return trimmed lowercase identifier
     */
    private static String normalizeKitId(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Builds the localized usage reply of {@code /resetcooldowns}.
     *
     * @return usage text with the registered command syntax
     */
    private String resetCooldownsUsage() {
        return text("resetcooldowns-usage", syntax("resetcooldowns"));
    }

    private String managementInfo() {
        int enabled = 0;
        int disabled = 0;
        int custom = 0;
        synchronized (lock) {
            for (String name : declarations.keySet()) {
                if (registered.containsKey(name)) {
                    enabled++;
                } else {
                    disabled++;
                }
            }
            for (RegisteredCommand command : registered.values()) {
                if (command.custom()) {
                    custom++;
                }
            }
        }
        return text("sx-info", enabled, disabled, custom) + "\n" + text("sx-reload-note");
    }

    private String managementCommands() {
        List<RegisteredCommand> snapshot;
        synchronized (lock) {
            snapshot = List.copyOf(registered.values());
        }
        StringBuilder builder = new StringBuilder(text("sx-commands-header", snapshot.size()));
        for (RegisteredCommand command : snapshot) {
            builder.append('\n');
            String label = "/" + command.primary();
            if (command.aliases().isEmpty()) {
                builder.append(text("sx-command-no-aliases", label));
            } else {
                builder.append(text("sx-command", label, String.join(", ", command.aliases())));
            }
        }
        return builder.toString();
    }

    private String reloadFromDisk(CommandContext context) {
        if (!allowed(context, "survivex.sx.reload")) {
            return text("denied");
        }
        try {
            ReloadResult result = reload();
            return text("sx-reload-success", result.updated(), result.added(), result.removed(),
                    result.kept(), result.skipped()) + "\n" + text("sx-reload-note");
        } catch (RollbackIncompleteException ex) {
            LOGGER.error("Configuration reload failed and the previous command set was not fully restored", ex);
            return text("sx-reload-incomplete", reason(ex));
        } catch (RuntimeException ex) {
            LOGGER.warn("Configuration reload failed; the live command set is unchanged", ex);
            return text("sx-reload-failed", reason(ex));
        }
    }

    private static String reason(RuntimeException ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    private ReloadResult reload() {
        synchronized (lock) {
            Path file = configFile;
            if (file == null) {
                throw new IllegalStateException("Configuration file is not registered for reload");
            }
            if (!Files.exists(file)) {
                throw new IllegalStateException("Configuration file does not exist: " + file);
            }
            CommentedConfigurationNode candidate = new Config<>(file, CommentedConfigurationNode.class)
                    .load().node();
            ReloadPlan plan = plan(candidate);
            return apply(plan);
        }
    }

    private ReloadPlan plan(CommentedConfigurationNode candidate) {
        fillMessages(candidate, messageDefaults);

        Map<String, PlannedCommand> builtins = new LinkedHashMap<>();
        Set<String> enabledTriggers = new LinkedHashSet<>();
        for (Declaration declaration : declarations.values()) {
            CommandSettings settings = settingsFor(candidate, declaration);
            settings.ensureDefaults();
            if (!settings.enabled()) {
                builtins.put(declaration.name(), PlannedCommand.disabled(declaration.name()));
                continue;
            }
            List<String> aliases = settings.aliases();
            CommandSettings.validateUniqueTriggers(enabledTriggers, declaration.name(), aliases);
            settings.validateVanillaAliases(aliases);
            CommandMetadata metadata = settings.metadata();
            String usage = normalizeUsage(settings.usage());
            enabledTriggers.add(declaration.name());
            enabledTriggers.addAll(aliases);
            builtins.put(declaration.name(), new PlannedCommand(declaration.name(), true,
                    declaration.handler(), metadata, usage, false, null));
        }

        Set<String> reserved = new LinkedHashSet<>(enabledTriggers);
        reserved.addAll(declarations.keySet());
        addConfiguredTriggers(candidate, reserved);
        addExternalTriggers(reserved);
        Map<String, PlannedCommand> customs = planCustomCommands(candidate, reserved);
        return new ReloadPlan(candidate, builtins, customs);
    }

    private void addExternalTriggers(Set<String> reserved) {
        Set<Command> own = Collections.newSetFromMap(new IdentityHashMap<>());
        for (RegisteredCommand command : registered.values()) {
            own.add(command.guarded());
        }
        for (Map.Entry<String, Command> entry : CommandManager.getCommands().entrySet()) {
            if (!own.contains(entry.getValue())) {
                addReserved(reserved, entry.getKey());
            }
        }
    }

    private Map<String, PlannedCommand> planCustomCommands(CommentedConfigurationNode candidate,
                                                           Set<String> reserved) {
        Map<String, PlannedCommand> customs = new LinkedHashMap<>();
        CommentedConfigurationNode custom = candidate.node(CUSTOM_COMMANDS_NODE);
        if (custom.virtual() || custom.raw() == null) {
            custom.raw(new LinkedHashMap<>());
            return customs;
        }
        if (!custom.isMap()) {
            throw new IllegalArgumentException("'custom-commands' must be a map of command names to definitions");
        }

        for (Map.Entry<Object, CommentedConfigurationNode> entry : custom.childrenMap().entrySet()) {
            String label = String.valueOf(entry.getKey());
            String primary;
            try {
                primary = CommandSettings.normalizeTrigger(label, "Custom command name");
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Custom command '" + label + "' has an invalid name: "
                        + ex.getMessage(), ex);
            }
            if (reserved.contains(primary) || CommandSettings.isVanillaCommand(primary)) {
                throw new IllegalArgumentException("Custom command '" + primary
                        + "' conflicts with an existing or reserved command");
            }
            CommentedConfigurationNode definition = entry.getValue();
            if (!definition.isMap()) {
                throw new IllegalArgumentException("Custom command '" + primary
                        + "' must be a map with a text field");
            }

            CommandSettings settings = CommandSettings.forNode(definition, primary, "/" + primary,
                    "survivex." + primary, 0);
            settings.ensureDefaults();
            if (!settings.enabled()) {
                customs.put(primary, PlannedCommand.disabled(primary));
                continue;
            }

            Object rawText = definition.node("text").raw();
            if (!(rawText instanceof String text)) {
                throw new IllegalArgumentException("Custom command '" + primary + "' has no text field");
            }
            String configuredText = text.replace("\\n", "\n").strip();
            if (configuredText.isEmpty()) {
                throw new IllegalArgumentException("Custom command '" + primary + "' has blank text");
            }

            List<String> aliases = settings.aliases();
            CommandSettings.validateUniqueTriggers(reserved, primary, aliases);
            for (String alias : aliases) {
                if (CommandSettings.isVanillaCommand(alias)) {
                    throw new IllegalArgumentException("Alias '" + alias + "' of custom command '" + primary
                            + "' conflicts with a vanilla command");
                }
            }
            CommandMetadata metadata = settings.metadata();
            String usage = normalizeUsage(settings.usage());
            reserved.add(primary);
            reserved.addAll(aliases);
            customs.put(primary, new PlannedCommand(primary, true, textHandler(configuredText, usage),
                    metadata, usage, true, configuredText));
        }
        return customs;
    }

    private ReloadResult apply(ReloadPlan plan) {
        Map<String, RegisteredCommand> snapshot = new LinkedHashMap<>(registered);
        CommentedConfigurationNode messagesBefore = root.node(MESSAGES_NODE).copy();
        CommentedConfigurationNode commandsBefore = root.node(CommandSettings.COMMANDS_NODE).copy();
        CommentedConfigurationNode customBefore = root.node(CUSTOM_COMMANDS_NODE).copy();
        int updated = 0;
        int added = 0;
        int removed = 0;
        int kept = 0;
        int skipped = 0;
        try {
            Map<String, PlannedCommand> planned = new LinkedHashMap<>(plan.builtins());
            planned.putAll(plan.customs());
            Map<String, CommandChange> changes = new LinkedHashMap<>();
            // Release every changed or removed command before registering anything, so a trigger can
            // move from one command to another during the same reload.
            for (PlannedCommand command : planned.values()) {
                if (!command.enabled()) {
                    if (registered.containsKey(command.primary())) {
                        uninstall(command.primary());
                        removed++;
                    }
                    continue;
                }
                CommandChange kind = change(command);
                changes.put(command.primary(), kind);
                if (kind == CommandChange.UPDATED) {
                    uninstall(command.primary());
                }
            }
            for (RegisteredCommand current : List.copyOf(registered.values())) {
                if (current.custom() && !plan.customs().containsKey(current.primary())) {
                    uninstall(current.primary());
                    removed++;
                }
            }
            for (PlannedCommand command : planned.values()) {
                if (!command.enabled()) {
                    continue;
                }
                CommandChange kind = changes.get(command.primary());
                if (kind == CommandChange.KEPT) {
                    kept++;
                } else if (kind == CommandChange.UPDATED) {
                    install(command, true);
                    updated++;
                } else if (install(command, false)) {
                    added++;
                } else {
                    skipped++;
                }
            }
            installSections(plan.root());
            rebuildIndexes();
            return new ReloadResult(updated, added, removed, kept, skipped);
        } catch (RuntimeException ex) {
            boolean restored = restore(snapshot);
            restoreSections(messagesBefore, commandsBefore, customBefore);
            if (!restored) {
                throw new RollbackIncompleteException("The previous command set could not be fully restored", ex);
            }
            throw ex;
        }
    }

    private void installSections(CommentedConfigurationNode source) {
        copyNode(root.node(MESSAGES_NODE), source.node(MESSAGES_NODE));
        copyNode(root.node(CommandSettings.COMMANDS_NODE), source.node(CommandSettings.COMMANDS_NODE));
        copyNode(root.node(CUSTOM_COMMANDS_NODE), source.node(CUSTOM_COMMANDS_NODE));
    }

    private void restoreSections(CommentedConfigurationNode messages, CommentedConfigurationNode commands,
                                 CommentedConfigurationNode custom) {
        copyNode(root.node(MESSAGES_NODE), messages);
        copyNode(root.node(CommandSettings.COMMANDS_NODE), commands);
        copyNode(root.node(CUSTOM_COMMANDS_NODE), custom);
    }

    private static void copyNode(CommentedConfigurationNode target, CommentedConfigurationNode source) {
        if (source.isMap()) {
            if (!target.isMap()) {
                target.from(source);
            }
            Map<Object, CommentedConfigurationNode> children = source.childrenMap();
            target.childrenMap().keySet().stream()
                    .filter(key -> !children.containsKey(key))
                    .forEach(target::removeChild);
            children.forEach((key, child) -> copyNode(target.node(key), child));
        } else if (source.isList() && target.isList()
                && target.childrenList().size() == source.childrenList().size()) {
            List<CommentedConfigurationNode> retained = target.childrenList();
            List<CommentedConfigurationNode> replacement = source.childrenList();
            for (int index = 0; index < retained.size(); index++) {
                copyNode(retained.get(index), replacement.get(index));
            }
        } else if (!Objects.equals(target.raw(), source.raw())) {
            target.from(source);
        }
        target.comment(source.comment());
    }

    private CommandChange change(PlannedCommand planned) {
        RegisteredCommand current = registered.get(planned.primary());
        if (current == null) {
            return CommandChange.ADDED;
        }
        if (!current.metadata().equals(planned.metadata())
                || !current.usage().equals(planned.usage())
                || current.custom() != planned.custom()
                || planned.custom() && !Objects.equals(current.text(), planned.text())) {
            return CommandChange.UPDATED;
        }
        return CommandChange.KEPT;
    }

    private boolean install(PlannedCommand planned, boolean replacing) {
        CommandMetadata metadata = planned.metadata();
        Command guarded = guard(planned.primary(), planned.usage(), planned.handler());
        try {
            CommandManager.register(owner, guarded, metadata);
            Map<String, Command> installed = CommandManager.getCommands();
            if (installed.get(planned.primary()) != guarded) {
                CommandManager.unregister(guarded);
                if (replacing) {
                    throw new IllegalStateException("Command '" + planned.primary()
                            + "' could not be re-registered; another command already uses that trigger");
                }
                LOGGER.warn("Command '{}' was not installed by Avrix due to a vanilla or external conflict; "
                        + "reload skipped it", planned.primary());
                return false;
            }

            Set<String> installedAliases = new LinkedHashSet<>();
            for (String alias : metadata.aliases()) {
                if (installed.get(alias) != guarded) {
                    throw new IllegalStateException("Alias '" + alias + "' of command '" + planned.primary()
                            + "' could not be installed; another command already uses that trigger");
                }
                installedAliases.add(alias);
            }
            registered.put(planned.primary(), new RegisteredCommand(planned.primary(), guarded, metadata,
                    planned.usage(), planned.custom(), planned.text(),
                    Collections.unmodifiableSet(new LinkedHashSet<>(installedAliases))));
            return true;
        } catch (RuntimeException ex) {
            CommandManager.unregister(guarded);
            registered.remove(planned.primary());
            throw ex;
        }
    }

    private void uninstall(String primary) {
        RegisteredCommand current = registered.remove(primary);
        if (current != null) {
            CommandManager.unregister(current.guarded());
        }
    }

    private void rebuildIndexes() {
        usages.clear();
        triggers.clear();
        Map<String, Command> installed = CommandManager.getCommands();
        for (RegisteredCommand command : registered.values()) {
            if (installed.get(command.primary()) != command.guarded()) {
                continue;
            }
            usages.put(command.primary(), command.usage());
            triggers.add(command.primary());
            for (String alias : command.aliases()) {
                if (installed.get(alias) == command.guarded()) {
                    usages.put(alias, command.usage());
                    triggers.add(alias);
                }
            }
        }
    }

    private boolean restore(Map<String, RegisteredCommand> snapshot) {
        LOGGER.warn("Restoring {} previously registered command(s) after a failed reload", snapshot.size());
        boolean complete = true;
        for (RegisteredCommand current : List.copyOf(registered.values())) {
            RegisteredCommand previous = snapshot.get(current.primary());
            if (previous != null && previous.guarded() == current.guarded()) {
                continue;
            }
            try {
                CommandManager.unregister(current.guarded());
            } catch (RuntimeException ex) {
                LOGGER.error("Failed to unregister command '{}' during reload rollback", current.primary(), ex);
                complete = false;
            }
        }
        registered.clear();
        for (RegisteredCommand previous : snapshot.values()) {
            if (!isInstalled(previous)) {
                try {
                    CommandManager.register(owner, previous.guarded(), previous.metadata());
                } catch (RuntimeException ex) {
                    LOGGER.error("Failed to restore command '{}' during reload rollback", previous.primary(), ex);
                    complete = false;
                    continue;
                }
            }
            if (!isInstalled(previous)) {
                LOGGER.error("Command '{}' was not restored by Avrix during reload rollback", previous.primary());
                complete = false;
                continue;
            }
            registered.put(previous.primary(), previous);
            if (!hasInstalledAliases(previous)) {
                LOGGER.error("Command '{}' was restored without every alias during reload rollback",
                        previous.primary());
                complete = false;
            }
        }
        rebuildIndexes();
        return complete;
    }

    private static boolean isInstalled(RegisteredCommand command) {
        return CommandManager.getCommands().get(command.primary()) == command.guarded();
    }

    private static boolean hasInstalledAliases(RegisteredCommand command) {
        Map<String, Command> installed = CommandManager.getCommands();
        for (String alias : command.aliases()) {
            if (installed.get(alias) != command.guarded()) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeUsage(String usage) {
        return usage.replace("\\n", "\n");
    }

    /**
     * Checks whether the sender may execute an action guarded by a permission node.
     * <p>
     * Console and RCON senders are always allowed. An empty permission means public access.
     * A player source without an attached {@link IsoPlayer} is denied.
     *
     * @param ctx        execution context of the sender
     * @param permission permission node to evaluate, or {@code null}/blank for public access
     * @return {@code true} if the action is allowed
     * @throws NullPointerException if {@code ctx} is null
     */
    public boolean allowed(CommandContext ctx, String permission) {
        Objects.requireNonNull(ctx, "Command context cannot be null");
        if (ctx.source().isConsole()) {
            return true;
        }

        String node = permission == null ? "" : permission.strip();
        if (node.isEmpty()) {
            return true;
        }

        IsoPlayer player = ctx.player();
        return player != null && PermissionsManager.hasPermission(player, node);
    }

    private String executeGuarded(String name, String usage, Command handler, CommandContext context) {
        if (context.source().type() == CommandSource.Type.PLAYER && context.player() == null) {
            return text("player-only");
        }
        if (isHelpRequest(context)) {
            return usage;
        }
        if (context.isPlayer() && !hasNativeCapability(name, context)) {
            return text("denied");
        }
        try {
            String result = handler.execute(context);
            return result != null ? result : text("success");
        } catch (Exception ex) {
            LOGGER.error("Command '{}' failed for '{}'", name, context.senderName(), ex);
            return text("failed");
        }
    }

    private static boolean isHelpRequest(CommandContext context) {
        String[] args = context.args();
        if (args.length != 1) {
            return false;
        }
        if (!"help".equalsIgnoreCase(args[0]) && !"?".equals(args[0])) {
            return false;
        }
        // A quoted username such as "help" must reach the command instead of showing usage.
        return isUnquotedFirstArgument(context.rawCommand());
    }

    private static boolean isUnquotedFirstArgument(String rawCommand) {
        String input = rawCommand == null ? "" : rawCommand.strip();
        int index = 0;
        while (index < input.length() && Character.isWhitespace(input.charAt(index))) {
            index++;
        }
        if (index < input.length() && input.charAt(index) == '/') {
            index++;
        }

        char quote = 0;
        while (index < input.length()) {
            char character = input.charAt(index);
            if (character == '\\' && index + 1 < input.length()) {
                index += 2;
            } else if (quote != 0) {
                if (character == quote) {
                    quote = 0;
                }
                index++;
            } else if (character == '\'' || character == '"') {
                quote = character;
                index++;
            } else if (Character.isWhitespace(character)) {
                break;
            } else {
                index++;
            }
        }

        while (index < input.length() && Character.isWhitespace(input.charAt(index))) {
            index++;
        }
        if (index >= input.length()) {
            return false;
        }
        char first = input.charAt(index);
        return first != '"' && first != '\'';
    }

    private static boolean hasNativeCapability(String name, CommandContext context) {
        Capability required = switch (name) {
            case "kick" -> Capability.KickUser;
            case "thunder" -> Capability.StartStopRain;
            default -> null;
        };
        if (required == null) {
            return true;
        }

        UdpConnection connection = context.connection();
        if (connection == null) {
            return false;
        }
        Role role = connection.getRole();
        return role != null && role.hasCapability(required);
    }

    private static String interpolate(String template, Object[] values) {
        if (values == null || values.length == 0) {
            return template;
        }

        StringBuilder result = new StringBuilder(template.length());
        int index = 0;
        while (index < template.length()) {
            int tagEndIndex = tagEnd(template, index);
            if (tagEndIndex >= 0) {
                result.append(template, index, tagEndIndex + 1);
                index = tagEndIndex + 1;
                continue;
            }
            char current = template.charAt(index);
            if (current == '{') {
                int end = template.indexOf('}', index + 1);
                if (end > index + 1) {
                    int position = placeholderIndex(template, index + 1, end);
                    if (position >= 0 && position < values.length) {
                        result.append(replacement(values[position]));
                        index = end + 1;
                        continue;
                    }
                }
            }
            result.append(current);
            index++;
        }
        return result.toString();
    }

    /**
     * Finds the end of a complete angle-bracket span.
     *
     * @param template trusted template text
     * @param start    candidate opening angle bracket
     * @return index of the closing bracket, or {@code -1} when the span is incomplete or absent
     */
    private static int tagEnd(String template, int start) {
        if (start >= template.length() || template.charAt(start) != '<') {
            return -1;
        }
        for (int index = start + 1; index < template.length(); index++) {
            char current = template.charAt(index);
            if (current == '>') {
                return index;
            }
            if (current == '<') {
                return -1;
            }
        }
        return -1;
    }

    private static String replacement(Object value) {
        if (value instanceof Trusted trusted) {
            return trusted.markup();
        }
        return sanitize(String.valueOf(value));
    }

    /**
     * Removes markup and line breaks from an untrusted placeholder value.
     *
     * @param value untrusted value text
     * @return text without angle brackets, line breaks or control characters
     */
    private static String sanitize(String value) {
        StringBuilder sanitized = new StringBuilder(value.length());
        int index = 0;
        while (index < value.length()) {
            int codePoint = value.codePointAt(index);
            index += Character.charCount(codePoint);
            if (codePoint == '<') {
                sanitized.append('\uFF1C');
            } else if (codePoint == '>') {
                sanitized.append('\uFF1E');
            } else if (codePoint == '\r' || codePoint == '\n' || codePoint == 0x200B
                    || Character.isISOControl(codePoint)
                    || Character.getType(codePoint) == Character.LINE_SEPARATOR
                    || Character.getType(codePoint) == Character.PARAGRAPH_SEPARATOR) {
                sanitized.append(' ');
            } else {
                sanitized.appendCodePoint(codePoint);
            }
        }
        return sanitized.toString();
    }

    private static int placeholderIndex(String template, int start, int end) {
        if (end - start > 9) {
            return -1;
        }
        int value = 0;
        for (int index = start; index < end; index++) {
            char digit = template.charAt(index);
            if (digit < '0' || digit > '9') {
                return -1;
            }
            value = value * 10 + (digit - '0');
        }
        return value;
    }

    /**
     * Original registration arguments kept so a reload can recreate or re-enable a command.
     *
     * @param name      normalized primary command name
     * @param aliases   comma-separated default aliases
     * @param usage     default usage text
     * @param permission default permission node
     * @param cooldown  default cooldown in seconds
     * @param handler   live command implementation
     */
    private record Declaration(String name, String aliases, String usage, String permission,
                               int cooldown, Command handler) {
    }

    /**
     * Command instance currently installed in the Avrix registry on behalf of this book.
     *
     * @param primary  normalized primary command name
     * @param guarded  installed wrapper instance
     * @param metadata metadata used for the installation
     * @param usage    normalized usage captured by the wrapper
     * @param custom   whether the command came from {@code custom-commands}
     * @param text     configured custom reply, or {@code null} for a built-in command
     * @param aliases  aliases that were actually installed
     */
    private record RegisteredCommand(String primary, Command guarded, CommandMetadata metadata,
                                     String usage, boolean custom, String text, Set<String> aliases) {
    }

    /**
     * Validated command definition produced before any live registration changes.
     *
     * @param primary  normalized primary command name
     * @param enabled  whether the command must be registered
     * @param handler  command implementation
     * @param metadata metadata to register
     * @param usage    normalized usage text
     * @param custom   whether the command came from {@code custom-commands}
     * @param text     configured custom reply, or {@code null} for a built-in command
     */
    private record PlannedCommand(String primary, boolean enabled, Command handler, CommandMetadata metadata,
                                  String usage, boolean custom, String text) {

        private static PlannedCommand disabled(String primary) {
            return new PlannedCommand(primary, false, null, null, "", false, null);
        }
    }

    /**
     * Fully validated view of the reloaded configuration.
     *
     * @param root    loaded configuration node that supplies the in-scope sections on success
     * @param builtins planned built-in commands keyed by primary name
     * @param customs  planned custom commands keyed by primary name
     */
    private record ReloadPlan(CommentedConfigurationNode root, Map<String, PlannedCommand> builtins,
                              Map<String, PlannedCommand> customs) {
    }

    /**
     * Number of commands in each reload outcome.
     *
     * @param updated number of re-registered commands
     * @param added   number of newly registered commands
     * @param removed number of unregistered commands
     * @param kept    number of commands left untouched
     * @param skipped number of new commands rejected by an external conflict
     */
    private record ReloadResult(int updated, int added, int removed, int kept, int skipped) {
    }

    /**
     * Kind of change required for one planned command.
     */
    private enum CommandChange {
        /**
         * The existing registration already matches the configuration.
         */
        KEPT,
        /**
         * No registration exists for the planned command.
         */
        ADDED,
        /**
         * The existing registration must be replaced.
         */
        UPDATED
    }

    /**
     * Signals that a failed reload left the command registry in an unknown state.
     */
    private static final class RollbackIncompleteException extends IllegalStateException {

        private RollbackIncompleteException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Trusted markup inserted without escaping during message interpolation.
     *
     * @param markup trusted rich text
     */
    private record Trusted(String markup) {
    }
}
