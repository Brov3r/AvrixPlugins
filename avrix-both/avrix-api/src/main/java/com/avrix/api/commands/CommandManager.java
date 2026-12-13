package com.avrix.api.commands;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.permissions.PermissionsManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Roles;
import zombie.commands.CommandBase;
import zombie.core.Translator;
import zombie.core.raknet.UdpConnection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Thread-safe command registration and dispatching engine.
 * <p>
 * Commands can be registered globally or with an owner token, which makes it
 * possible to remove every command belonging to a plugin with one call.
 * Each command declares its invocation prefix in {@link CommandInfo#prefix()}.
 * Server and client command sources are represented explicitly by
 * {@link CommandSource}; the legacy {@link UdpConnection} overload remains for
 * existing server integrations.
 */
public final class CommandManager {

    /**
     * Default command prefix used by Project Zomboid.
     */
    public static final String DEFAULT_PREFIX = CommandPrefixes.DEFAULT_PREFIX;

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandManager.class);
    private static final int COOLDOWN_PRUNE_THRESHOLD = 256;
    private static final long COOLDOWN_PRUNE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1);

    private static final Object REGISTRY_LOCK = new Object();
    private static final Map<String, CommandRegistration> WORKING_TRIGGERS = new LinkedHashMap<>();
    private static volatile Registry cachedRegistry;
    private static final Map<CooldownKey, Long> COOLDOWNS = new ConcurrentHashMap<>();
    private static final AtomicLong ERROR_SEQUENCE = new AtomicLong();
    private static final AtomicLong LAST_COOLDOWN_PRUNE = new AtomicLong();

    private CommandManager() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns one immutable registry snapshot, rebuilding it lazily after a mutation.
     *
     * @return consistent snapshot of the current command registry
     */
    private static Registry registry() {
        Registry current = cachedRegistry;
        if (current == null) {
            synchronized (REGISTRY_LOCK) {
                current = cachedRegistry;
                if (current == null) {
                    current = new Registry(WORKING_TRIGGERS);
                    cachedRegistry = current;
                }
            }
        }
        return current;
    }

    /**
     * Returns the prefixes currently accepted by registered commands.
     * <p>
     * The default {@code "/"} prefix is always present. Custom prefixes are
     * contributed by {@link CommandInfo#prefix()}.
     *
     * @return immutable snapshot of active prefixes
     */
    public static Set<String> getPrefixes() {
        return registry().prefixes();
    }

    /**
     * Finds the longest active command prefix at the beginning of the input.
     *
     * @param input raw command input
     * @return matched prefix or {@code null} if the input has no command prefix
     */
    public static String getLeadingPrefix(String input) {
        return CommandPrefixes.leadingPrefix(input, registry().prefixes());
    }

    /**
     * Checks whether the input starts with a registered command trigger.
     * <p>
     * The check follows the same prefix and name rules as dispatch, but does not execute the command.
     * Chat interception uses it to divert only actual commands from the normal chat stream.
     *
     * @param rawInput raw command input
     * @return {@code true} if the input designates a registered command
     */
    public static boolean isCommandRegistered(String rawInput) {
        return resolveInvocation(rawInput, true, false, false) != null;
    }

    /**
     * Returns an unmodifiable snapshot view of all registered commands, including aliases.
     * <p>
     * Default-prefix commands keep bare keys such as {@code heal}; custom-prefix commands
     * use keys such as {@code !heal}. If a default command name collides with a custom-prefix
     * trigger, the default command is exposed under its full trigger, for example {@code /!heal}.
     *
     * @return read-only map of command triggers to command instances
     */
    public static Map<String, Command> getCommands() {
        return registry().commands();
    }

    /**
     * Returns an unmodifiable snapshot of primary command names.
     * <p>
     * Default-prefix commands keep bare keys such as {@code heal}; custom-prefix commands
     * use keys such as {@code !heal}. A collision with a default command name is resolved by
     * exposing the default command under its full trigger, for example {@code /!heal}.
     *
     * @return read-only map of primary names to command instances
     */
    public static Map<String, Command> getPrimaryCommands() {
        return registry().primaryCommands();
    }

    /**
     * Returns an unmodifiable snapshot of command descriptors by primary name.
     * <p>
     * Default-prefix commands keep bare keys such as {@code heal}; custom-prefix commands
     * use keys such as {@code !heal}. A collision with a default command name is resolved by
     * exposing the default command under its full trigger, for example {@code /!heal}.
     *
     * @return read-only map of command descriptors
     */
    public static Map<String, CommandDescriptor> getDescriptors() {
        Registry snapshot = registry();
        Map<String, CommandDescriptor> result = new TreeMap<>();
        for (Map.Entry<String, CommandRegistration> entry : snapshot.publicPrimaryRegistrations().entrySet()) {
            result.put(entry.getKey(), resolveDescriptor(snapshot.rawDescriptor(entry.getValue())));
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns sorted raw main command descriptors for help rendering.
     * <p>
     * The collection contains one descriptor per primary command, includes the aliases field and
     * keeps {@code UI_} text unresolved. The same immutable collection is reused for every call on
     * one registry snapshot.
     *
     * @return immutable snapshot-ordered descriptors with raw display text
     */
    static Collection<CommandDescriptor> helpDescriptors() {
        return registry().helpDescriptors();
    }

    /**
     * Resolves only the description text of a help descriptor at read time.
     *
     * @param descriptor command descriptor with raw text
     * @return translated description when a translation exists, otherwise the raw description
     */
    static String helpDescription(CommandDescriptor descriptor) {
        return resolveDisplayText(descriptor.description());
    }

    /**
     * Resolves a command descriptor by primary name, alias, or prefixed trigger.
     * <p>
     * An unprefixed identifier resolves to the default-prefix command first. If no such command
     * exists, a uniquely named command with a custom prefix is returned. Ambiguous unprefixed
     * identifiers resolve to {@code null}; use a prefixed identifier to disambiguate.
     *
     * @param commandIdentifier primary name, alias, or prefixed trigger
     * @return descriptor, or {@code null} if the command is not registered
     */
    public static CommandDescriptor getDescriptor(String commandIdentifier) {
        Registry snapshot = registry();
        CommandRegistration registration = findRegistration(commandIdentifier, snapshot);
        return registration != null ? resolveDescriptor(snapshot.rawDescriptor(registration)) : null;
    }

    /**
     * Checks whether a command is available to the given source.
     * <p>
     * The check covers the command scope and the same permission and capability rules used
     * during execution. Cooldowns are not considered.
     *
     * @param descriptor command descriptor
     * @param source     command source
     * @return {@code true} if the source may execute the command
     */
    public static boolean canExecute(CommandDescriptor descriptor, CommandSource source) {
        if (descriptor == null || source == null || !descriptor.scope().allows(source)) {
            return false;
        }

        return isAuthorized(source, descriptor.permissions(), descriptor.capabilities());
    }

    /**
     * Registers a command into the dispatch registry without an owner.
     *
     * @param command command instance
     * @throws NullPointerException     if {@code command} is null
     * @throws IllegalArgumentException if {@link CommandInfo} is missing, or a name or prefix is invalid
     */
    public static void register(Command command) {
        register(null, command);
    }

    /**
     * Registers a command with explicit metadata without an owner.
     *
     * @param command  command instance
     * @param metadata command metadata
     * @throws NullPointerException     if {@code command} or {@code metadata} is null
     * @throws IllegalArgumentException if a name or prefix is invalid
     */
    public static void register(Command command, CommandMetadata metadata) {
        register(null, command, metadata);
    }

    /**
     * Registers a command and associates it with an owner token.
     * <p>
     * Primary-name conflicts are rejected and alias conflicts are skipped. Re-registering the
     * same primary trigger, owner and command class replaces the previous instance.
     *
     * @param owner   owner token, or {@code null} for an unowned command
     * @param command command instance
     * @throws NullPointerException     if {@code command} is null
     * @throws IllegalArgumentException if {@link CommandInfo} is missing, or a name or prefix is invalid
     */
    public static void register(Object owner, Command command) {
        Objects.requireNonNull(command, "Command instance cannot be null");

        Class<?> commandClass = command.getClass();
        CommandInfo info = commandClass.getAnnotation(CommandInfo.class);
        if (info == null) {
            throw new IllegalArgumentException("Class '%s' is missing @CommandInfo annotation"
                    .formatted(commandClass.getName()));
        }
        register(owner, command, CommandMetadata.from(info));
    }

    /**
     * Registers a command with explicit metadata and associates it with an owner token.
     * <p>
     * Commands with the same name but different prefixes are independent registrations.
     *
     * @param owner    owner token, or {@code null} for an unowned command
     * @param command  command instance
     * @param metadata command metadata
     * @throws NullPointerException     if {@code command} or {@code metadata} is null
     * @throws IllegalArgumentException if a name or prefix is invalid
     */
    public static void register(Object owner, Command command, CommandMetadata metadata) {
        Objects.requireNonNull(command, "Command instance cannot be null");
        Objects.requireNonNull(metadata, "Command metadata cannot be null");

        Class<?> commandClass = command.getClass();
        String primaryName = validateName(metadata.name(), "Primary command name", commandClass);
        String prefix = CommandPrefixes.validate(metadata.prefix(), commandClass);
        boolean defaultPrefix = CommandPrefixes.isDefault(prefix);
        String primaryTrigger = triggerKey(prefix, primaryName);

        if (!metadata.overrideVanilla() && defaultPrefix && isVanillaCommand(primaryName)) {
            LOGGER.warn("Command '{}{}' from '{}' conflicts with a vanilla Project Zomboid command; " +
                            "set overrideVanilla = true to replace it or use a custom prefix",
                    prefix, primaryName, commandClass.getName());
            return;
        }

        Set<String> aliases = new LinkedHashSet<>();
        for (String rawAlias : metadata.aliases()) {
            if (rawAlias == null || rawAlias.isBlank()) {
                continue;
            }
            String alias = normalize(rawAlias);
            if (alias.isEmpty() || alias.equals(primaryName)) {
                continue;
            }
            if (containsWhitespace(alias)) {
                LOGGER.warn("Alias '{}' from '{}' contains whitespace; alias skipped",
                        alias, commandClass.getName());
                continue;
            }
            if (!metadata.overrideVanilla() && defaultPrefix && isVanillaCommand(alias)) {
                LOGGER.warn("Alias '{}{}' from '{}' conflicts with a vanilla Project Zomboid command; alias skipped",
                        prefix, alias, commandClass.getName());
            } else {
                aliases.add(alias);
            }
        }

        SubcommandSnapshot subcommands = snapshotSubcommands(command, commandClass);
        CommandRegistration registration;
        synchronized (REGISTRY_LOCK) {
            CommandRegistration previous = WORKING_TRIGGERS.get(primaryTrigger);
            if (previous != null && (!previous.primaryTrigger().equals(primaryTrigger)
                    || previous.command().getClass() != commandClass
                    || !previous.prefix().equals(prefix)
                    || !Objects.equals(previous.owner(), owner))) {
                LOGGER.warn("Command '{}{}' from '{}' is already registered by '{}'; registration skipped",
                        prefix, primaryName, commandClass.getName(), previous.command().getClass().getName());
                return;
            }

            aliases.removeIf(alias -> {
                CommandRegistration existing = WORKING_TRIGGERS.get(triggerKey(prefix, alias));
                if (existing == null || existing == previous) {
                    return false;
                }
                LOGGER.warn("Alias '{}{}' from '{}' is already used by '{}'; alias skipped",
                        prefix, alias, commandClass.getName(), existing.command().getClass().getName());
                return true;
            });
            registration = new CommandRegistration(
                    command, metadata, primaryName, prefix, aliases, owner, subcommands, new Object());
            if (previous != null) {
                removeTriggers(WORKING_TRIGGERS, previous);
                clearCooldowns(previous);
            }
            WORKING_TRIGGERS.put(primaryTrigger, registration);
            for (String alias : aliases) {
                WORKING_TRIGGERS.put(triggerKey(prefix, alias), registration);
            }
            cachedRegistry = null;
        }

        LOGGER.debug("Registered command '{}{}' [owner: {}, scope: {}, aliases: {}, subcommands: {}]",
                prefix, primaryName, owner, metadata.scope(), aliases, subcommands.byName().keySet());
        if (EventManager.hasListeners(AvrixEvents.COMMAND_REGISTERED)) {
            EventManager.publish(AvrixEvents.COMMAND_REGISTERED, resolveDescriptor(registration.descriptor()));
        }
    }

    /**
     * Unregisters a command by primary name, alias, or prefixed trigger.
     *
     * @param commandIdentifier primary name, alias, or prefixed trigger
     */
    public static void unregister(String commandIdentifier) {
        CommandRegistration registration;
        synchronized (REGISTRY_LOCK) {
            registration = resolveUnregisterTarget(commandIdentifier);
            if (registration == null) {
                return;
            }
            removeTriggers(WORKING_TRIGGERS, registration);
            clearCooldowns(registration);
            cachedRegistry = null;
        }
        publishUnregistered(registration);
    }

    /**
     * Unregisters a specific command instance.
     *
     * @param command command instance
     */
    public static void unregister(Command command) {
        if (command != null) {
            removeMatching(registration -> registration.command() == command);
        }
    }

    /**
     * Unregisters every command associated with the given owner token.
     *
     * @param owner owner token
     */
    public static void unregisterAll(Object owner) {
        if (owner != null) {
            removeMatching(registration -> owner.equals(registration.owner()));
        }
    }

    /**
     * Dispatches a raw server command string using a legacy connection source.
     *
     * @param rawInput   raw command input
     * @param connection server connection, or {@code null} for the server console
     * @return command output, or {@code null} if the command should be delegated to vanilla
     */
    public static String handleCommand(String rawInput, UdpConnection connection) {
        return dispatchCommand(rawInput, CommandSource.of(connection));
    }

    /**
     * Dispatches a raw client-side command for a local player.
     *
     * @param rawInput raw command input
     * @param player   local player
     * @return command output, or {@code null} if the command is not registered
     * @throws NullPointerException if {@code player} is null
     */
    public static String handleClientCommand(String rawInput, IsoPlayer player) {
        return dispatchCommand(rawInput, CommandSource.client(player));
    }

    /**
     * Dispatches a raw command string with an explicit command source.
     *
     * @param rawInput raw command input
     * @param source   command source
     * @return command output, or {@code null} if the command is not registered
     */
    public static String dispatchCommand(String rawInput, CommandSource source) {
        CommandSource effectiveSource = source != null ? source : CommandSource.serverConsole();
        Invocation invocation = resolveInvocation(rawInput, false, false, !effectiveSource.isPlayer());
        return invocation == null ? null : executeInvocation(rawInput, effectiveSource, invocation);
    }

    /**
     * Dispatches a registered command that has an explicit prefix, resolving the source only on a match.
     *
     * @param rawInput input as typed, including the prefix
     * @param customPrefixOnly whether the vanilla slash prefix should be left to the command packet route
     * @param source source factory, returning {@code null} if there is no available issuer
     * @return command output, or {@code null} if the input should continue through the game
     */
    public static String dispatchPrefixedCommand(String rawInput, boolean customPrefixOnly,
                                                 Supplier<CommandSource> source) {
        Invocation invocation = resolveInvocation(rawInput, true, customPrefixOnly, false);
        if (invocation == null) {
            return null;
        }
        CommandSource effectiveSource = source.get();
        return effectiveSource == null ? null : executeInvocation(rawInput, effectiveSource, invocation);
    }

    /**
     * Resets the active cooldown timer of one player for one command path.
     * <p>
     * The path is split strictly on whitespace into a root command and an optional subcommand.
     * Aliases, custom prefixes and prefixed triggers resolve exactly as during dispatch. A bare
     * root resets only the command cooldown, while a root with a subcommand resets only that
     * subcommand. Null, blank or invalid input, an unknown or ambiguous path, extra path arguments
     * and a missing timer leave every cooldown untouched.
     *
     * @param commandPath command path as typed, for example {@code shop} or {@code shop buy}
     * @param username    player login name matched case-insensitively after trimming
     * @return number of active timers removed, or {@code 0} when nothing was reset
     */
    public static int resetCooldown(String commandPath, String username) {
        return removeCooldown(commandPath, cooldownIdentity(username));
    }

    /**
     * Resets the active cooldown timer of one player for one command path.
     * <p>
     * The path follows the same strict rules as {@link #resetCooldown(String, String)}. A
     * {@code null} player or a player without a login name resets nothing.
     *
     * @param commandPath command path as typed, for example {@code shop} or {@code shop buy}
     * @param player      player whose login name selects the timer
     * @return number of active timers removed, or {@code 0} when nothing was reset
     */
    public static int resetCooldown(String commandPath, IsoPlayer player) {
        return player == null ? 0 : removeCooldown(commandPath, cooldownIdentity(player.getUsername()));
    }

    /**
     * Resets the active cooldown timer of one command path for every player.
     * <p>
     * The path follows the same strict rules as {@link #resetCooldown(String, String)}: a bare
     * root resets only the command cooldown and a root with a subcommand resets only that
     * subcommand. Null, blank or invalid input, an unknown or ambiguous path and extra path
     * arguments reset nothing.
     *
     * @param commandPath command path as typed, for example {@code shop} or {@code shop buy}
     * @return number of active timers removed across all players
     */
    public static int resetCooldown(String commandPath) {
        CooldownTarget target = cooldownTarget(commandPath);
        if (target == null) {
            return 0;
        }
        long now = System.nanoTime();
        Object cooldownOwner = target.registration().cooldownOwner();
        return removeMatching(key -> key.registration() == cooldownOwner
                && key.subcommand().equals(target.subcommand()), now);
    }

    /**
     * Resets every active cooldown timer of one player across all command paths.
     * <p>
     * The login name is matched after trimming and lowercasing. Null or blank input resets
     * nothing and never broadens to other players.
     *
     * @param username player login name matched case-insensitively after trimming
     * @return number of active timers removed, or {@code 0} when nothing was reset
     */
    public static int resetCooldowns(String username) {
        String identity = cooldownIdentity(username);
        return identity == null ? 0 : removeMatching(key -> key.identity().equals(identity), System.nanoTime());
    }

    /**
     * Resets every active cooldown timer of one player across all command paths.
     * <p>
     * A {@code null} player or a player without a login name resets nothing and never broadens
     * to other players.
     *
     * @param player player whose login name selects the timers
     * @return number of active timers removed, or {@code 0} when nothing was reset
     */
    public static int resetCooldowns(IsoPlayer player) {
        return player == null ? 0 : resetCooldowns(player.getUsername());
    }

    /**
     * Resets every active cooldown timer for all players and all command paths.
     *
     * @return number of active timers removed, or {@code 0} when no timer was active
     */
    public static int resetCooldowns() {
        return removeMatching(key -> true, System.nanoTime());
    }

    /**
     * Resolves a single target in the native help command before its word-only argument validation.
     *
     * @param input native help input, with or without the slash
     * @param source issuer of the request
     * @return help for a visible Avrix command, or {@code null} to leave the request to native help
     */
    public static String describeTargetedHelp(String input, CommandSource source) {
        if (input == null) {
            return null;
        }
        String trimmed = input.stripLeading();
        int start = trimmed.startsWith("/") ? 1 : 0;
        int end = start + "help".length();
        if (trimmed.length() <= end || !trimmed.regionMatches(true, start, "help", 0, 4)
                || !Character.isWhitespace(trimmed.charAt(end))) {
            return null;
        }
        String argument;
        try {
            CommandArgumentParser.Cursor cursor = new CommandArgumentParser.Cursor(trimmed, end);
            argument = cursor.next();
            if (argument == null || cursor.next() != null) {
                return null;
            }
        } catch (IllegalArgumentException ex) {
            LOGGER.debug("Leaving help arguments to native parsing", ex);
            return null;
        }
        if (CommandHelpPages.isPageNumber(argument)) {
            return null;
        }
        CommandDescriptor descriptor = getDescriptor(argument);
        if (descriptor == null || source == null || !hasNativeHelpAccess(source) || !canExecute(descriptor, source)) {
            return null;
        }
        String prefix = descriptor.prefix();
        if (!CommandPrefixes.isDefault(prefix) && !argument.regionMatches(true, 0, prefix, 0, prefix.length())
                && isVanillaCommand(argument)) {
            return null;
        }
        String label = descriptor.prefix() + descriptor.name();
        if (descriptor.description().isBlank()) {
            return descriptor.usage().isBlank() ? label : label + " : " + descriptor.usage();
        }
        String help = label + " : " + descriptor.description();
        return descriptor.usage().isBlank() ? help : help + " — " + descriptor.usage();
    }

    private static boolean hasNativeHelpAccess(CommandSource source) {
        UdpConnection connection = source.connection();
        if (connection == null) {
            return source.isConsole();
        }
        return PermissionsManager.hasCapability(
                connection.isCoopHost ? Roles.getDefaultForAdmin() : connection.getRole(), Capability.LoginOnServer);
    }

    private static String executeInvocation(String rawInput, CommandSource effectiveSource, Invocation invocation) {
        String[] args;
        try {
            if (invocation.invalidTrigger() != null) {
                throw invocation.invalidTrigger();
            }
            args = invocation.arguments().remaining().toArray(String[]::new);
        } catch (IllegalArgumentException ex) {
            CommandContext context = new CommandContext(
                    effectiveSource.senderName(), effectiveSource, effectiveSource.player(),
                    effectiveSource.connection(), rawInput, new String[0]
            );
            String message = CommandMessages.invalidSyntax(ex.getMessage());
            if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, rawInput.strip(), message, ex);
            }
            return message;
        }

        CommandRegistration registration = invocation.registration();

        CommandContext context = new CommandContext(
                effectiveSource.senderName(), effectiveSource, effectiveSource.player(),
                effectiveSource.connection(), rawInput, args
        );
        String senderName = effectiveSource.senderName();
        String senderIp = effectiveSource.address();
        String fullCommandPath = invocation.path();

        try {
            if (!registration.metadata().scope().allows(effectiveSource)) {
                String scopeMessage = CommandMessages.scope(registration.metadata().scope());
                if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                    EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, fullCommandPath, scopeMessage, null);
                }
                return scopeMessage;
            }

            if (!isAuthorized(effectiveSource,
                    registration.metadata().permissions(),
                    registration.metadata().capabilities())) {
                LOGGER.warn("Access denied for command '{}' issued by '{}' (IP: {})",
                        fullCommandPath, senderName, senderIp);
                String denialMessage = CommandMessages.noPermission();
                if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                    EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, fullCommandPath, denialMessage, null);
                }
                return denialMessage;
            }

            String subKey = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : null;
            SubcommandRegistration subcommand = subKey != null
                    ? registration.subcommands().byTrigger().get(subKey)
                    : null;
            if (subcommand != null) {
                fullCommandPath = fullCommandPath + " " + subcommand.name();
                Subcommand implementation = subcommand.subcommand();

                if (!isAuthorized(effectiveSource, implementation.permission(), implementation.capability())) {
                    LOGGER.warn("Access denied for subcommand '/{}' issued by '{}' (IP: {})",
                            fullCommandPath, senderName, senderIp);
                    String denialMessage = CommandMessages.noSubcommandPermission();
                    if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                        EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, fullCommandPath,
                                denialMessage, null);
                    }
                    return denialMessage;
                }

                if (effectiveSource.isPlayer() && implementation.cooldown() > 0) {
                    CooldownKey cooldownKey = new CooldownKey(
                            effectiveSource.identityKey(), registration.cooldownOwner(), subcommand.name()
                    );
                    long remainingMs = checkCooldown(
                            cooldownKey, implementation.cooldown(), implementation.cooldownUnit()
                    );
                    if (remainingMs > 0) {
                        String cooldownMessage = CommandMessages.subcommandCooldown(formatDuration(remainingMs));
                        if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                            EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, fullCommandPath,
                                    cooldownMessage, null);
                        }
                        return cooldownMessage;
                    }
                }
            } else if (effectiveSource.isPlayer() && registration.metadata().cooldown() > 0) {
                CooldownKey cooldownKey = new CooldownKey(
                        effectiveSource.identityKey(), registration.cooldownOwner(), ""
                );
                long remainingMs = checkCooldown(
                        cooldownKey, registration.metadata().cooldown(), registration.metadata().cooldownUnit()
                );
                if (remainingMs > 0) {
                    String cooldownMessage = CommandMessages.commandCooldown(formatDuration(remainingMs));
                    if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                        EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, fullCommandPath,
                                cooldownMessage, null);
                    }
                    return cooldownMessage;
                }
            }

            if (EventManager.hasListeners(AvrixEvents.COMMAND_EXECUTE)) {
                EventManager.publish(AvrixEvents.COMMAND_EXECUTE, context, fullCommandPath);
            }

            long startTime = System.nanoTime();
            String result = subcommand != null
                    ? subcommand.subcommand().execute(context.subContext(1))
                    : registration.command().execute(context);
            long elapsedMs = (System.nanoTime() - startTime) / 1_000_000L;
            String finalResponse = result != null ? result : CommandMessages.success();

            LOGGER.debug("Command '/{}' executed by '{}' in {} ms", fullCommandPath, senderName, elapsedMs);
            if (EventManager.hasListeners(AvrixEvents.COMMAND_SUCCESS)) {
                EventManager.publish(AvrixEvents.COMMAND_SUCCESS, context, fullCommandPath, finalResponse, elapsedMs);
            }
            return finalResponse;
        } catch (Exception ex) {
            String errorId = Long.toHexString(ERROR_SEQUENCE.incrementAndGet());
            LOGGER.error("Execution failed for command '/{}' issued by '{}' (IP: {}) [id: {}]",
                    fullCommandPath, senderName, senderIp, errorId, ex);

            String errorMessage = CommandMessages.internalError(errorId);
            if (EventManager.hasListeners(AvrixEvents.COMMAND_FAILURE)) {
                EventManager.publish(AvrixEvents.COMMAND_FAILURE, context, fullCommandPath, errorMessage, ex);
            }
            return errorMessage;
        }
    }

    private static void removeTriggers(
            Map<String, CommandRegistration> triggers, CommandRegistration registration
    ) {
        triggers.remove(registration.primaryTrigger(), registration);
        for (String alias : registration.aliases()) {
            triggers.remove(triggerKey(registration.prefix(), alias), registration);
        }
    }

    private static void removeMatching(Predicate<CommandRegistration> filter) {
        List<CommandRegistration> removed;
        synchronized (REGISTRY_LOCK) {
            removed = new ArrayList<>();
            for (Map.Entry<String, CommandRegistration> entry : WORKING_TRIGGERS.entrySet()) {
                CommandRegistration registration = entry.getValue();
                if (entry.getKey().equals(registration.primaryTrigger()) && filter.test(registration)) {
                    removed.add(registration);
                }
            }
            if (removed.isEmpty()) {
                return;
            }
            Set<Object> owners = new LinkedHashSet<>();
            for (CommandRegistration registration : removed) {
                removeTriggers(WORKING_TRIGGERS, registration);
                owners.add(registration.cooldownOwner());
            }
            COOLDOWNS.keySet().removeIf(key -> owners.contains(key.registration()));
            cachedRegistry = null;
        }
        removed.forEach(CommandManager::publishUnregistered);
    }

    private static void publishUnregistered(CommandRegistration registration) {
        if (EventManager.hasListeners(AvrixEvents.COMMAND_UNREGISTERED)) {
            EventManager.publish(AvrixEvents.COMMAND_UNREGISTERED, resolveDescriptor(registration.descriptor()));
        }
        LOGGER.debug("Unregistered command '{}{}'", registration.prefix(), registration.primaryName());
    }

    private static <T> void addPublicEntry(
            Map<String, T> target,
            Map<String, CommandRegistration> owners,
            CommandRegistration registration,
            String fullTrigger,
            String publicKey,
            T value
    ) {
        if (!owners.containsKey(publicKey)) {
            target.put(publicKey, value);
            owners.put(publicKey, registration);
            return;
        }

        if (owners.get(publicKey) == registration) {
            target.put(publicKey, value);
            return;
        }

        LOGGER.warn("Public command key '{}' collides between '{}' and '{}'; exposing the latter as '{}'",
                publicKey,
                owners.get(publicKey).command().getClass().getName(),
                registration.command().getClass().getName(),
                fullTrigger);

        if (!owners.containsKey(fullTrigger)) {
            target.put(fullTrigger, value);
            owners.put(fullTrigger, registration);
            return;
        }

        LOGGER.warn("Unable to expose command trigger '{}' without a key collision", fullTrigger);
    }

    private static Invocation resolveInvocation(String rawInput, boolean requirePrefix, boolean customPrefixOnly,
                                                boolean allowUnique) {
        if (rawInput == null || rawInput.isBlank()) {
            return null;
        }
        Registry snapshot = registry();
        String input = rawInput.strip();
        String prefix = CommandPrefixes.leadingPrefix(input, snapshot.prefixes());
        if (requirePrefix && (prefix == null || customPrefixOnly && CommandPrefixes.isDefault(prefix))) {
            return null;
        }
        Invocation invocation = resolvePrefixedInvocation(input, prefix, allowUnique, snapshot);
        return invocation != null ? invocation : resolvePrefixTokenInvocation(input, prefix, snapshot);
    }

    private static Invocation resolvePrefixedInvocation(String input, String prefix, boolean allowUnique,
                                                        Registry snapshot) {
        String commandInput = prefix == null ? input : input.substring(prefix.length()).stripLeading();
        CommandArgumentParser.Cursor cursor = new CommandArgumentParser.Cursor(commandInput);
        String token;
        IllegalArgumentException invalidTrigger = null;
        try {
            token = cursor.next();
        } catch (IllegalArgumentException ex) {
            invalidTrigger = ex;
            int end = 0;
            while (end < commandInput.length() && !Character.isWhitespace(commandInput.charAt(end))) {
                end++;
            }
            token = commandInput.substring(0, end);
        }
        String trigger = normalize(token);
        if (trigger.isEmpty()) {
            return null;
        }
        CommandRegistration registration = resolveRegistration(trigger, prefix, allowUnique, snapshot);
        if (registration == null || prefix == null && !CommandPrefixes.isDefault(registration.prefix())
                && isVanillaCommand(trigger)) {
            return null;
        }
        String triggerName = resolveTriggerName(prefix, trigger, registration);
        String path = publicTriggerKey(registration, triggerKey(registration.prefix(), triggerName),
                snapshot.triggers());
        return new Invocation(registration, path, cursor, invalidTrigger);
    }

    /**
     * Resolves an input whose leading prefix is itself a complete registered command token.
     *
     * @param input    stripped command input
     * @param prefix   active prefix matched at the start of the input
     * @param snapshot registry snapshot used for the lookup
     * @return invocation of the prefix token, or {@code null} if the token is not a registered command
     */
    private static Invocation resolvePrefixTokenInvocation(String input, String prefix, Registry snapshot) {
        if (prefix == null || input.length() < prefix.length()) {
            return null;
        }
        if (input.length() != prefix.length() && !Character.isWhitespace(input.charAt(prefix.length()))) {
            return null;
        }
        CommandRegistration registration = snapshot.triggers().get(prefix);
        if (registration == null) {
            return null;
        }
        String triggerName = prefix.substring(registration.prefix().length());
        String path = publicTriggerKey(registration, triggerKey(registration.prefix(), triggerName),
                snapshot.triggers());
        return new Invocation(registration, path,
                new CommandArgumentParser.Cursor(input, prefix.length()), null);
    }

    private static String triggerKey(String prefix, String name) {
        return prefix + name;
    }

    private static String publicTriggerKey(CommandRegistration registration, String fullTrigger,
                                           Map<String, CommandRegistration> triggers) {
        if (!CommandPrefixes.isDefault(registration.prefix())) {
            return fullTrigger;
        }
        String stripped = fullTrigger.substring(registration.prefix().length());
        return triggers.containsKey(stripped) ? fullTrigger : stripped;
    }

    private static CommandRegistration resolveRegistration(
            String triggerName, String typedPrefix, boolean allowUnique, Registry snapshot
    ) {
        Map<String, CommandRegistration> triggers = snapshot.triggers();
        if (typedPrefix != null) {
            CommandRegistration registration = triggers.get(triggerKey(typedPrefix, triggerName));
            if (registration != null || CommandPrefixes.isDefault(typedPrefix)) {
                return registration;
            }
            return triggers.get(triggerKey(
                    DEFAULT_PREFIX,
                    normalize(typedPrefix + triggerName)
            ));
        }

        CommandRegistration defaultRegistration = triggers.get(
                triggerKey(DEFAULT_PREFIX, triggerName)
        );
        if (defaultRegistration != null || !allowUnique) {
            return defaultRegistration;
        }
        return findUniqueRegistration(triggerName, snapshot);
    }

    private static CommandRegistration findRegistration(String commandIdentifier, Registry snapshot) {
        if (commandIdentifier == null) {
            return null;
        }
        String trimmed = commandIdentifier.strip();
        if (trimmed.isEmpty()) {
            return null;
        }

        String prefix = CommandPrefixes.leadingPrefix(trimmed, snapshot.prefixes());
        String name = normalize(prefix == null ? trimmed : trimmed.substring(prefix.length()));
        return resolveRegistration(name, prefix, true, snapshot);
    }

    /**
     * Rebuilds the trigger name when the active prefix differs from the registered prefix.
     *
     * @param typedPrefix  prefix matched at the start of the input, or {@code null} without a prefix
     * @param trigger      normalized command token
     * @param registration registration resolved for the token
     * @return trigger name relative to the registered prefix
     */
    private static String resolveTriggerName(String typedPrefix, String trigger,
                                             CommandRegistration registration) {
        if (typedPrefix == null || typedPrefix.equals(registration.prefix())) {
            return trigger;
        }
        String combined = triggerKey(typedPrefix, trigger);
        if (combined.startsWith(registration.prefix())) {
            return combined.substring(registration.prefix().length());
        }
        return normalize(combined);
    }

    /**
     * Resolves an unregister identifier against the mutable registry without building a snapshot
     * for exact trigger and default-prefix lookups.
     *
     * @param commandIdentifier primary name, alias, or prefixed trigger
     * @return matching registration, or {@code null} if the identifier does not designate a command
     */
    private static CommandRegistration resolveUnregisterTarget(String commandIdentifier) {
        if (commandIdentifier == null) {
            return null;
        }
        String trimmed = commandIdentifier.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (!containsWhitespace(trimmed)) {
            CommandRegistration exact = WORKING_TRIGGERS.get(trimmed.toLowerCase(Locale.ROOT));
            if (exact != null) {
                return exact;
            }
            if (trimmed.startsWith(DEFAULT_PREFIX) && !trimmed.startsWith(DEFAULT_PREFIX + DEFAULT_PREFIX)) {
                return null;
            }
            CommandRegistration defaultRegistration = WORKING_TRIGGERS.get(
                    triggerKey(DEFAULT_PREFIX, normalize(trimmed))
            );
            if (defaultRegistration != null) {
                return defaultRegistration;
            }
        }
        return findRegistration(trimmed, registry());
    }

    private static CommandRegistration findUniqueRegistration(String name, Registry snapshot) {
        return snapshot.uniqueNames().get(name);
    }

    private static SubcommandSnapshot snapshotSubcommands(Command command, Class<?> commandClass) {
        Map<String, Subcommand> canonical = new LinkedHashMap<>();
        Map<String, Set<String>> aliasCandidates = new LinkedHashMap<>();
        try {
            Map<String, Subcommand> declared = command.subcommands();
            if (declared == null) {
                return SubcommandSnapshot.EMPTY;
            }
            for (Map.Entry<String, Subcommand> entry : declared.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }

                String name = normalize(entry.getKey());
                if (name.isEmpty() || containsWhitespace(name)) {
                    LOGGER.warn("Ignoring invalid subcommand key '{}' in '{}'",
                            entry.getKey(), commandClass.getName());
                    continue;
                }
                if (canonical.containsKey(name)) {
                    LOGGER.warn("Duplicate subcommand name '{}' in '{}'; entry skipped",
                            name, commandClass.getName());
                    continue;
                }

                canonical.put(name, entry.getValue());
                Set<String> aliases = new LinkedHashSet<>();
                String[] declaredAliases = entry.getValue().aliases();
                if (declaredAliases != null) {
                    for (String rawAlias : declaredAliases) {
                        if (rawAlias == null || rawAlias.isBlank()) {
                            continue;
                        }
                        String alias = normalize(rawAlias);
                        if (alias.isEmpty() || alias.equals(name)) {
                            continue;
                        }
                        if (containsWhitespace(alias)) {
                            LOGGER.warn("Subcommand alias '{}' in '{}' contains whitespace; alias skipped",
                                    alias, commandClass.getName());
                            continue;
                        }
                        if (!aliases.add(alias)) {
                            continue;
                        }
                    }
                }
                aliasCandidates.put(name, aliases);
            }
        } catch (Exception ex) {
            LOGGER.error("Failed to snapshot subcommands for '{}'", commandClass.getName(), ex);
        }

        Map<String, SubcommandRegistration> byName = new LinkedHashMap<>();
        Map<String, SubcommandRegistration> byTrigger = new LinkedHashMap<>();
        for (Map.Entry<String, Subcommand> entry : canonical.entrySet()) {
            String name = entry.getKey();
            Set<String> aliases = new LinkedHashSet<>();
            for (String alias : aliasCandidates.getOrDefault(name, Collections.emptySet())) {
                if (canonical.containsKey(alias)) {
                    LOGGER.warn("Subcommand alias '{}' in '{}' conflicts with a subcommand name; alias skipped",
                            alias, commandClass.getName());
                    continue;
                }
                if (byTrigger.containsKey(alias)) {
                    LOGGER.warn("Subcommand alias '{}' in '{}' is already used; alias skipped",
                            alias, commandClass.getName());
                    continue;
                }
                aliases.add(alias);
            }

            SubcommandDescriptor descriptor;
            try {
                descriptor = buildSubcommandDescriptor(name, aliases, entry.getValue());
            } catch (Exception ex) {
                LOGGER.error("Failed to snapshot metadata for subcommand '{}' in '{}'",
                        name, commandClass.getName(), ex);
                continue;
            }

            SubcommandRegistration registration = new SubcommandRegistration(
                    name, aliases, entry.getValue(), descriptor
            );
            byName.put(name, registration);
            byTrigger.put(name, registration);
            for (String alias : aliases) {
                byTrigger.put(alias, registration);
            }
        }
        return new SubcommandSnapshot(byName, byTrigger);
    }

    private static CommandDescriptor buildDescriptor(CommandMetadata metadata,
                                                     String primaryName,
                                                     String prefix,
                                                     Set<String> aliases,
                                                     SubcommandSnapshot subcommands) {
        List<String> permissions = new ArrayList<>();
        for (String permission : metadata.permissions()) {
            if (permission != null && !permission.isBlank()) {
                permissions.add(permission.strip());
            }
        }

        List<Capability> capabilities = new ArrayList<>();
        for (Capability capability : metadata.capabilities()) {
            if (capability != null && capability != Capability.None) {
                capabilities.add(capability);
            }
        }

        Set<String> subcommandNames = new LinkedHashSet<>(subcommands.byName().keySet());
        Map<String, SubcommandDescriptor> subcommandDetails = new LinkedHashMap<>();
        for (SubcommandRegistration registration : subcommands.byName().values()) {
            subcommandDetails.put(registration.name(), registration.descriptor());
        }

        return new CommandDescriptor(
                primaryName,
                prefix,
                new LinkedHashSet<>(aliases),
                metadata.description(),
                metadata.usage(),
                metadata.scope(),
                permissions,
                capabilities,
                metadata.cooldown(),
                metadata.cooldownUnit(),
                subcommandNames,
                subcommandDetails
        );
    }

    private static SubcommandDescriptor buildSubcommandDescriptor(
            String name, Set<String> aliases, Subcommand subcommand
    ) {
        List<String> permissions = new ArrayList<>();
        String[] declaredPermissions = subcommand.permission();
        if (declaredPermissions != null) {
            for (String permission : declaredPermissions) {
                if (permission != null && !permission.isBlank()) {
                    permissions.add(permission.strip());
                }
            }
        }

        List<Capability> capabilities = new ArrayList<>();
        Capability[] declaredCapabilities = subcommand.capability();
        if (declaredCapabilities != null) {
            for (Capability capability : declaredCapabilities) {
                if (capability != null && capability != Capability.None) {
                    capabilities.add(capability);
                }
            }
        }

        return new SubcommandDescriptor(
                name,
                new LinkedHashSet<>(aliases),
                subcommand.description(),
                subcommand.usage(),
                permissions,
                capabilities,
                subcommand.cooldown(),
                subcommand.cooldownUnit()
        );
    }

    private static CommandDescriptor resolveDescriptor(CommandDescriptor descriptor) {
        boolean textDynamic = isDynamicText(descriptor.description()) || isDynamicText(descriptor.usage());
        Map<String, SubcommandDescriptor> details = descriptor.subcommandDetails();
        Map<String, SubcommandDescriptor> resolvedDetails = details;
        for (Map.Entry<String, SubcommandDescriptor> entry : details.entrySet()) {
            SubcommandDescriptor resolved = resolveSubcommandDescriptor(entry.getValue());
            if (resolved == entry.getValue()) {
                continue;
            }
            if (resolvedDetails == details) {
                resolvedDetails = new LinkedHashMap<>(details);
            }
            resolvedDetails.put(entry.getKey(), resolved);
        }
        if (!textDynamic && resolvedDetails == details) {
            return descriptor;
        }
        return new CommandDescriptor(
                descriptor.name(),
                descriptor.prefix(),
                descriptor.aliases(),
                resolveDisplayText(descriptor.description()),
                resolveDisplayText(descriptor.usage()),
                descriptor.scope(),
                descriptor.permissions(),
                descriptor.capabilities(),
                descriptor.cooldown(),
                descriptor.cooldownUnit(),
                descriptor.subcommands(),
                resolvedDetails
        );
    }

    private static SubcommandDescriptor resolveSubcommandDescriptor(SubcommandDescriptor descriptor) {
        if (!isDynamicText(descriptor.description()) && !isDynamicText(descriptor.usage())) {
            return descriptor;
        }
        return new SubcommandDescriptor(
                descriptor.name(),
                descriptor.aliases(),
                resolveDisplayText(descriptor.description()),
                resolveDisplayText(descriptor.usage()),
                descriptor.permissions(),
                descriptor.capabilities(),
                descriptor.cooldown(),
                descriptor.cooldownUnit()
        );
    }

    private static boolean isDynamicText(String text) {
        return text != null && text.startsWith("UI_");
    }

    private static String resolveDisplayText(String text) {
        if (text == null) {
            return "";
        }
        if (!text.startsWith("UI_")) {
            return text;
        }
        String translated = Translator.getTextOrNull(text);
        return translated != null ? translated : text;
    }

    private static boolean isAuthorized(CommandSource source, List<String> permissions,
                                        List<Capability> capabilities) {
        if (!source.isPlayer()) {
            return true;
        }

        IsoPlayer player = source.player();
        if (player == null) {
            return false;
        }

        boolean constrained = false;
        for (String permission : permissions) {
            if (permission != null && !permission.isBlank()) {
                constrained = true;
                if (source.type() == CommandSource.Type.PLAYER
                        && PermissionsManager.hasPermission(player, permission)) {
                    return true;
                }
            }
        }
        for (Capability capability : capabilities) {
            if (capability != null && capability != Capability.None) {
                constrained = true;
                if (PermissionsManager.hasCapability(player, capability)) {
                    return true;
                }
            }
        }
        return !constrained;
    }

    private static boolean isAuthorized(CommandSource source, String[] permissions, Capability[] capabilities) {
        return isAuthorized(source,
                permissions == null || permissions.length == 0
                        ? List.<String>of() : Arrays.asList(permissions),
                capabilities == null || capabilities.length == 0
                        ? List.<Capability>of() : Arrays.asList(capabilities));
    }

    private static long checkCooldown(CooldownKey key, long duration, TimeUnit unit) {
        if (unit == null || duration <= 0) {
            return 0L;
        }

        long now = System.nanoTime();
        long durationNanos = unit.toNanos(duration);
        long[] remaining = new long[1];

        COOLDOWNS.compute(key, (ignored, expiresAt) -> {
            if (expiresAt != null && expiresAt > now) {
                remaining[0] = TimeUnit.NANOSECONDS.toMillis(expiresAt - now);
                return expiresAt;
            }

            long next;
            try {
                next = Math.addExact(now, durationNanos);
            } catch (ArithmeticException ignoredOverflow) {
                next = Long.MAX_VALUE;
            }
            if (next < now) {
                next = Long.MAX_VALUE;
            }
            remaining[0] = 0L;
            return next;
        });

        if (COOLDOWNS.size() > COOLDOWN_PRUNE_THRESHOLD) {
            pruneCooldownsThrottled(now);
        }
        return remaining[0];
    }

    /**
     * Runs the full cooldown scan at most once per second while the map stays over the threshold.
     * A single lock-free CAS keeps dispatch free of new locking even under heavy online load.
     *
     * @param now current {@link System#nanoTime()} captured by the caller
     */
    private static void pruneCooldownsThrottled(long now) {
        long previous = LAST_COOLDOWN_PRUNE.get();
        if (previous != 0L && now - previous < COOLDOWN_PRUNE_INTERVAL_NANOS) {
            return;
        }
        if (LAST_COOLDOWN_PRUNE.compareAndSet(previous, now)) {
            pruneCooldowns(now);
        }
    }

    private static void pruneCooldowns(long now) {
        COOLDOWNS.entrySet().removeIf(entry -> entry.getValue() <= now);
    }

    /**
     * Removes one identity-restricted timer in constant time.
     *
     * @param commandPath path that identifies the command and optional subcommand
     * @param identity    normalized player identity, or {@code null} for invalid input
     * @return {@code 1} when an active timer was removed, otherwise {@code 0}
     */
    private static int removeCooldown(String commandPath, String identity) {
        long now = System.nanoTime();
        CooldownTarget target = cooldownTarget(commandPath);
        if (target == null || identity == null) {
            return 0;
        }
        Long expiresAt = COOLDOWNS.remove(
                new CooldownKey(identity, target.registration().cooldownOwner(), target.subcommand())
        );
        return expiresAt != null && expiresAt > now ? 1 : 0;
    }

    /**
     * Removes every matching timer in one weak-consistency pass, keeping newer concurrent timers.
     *
     * @param filter selects the keys to reset
     * @param now    current {@link System#nanoTime()} captured once by the caller
     * @return number of active timers removed
     */
    private static int removeMatching(Predicate<CooldownKey> filter, long now) {
        int removed = 0;
        for (Map.Entry<CooldownKey, Long> entry : COOLDOWNS.entrySet()) {
            CooldownKey key = entry.getKey();
            Long expiresAt = entry.getValue();
            if (filter.test(key) && COOLDOWNS.remove(key, expiresAt) && expiresAt > now) {
                removed++;
            }
        }
        return removed;
    }

    /**
     * Resolves a command path to a registration and its canonical subcommand name.
     *
     * @param commandPath root command with an optional subcommand
     * @return resolved target, or {@code null} when the path is invalid, unknown or ambiguous
     */
    private static CooldownTarget cooldownTarget(String commandPath) {
        if (commandPath == null) {
            return null;
        }
        String[] tokens = commandPath.strip().split("\\s+", 3);
        if (tokens.length == 0 || tokens.length > 2 || tokens[0].isEmpty()) {
            return null;
        }
        CommandRegistration registration = findRegistration(tokens[0], registry());
        if (registration == null) {
            return null;
        }
        if (tokens.length == 1) {
            return new CooldownTarget(registration, "");
        }
        SubcommandRegistration subcommand = registration.subcommands().byTrigger().get(normalize(tokens[1]));
        return subcommand == null ? null : new CooldownTarget(registration, subcommand.name());
    }

    /**
     * Normalizes a player login name the same way as {@link CommandSource#identityKey()}.
     *
     * @param username raw login name
     * @return trimmed lowercase identity, or {@code null} when the name is null or blank
     */
    private static String cooldownIdentity(String username) {
        if (username == null) {
            return null;
        }
        String stripped = username.strip();
        return stripped.isEmpty() ? null : stripped.toLowerCase(Locale.ROOT);
    }

    private static void clearCooldowns(CommandRegistration registration) {
        COOLDOWNS.keySet().removeIf(key -> key.registration() == registration.cooldownOwner());
    }

    private static String validateName(String rawName, String label, Class<?> commandClass) {
        String normalized = normalize(rawName);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(label + " cannot be blank in class: " + commandClass.getName());
        }
        if (containsWhitespace(normalized)) {
            throw new IllegalArgumentException(label + " cannot contain whitespace in class: "
                    + commandClass.getName());
        }
        return normalized;
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isVanillaCommand(String commandName) {
        try {
            return CommandBase.findCommandCls(commandName) != null;
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to check vanilla command conflict for '/{}'", commandName, ex);
            return false;
        }
    }

    private static String normalize(String input) {
        if (input == null) {
            return "";
        }
        String stripped = input.strip();
        if (stripped.startsWith("/")) {
            stripped = stripped.substring(1).stripLeading();
        }
        return stripped.toLowerCase(Locale.ROOT);
    }

    private static String formatDuration(long millis) {
        long seconds = (millis / 1000) % 60;
        long minutes = (millis / (1000 * 60)) % 60;
        long hours = (millis / (1000 * 60 * 60));

        if (hours > 0) {
            return "%dh %dm".formatted(hours, minutes);
        }
        if (minutes > 0) {
            return "%dm %ds".formatted(minutes, seconds);
        }
        return "%ds".formatted(Math.max(1, seconds));
    }

    private record CommandRegistration(
            Command command,
            CommandMetadata metadata,
            String primaryName,
            String prefix,
            Set<String> aliases,
            Object owner,
            SubcommandSnapshot subcommands,
            Object cooldownOwner
    ) {
        private CommandRegistration {
            Objects.requireNonNull(command, "command cannot be null");
            Objects.requireNonNull(metadata, "metadata cannot be null");
            Objects.requireNonNull(primaryName, "primaryName cannot be null");
            Objects.requireNonNull(prefix, "prefix cannot be null");
            aliases = aliases != null ? Set.copyOf(aliases) : Collections.emptySet();
            subcommands = subcommands != null ? subcommands : SubcommandSnapshot.EMPTY;
        }

        private String primaryTrigger() {
            return triggerKey(prefix, primaryName);
        }

        private CommandDescriptor descriptor() {
            return buildDescriptor(metadata, primaryName, prefix, aliases, subcommands);
        }
    }

    private record SubcommandRegistration(
            String name,
            Set<String> aliases,
            Subcommand subcommand,
            SubcommandDescriptor descriptor
    ) {
        private SubcommandRegistration {
            Objects.requireNonNull(name, "name cannot be null");
            Objects.requireNonNull(subcommand, "subcommand cannot be null");
            Objects.requireNonNull(descriptor, "descriptor cannot be null");
            aliases = aliases != null
                    ? Collections.unmodifiableSet(new LinkedHashSet<>(aliases))
                    : Collections.emptySet();
        }
    }

    private record SubcommandSnapshot(
            Map<String, SubcommandRegistration> byName,
            Map<String, SubcommandRegistration> byTrigger
    ) {
        private static final SubcommandSnapshot EMPTY = new SubcommandSnapshot(
                Collections.emptyMap(),
                Collections.emptyMap()
        );

        private SubcommandSnapshot {
            byName = byName != null
                    ? Collections.unmodifiableMap(new LinkedHashMap<>(byName))
                    : Collections.emptyMap();
            byTrigger = byTrigger != null
                    ? Collections.unmodifiableMap(new LinkedHashMap<>(byTrigger))
                    : Collections.emptyMap();
        }
    }

    private static final class Registry {

        private final Map<String, CommandRegistration> triggers;
        private final Set<String> prefixes;
        private final Map<String, CommandRegistration> uniqueNames;
        private final Map<CommandRegistration, CommandDescriptor> rawDescriptors = new IdentityHashMap<>();
        private volatile Map<String, Command> commands;
        private volatile Map<String, Command> primaryCommands;
        private volatile List<CommandRegistration> sortedPrimary;
        private volatile Map<String, CommandRegistration> publicPrimaryRegistrations;
        private volatile Collection<CommandDescriptor> helpDescriptors;

        private Registry(Map<String, CommandRegistration> triggers) {
            this.triggers = Map.copyOf(triggers);
            this.prefixes = activePrefixes(triggers);
            this.uniqueNames = uniqueNames(triggers);
        }

        private Map<String, CommandRegistration> triggers() {
            return triggers;
        }

        private Set<String> prefixes() {
            return prefixes;
        }

        private Map<String, CommandRegistration> uniqueNames() {
            return uniqueNames;
        }

        private CommandDescriptor rawDescriptor(CommandRegistration registration) {
            synchronized (rawDescriptors) {
                CommandDescriptor descriptor = rawDescriptors.get(registration);
                if (descriptor == null) {
                    descriptor = registration.descriptor();
                    rawDescriptors.put(registration, descriptor);
                }
                return descriptor;
            }
        }

        private Map<String, Command> commands() {
            Map<String, Command> current = commands;
            if (current == null) {
                synchronized (this) {
                    current = commands;
                    if (current == null) {
                        current = buildCommands();
                        commands = current;
                    }
                }
            }
            return current;
        }

        private Map<String, Command> primaryCommands() {
            Map<String, Command> current = primaryCommands;
            if (current == null) {
                synchronized (this) {
                    current = primaryCommands;
                    if (current == null) {
                        Map<String, Command> derived = new LinkedHashMap<>();
                        for (Map.Entry<String, CommandRegistration> entry
                                : publicPrimaryRegistrations().entrySet()) {
                            derived.put(entry.getKey(), entry.getValue().command());
                        }
                        current = Collections.unmodifiableMap(derived);
                        primaryCommands = current;
                    }
                }
            }
            return current;
        }

        private Map<String, CommandRegistration> publicPrimaryRegistrations() {
            Map<String, CommandRegistration> current = publicPrimaryRegistrations;
            if (current == null) {
                synchronized (this) {
                    current = publicPrimaryRegistrations;
                    if (current == null) {
                        current = buildPublicPrimaryRegistrations();
                        publicPrimaryRegistrations = current;
                    }
                }
            }
            return current;
        }

        private Collection<CommandDescriptor> helpDescriptors() {
            Collection<CommandDescriptor> current = helpDescriptors;
            if (current == null) {
                synchronized (this) {
                    current = helpDescriptors;
                    if (current == null) {
                        List<CommandDescriptor> descriptors =
                                new ArrayList<>(publicPrimaryRegistrations().size());
                        for (CommandRegistration registration : publicPrimaryRegistrations().values()) {
                            descriptors.add(rawDescriptor(registration));
                        }
                        current = List.copyOf(descriptors);
                        helpDescriptors = current;
                    }
                }
            }
            return current;
        }

        private Map<String, Command> buildCommands() {
            Map<String, Command> result = new TreeMap<>();
            Map<String, CommandRegistration> owners = new LinkedHashMap<>();
            List<Map.Entry<String, CommandRegistration>> entries = new ArrayList<>(triggers.entrySet());
            entries.sort((left, right) -> left.getKey().compareTo(right.getKey()));
            for (Map.Entry<String, CommandRegistration> entry : entries) {
                CommandRegistration registration = entry.getValue();
                addPublicEntry(
                        result,
                        owners,
                        registration,
                        entry.getKey(),
                        publicTriggerKey(registration, entry.getKey(), triggers),
                        registration.command()
                );
            }
            return Collections.unmodifiableMap(result);
        }

        private Map<String, CommandRegistration> buildPublicPrimaryRegistrations() {
            Map<String, CommandRegistration> result = new TreeMap<>();
            Map<String, CommandRegistration> owners = new LinkedHashMap<>();
            for (CommandRegistration registration : sortedPrimary()) {
                addPublicEntry(
                        result,
                        owners,
                        registration,
                        registration.primaryTrigger(),
                        publicTriggerKey(registration, registration.primaryTrigger(), triggers),
                        registration
                );
            }
            return Collections.unmodifiableMap(result);
        }

        private List<CommandRegistration> sortedPrimary() {
            List<CommandRegistration> current = sortedPrimary;
            if (current == null) {
                synchronized (this) {
                    current = sortedPrimary;
                    if (current == null) {
                        current = triggers.entrySet().stream()
                                .filter(entry -> entry.getKey().equals(entry.getValue().primaryTrigger()))
                                .sorted(Map.Entry.comparingByKey())
                                .map(Map.Entry::getValue)
                                .toList();
                        sortedPrimary = current;
                    }
                }
            }
            return current;
        }

        private static Set<String> activePrefixes(Map<String, CommandRegistration> triggers) {
            Set<String> prefixes = new LinkedHashSet<>();
            prefixes.add(DEFAULT_PREFIX);
            triggers.values().forEach(registration -> prefixes.add(registration.prefix()));
            return Set.copyOf(prefixes);
        }

        private static Map<String, CommandRegistration> uniqueNames(Map<String, CommandRegistration> triggers) {
            Map<String, CommandRegistration> unique = new HashMap<>();
            Set<String> ambiguous = new HashSet<>();
            for (Map.Entry<String, CommandRegistration> entry : triggers.entrySet()) {
                CommandRegistration registration = entry.getValue();
                if (!entry.getKey().equals(registration.primaryTrigger())) {
                    continue;
                }
                addUniqueName(unique, ambiguous, registration.primaryName(), registration);
                for (String alias : registration.aliases()) {
                    addUniqueName(unique, ambiguous, alias, registration);
                }
            }
            return Map.copyOf(unique);
        }

        private static void addUniqueName(Map<String, CommandRegistration> unique, Set<String> ambiguous,
                                          String name, CommandRegistration registration) {
            if (ambiguous.contains(name)) {
                return;
            }
            CommandRegistration existing = unique.get(name);
            if (existing == null) {
                unique.put(name, registration);
            } else if (existing != registration) {
                unique.remove(name);
                ambiguous.add(name);
            }
        }
    }

    private record Invocation(CommandRegistration registration, String path, CommandArgumentParser.Cursor arguments,
                              IllegalArgumentException invalidTrigger) {
    }

    private record CooldownKey(String identity, Object registration, String subcommand) {
    }

    /**
     * Registration and canonical subcommand name resolved from a reset command path.
     */
    private record CooldownTarget(CommandRegistration registration, String subcommand) {
    }
}
