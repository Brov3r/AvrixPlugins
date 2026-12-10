package com.avrix.api.commands;

import com.avrix.api.events.EventManager;
import com.avrix.api.events.ServerEvents;
import com.avrix.api.permissions.PermissionsManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.commands.CommandBase;
import zombie.core.Translator;
import zombie.core.raknet.UdpConnection;

import java.util.ArrayList;
import java.util.Collections;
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

    private static final Map<String, CommandRegistration> COMMAND_REGISTRY = new ConcurrentHashMap<>();
    private static final Map<Object, Set<CommandRegistration>> OWNED_COMMANDS = new ConcurrentHashMap<>();
    private static final Map<CooldownKey, Long> COOLDOWNS = new ConcurrentHashMap<>();
    private static final AtomicLong ERROR_SEQUENCE = new AtomicLong();

    private CommandManager() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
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
        return CommandPrefixes.registered();
    }

    /**
     * Finds the longest active command prefix at the beginning of the input.
     *
     * @param input raw command input
     * @return matched prefix or {@code null} if the input has no command prefix
     */
    public static String getLeadingPrefix(String input) {
        return CommandPrefixes.leadingPrefix(input);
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
        if (rawInput == null || rawInput.isBlank()) {
            return false;
        }

        String trimmedInput = rawInput.strip();
        String prefix = CommandPrefixes.leadingPrefix(trimmedInput);
        if (prefix == null) {
            return false;
        }

        String commandInput = trimmedInput.substring(prefix.length()).stripLeading();
        if (commandInput.isEmpty()) {
            return false;
        }

        String triggerName = firstTriggerName(commandInput);
        if (triggerName.isEmpty()) {
            return false;
        }
        if (COMMAND_REGISTRY.containsKey(triggerKey(prefix, triggerName))) {
            return true;
        }
        return !CommandPrefixes.isDefault(prefix)
                && COMMAND_REGISTRY.containsKey(
                        triggerKey(DEFAULT_PREFIX, normalize(prefix + triggerName)));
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
        Map<String, Command> result = new TreeMap<>();
        Map<String, CommandRegistration> owners = new LinkedHashMap<>();
        for (Map.Entry<String, CommandRegistration> entry : sortedRegistryEntries()) {
            CommandRegistration registration = entry.getValue();
            addPublicEntry(
                    result,
                    owners,
                    registration,
                    entry.getKey(),
                    publicTriggerKey(registration, entry.getKey()),
                    registration.command()
            );
        }
        return Collections.unmodifiableMap(result);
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
        Map<String, Command> result = new TreeMap<>();
        Map<String, CommandRegistration> owners = new LinkedHashMap<>();
        for (CommandRegistration registration : sortedRegistrations()) {
            addPublicEntry(
                    result,
                    owners,
                    registration,
                    registration.primaryTrigger(),
                    publicTriggerKey(registration, registration.primaryTrigger()),
                    registration.command()
            );
        }
        return Collections.unmodifiableMap(result);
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
        Map<String, CommandDescriptor> result = new TreeMap<>();
        Map<String, CommandRegistration> owners = new LinkedHashMap<>();
        for (CommandRegistration registration : sortedRegistrations()) {
            addPublicEntry(
                    result,
                    owners,
                    registration,
                    registration.primaryTrigger(),
                    publicTriggerKey(registration, registration.primaryTrigger()),
                    registration.descriptor()
            );
        }
        return Collections.unmodifiableMap(result);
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
        CommandRegistration registration = findRegistration(commandIdentifier);
        return registration != null ? registration.descriptor() : null;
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

        CommandContext context = new CommandContext(
                source.senderName(), source, source.player(), source.connection(), "", new String[0]
        );
        return isAuthorized(
                context,
                descriptor.permissions().toArray(String[]::new),
                descriptor.capabilities().toArray(Capability[]::new)
        );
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
     * Primary-name conflicts with a different command class are rejected and logged.
     * Alias conflicts are skipped. Re-registering a command of the same class, name, and prefix
     * replaces the previous instance, which makes plugin reloads predictable.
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

        CommandRegistration previous = COMMAND_REGISTRY.get(primaryTrigger);
        if (previous != null && !isSameCommandType(previous, command)) {
            LOGGER.warn("Command '{}{}' from '{}' is already registered by '{}'; registration skipped",
                    prefix, primaryName, commandClass.getName(), previous.command().getClass().getName());
            return;
        }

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
            if (!aliases.add(alias)) {
                continue;
            }

            CommandRegistration aliasOwner = COMMAND_REGISTRY.get(triggerKey(prefix, alias));
            if (aliasOwner != null && aliasOwner != previous && !isSameCommandType(aliasOwner, command)) {
                LOGGER.warn("Alias '{}{}' from '{}' is already used by '{}'; alias skipped",
                        prefix, alias, commandClass.getName(), aliasOwner.command().getClass().getName());
                aliases.remove(alias);
                continue;
            }

            if (!metadata.overrideVanilla() && defaultPrefix && isVanillaCommand(alias)) {
                LOGGER.warn("Alias '{}{}' from '{}' conflicts with a vanilla Project Zomboid command; alias skipped",
                        prefix, alias, commandClass.getName());
                aliases.remove(alias);
            }
        }

        SubcommandSnapshot subcommands = snapshotSubcommands(command, commandClass);
        CommandRegistration registration = new CommandRegistration(
                command, metadata, primaryName, prefix, aliases, owner, subcommands
        );

        if (previous != null) {
            removeRegistration(previous, false);
        }

        CommandPrefixes.add(prefix);

        COMMAND_REGISTRY.put(primaryTrigger, registration);
        for (String alias : aliases) {
            COMMAND_REGISTRY.put(triggerKey(prefix, alias), registration);
        }

        if (owner != null) {
            OWNED_COMMANDS
                    .computeIfAbsent(owner, ignored -> ConcurrentHashMap.newKeySet())
                    .add(registration);
        }

        LOGGER.debug("Registered command '{}{}' [owner: {}, scope: {}, aliases: {}, subcommands: {}]",
                prefix, primaryName, owner, metadata.scope(), aliases, subcommands.byName().keySet());
        EventManager.invoke(ServerEvents.COMMAND_REGISTERED, registration.descriptor());
    }

    /**
     * Unregisters a command by primary name, alias, or prefixed trigger.
     *
     * @param commandIdentifier primary name, alias, or prefixed trigger
     */
    public static void unregister(String commandIdentifier) {
        CommandRegistration registration = findRegistration(commandIdentifier);
        if (registration != null) {
            removeRegistration(registration, true);
        }
    }

    /**
     * Unregisters a specific command instance.
     *
     * @param command command instance
     */
    public static void unregister(Command command) {
        if (command == null) {
            return;
        }

        for (CommandRegistration registration : new LinkedHashSet<>(COMMAND_REGISTRY.values())) {
            if (registration.command() == command) {
                removeRegistration(registration, true);
            }
        }
    }

    /**
     * Unregisters every command associated with the given owner token.
     *
     * @param owner owner token
     */
    public static void unregisterAll(Object owner) {
        if (owner == null) {
            return;
        }

        Set<CommandRegistration> registrations = OWNED_COMMANDS.remove(owner);
        if (registrations == null) {
            return;
        }
        for (CommandRegistration registration : new ArrayList<>(registrations)) {
            removeRegistration(registration, true);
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
        if (rawInput == null || rawInput.isBlank()) {
            return null;
        }

        CommandSource effectiveSource = source != null ? source : CommandSource.serverConsole();
        String trimmedInput = rawInput.strip();
        String typedPrefix = CommandPrefixes.leadingPrefix(trimmedInput);
        String commandInput = typedPrefix == null
                ? trimmedInput
                : trimmedInput.substring(typedPrefix.length()).stripLeading();

        List<String> tokens;
        try {
            tokens = CommandArgumentParser.parseTokens(commandInput);
        } catch (IllegalArgumentException ex) {
            CommandContext context = new CommandContext(
                    effectiveSource.senderName(), effectiveSource, effectiveSource.player(),
                    effectiveSource.connection(), rawInput, new String[0]
            );
            String message = CommandMessages.invalidSyntax(ex.getMessage());
            EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, trimmedInput, message, ex);
            return message;
        }

        if (tokens.isEmpty()) {
            return null;
        }

        String triggerName = normalize(tokens.getFirst());
        CommandRegistration registration = resolveRegistration(triggerName, typedPrefix, effectiveSource);
        if (registration == null) {
            LOGGER.debug("Command '{}' is not registered in Avrix API. Delegating to vanilla engine.",
                    trimmedInput);
            return null;
        }

        String[] args = tokens.size() > 1
                ? tokens.subList(1, tokens.size()).toArray(String[]::new)
                : new String[0];

        CommandContext context = new CommandContext(
                effectiveSource.senderName(), effectiveSource, effectiveSource.player(),
                effectiveSource.connection(), rawInput, args
        );
        String senderName = effectiveSource.senderName();
        String senderIp = effectiveSource.address();
        String fullCommandPath = publicTriggerKey(registration, triggerKey(registration.prefix(), triggerName));

        try {
            if (!registration.metadata().scope().allows(effectiveSource)) {
                String scopeMessage = CommandMessages.scope(registration.metadata().scope());
                EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, fullCommandPath, scopeMessage, null);
                return scopeMessage;
            }

            if (!isAuthorized(context,
                    registration.metadata().permissions().toArray(String[]::new),
                    registration.metadata().capabilities().toArray(Capability[]::new))) {
                LOGGER.warn("Access denied for command '{}' issued by '{}' (IP: {})",
                        fullCommandPath, senderName, senderIp);
                String denialMessage = CommandMessages.noPermission();
                EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, fullCommandPath, denialMessage, null);
                return denialMessage;
            }

            String subKey = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : null;
            SubcommandRegistration subcommand = subKey != null
                    ? registration.subcommands().byTrigger().get(subKey)
                    : null;
            if (subcommand != null) {
                fullCommandPath = fullCommandPath + " " + subcommand.name();
                Subcommand implementation = subcommand.subcommand();

                if (!isAuthorized(context, implementation.permission(), implementation.capability())) {
                    LOGGER.warn("Access denied for subcommand '/{}' issued by '{}' (IP: {})",
                            fullCommandPath, senderName, senderIp);
                    String denialMessage = CommandMessages.noSubcommandPermission();
                    EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, fullCommandPath, denialMessage, null);
                    return denialMessage;
                }

                if (effectiveSource.isPlayer() && implementation.cooldown() > 0) {
                    CooldownKey cooldownKey = new CooldownKey(
                            effectiveSource.identityKey(),
                            registration.primaryTrigger() + "." + subcommand.name()
                    );
                    long remainingMs = checkCooldown(
                            cooldownKey, implementation.cooldown(), implementation.cooldownUnit()
                    );
                    if (remainingMs > 0) {
                        String cooldownMessage = CommandMessages.subcommandCooldown(formatDuration(remainingMs));
                        EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, fullCommandPath,
                                cooldownMessage, null);
                        return cooldownMessage;
                    }
                }
            } else if (effectiveSource.isPlayer() && registration.metadata().cooldown() > 0) {
                CooldownKey cooldownKey = new CooldownKey(
                        effectiveSource.identityKey(),
                        registration.primaryTrigger()
                );
                long remainingMs = checkCooldown(
                        cooldownKey, registration.metadata().cooldown(), registration.metadata().cooldownUnit()
                );
                if (remainingMs > 0) {
                    String cooldownMessage = CommandMessages.commandCooldown(formatDuration(remainingMs));
                    EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, fullCommandPath,
                            cooldownMessage, null);
                    return cooldownMessage;
                }
            }

            EventManager.invoke(ServerEvents.COMMAND_EXECUTE, context, fullCommandPath);

            long startTime = System.nanoTime();
            String result = subcommand != null
                    ? subcommand.subcommand().execute(context.subContext(1))
                    : registration.command().execute(context);
            long elapsedMs = (System.nanoTime() - startTime) / 1_000_000L;
            String finalResponse = result != null ? result : CommandMessages.success();

            LOGGER.debug("Command '/{}' executed by '{}' in {} ms", fullCommandPath, senderName, elapsedMs);
            EventManager.invoke(ServerEvents.COMMAND_SUCCESS, context, fullCommandPath, finalResponse, elapsedMs);
            return finalResponse;
        } catch (Exception ex) {
            String errorId = Long.toHexString(ERROR_SEQUENCE.incrementAndGet());
            LOGGER.error("Execution failed for command '/{}' issued by '{}' (IP: {}) [id: {}]",
                    fullCommandPath, senderName, senderIp, errorId, ex);

            String errorMessage = CommandMessages.internalError(errorId);
            EventManager.invoke(ServerEvents.COMMAND_FAILURE, context, fullCommandPath, errorMessage, ex);
            return errorMessage;
        }
    }

    private static CommandRegistration removeRegistration(CommandRegistration registration, boolean fireEvent) {
        if (registration == null) {
            return null;
        }

        COMMAND_REGISTRY.remove(registration.primaryTrigger(), registration);
        for (String alias : registration.aliases()) {
            COMMAND_REGISTRY.remove(triggerKey(registration.prefix(), alias), registration);
        }

        removeFromOwner(registration);
        clearCooldowns(registration);
        CommandPrefixes.remove(registration.prefix());

        if (fireEvent) {
            EventManager.invoke(ServerEvents.COMMAND_UNREGISTERED, registration.descriptor());
        }
        LOGGER.debug("Unregistered command '{}{}'", registration.prefix(), registration.primaryName());
        return registration;
    }

    private static void removeFromOwner(CommandRegistration registration) {
        Object owner = registration.owner();
        if (owner == null) {
            return;
        }

        Set<CommandRegistration> owned = OWNED_COMMANDS.get(owner);
        if (owned != null) {
            owned.remove(registration);
            if (owned.isEmpty()) {
                OWNED_COMMANDS.remove(owner, owned);
            }
        }
    }

    private static boolean isSameCommandType(CommandRegistration registration, Command command) {
        return registration.command().getClass() == command.getClass();
    }

    private static Set<CommandRegistration> uniqueRegistrations() {
        return new LinkedHashSet<>(COMMAND_REGISTRY.values());
    }

    private static List<CommandRegistration> sortedRegistrations() {
        List<CommandRegistration> registrations = new ArrayList<>(uniqueRegistrations());
        registrations.sort((left, right) -> left.primaryTrigger().compareTo(right.primaryTrigger()));
        return registrations;
    }

    private static List<Map.Entry<String, CommandRegistration>> sortedRegistryEntries() {
        List<Map.Entry<String, CommandRegistration>> entries = new ArrayList<>(COMMAND_REGISTRY.entrySet());
        entries.sort((left, right) -> left.getKey().compareTo(right.getKey()));
        return entries;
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

    private static String firstTriggerName(String commandInput) {
        try {
            List<String> tokens = CommandArgumentParser.parseTokens(commandInput);
            if (!tokens.isEmpty()) {
                return normalize(tokens.getFirst());
            }
        } catch (IllegalArgumentException ignored) {
            // A registered command must still receive the syntax error from the dispatcher instead of
            // falling through to chat when its arguments contain malformed quoting.
        }

        int end = 0;
        while (end < commandInput.length() && !Character.isWhitespace(commandInput.charAt(end))) {
            end++;
        }
        return normalize(commandInput.substring(0, end));
    }

    private static String triggerKey(String prefix, String name) {
        return prefix + name;
    }

    private static String publicTriggerKey(CommandRegistration registration, String fullTrigger) {
        return CommandPrefixes.isDefault(registration.prefix())
                ? fullTrigger.substring(registration.prefix().length())
                : fullTrigger;
    }

    private static CommandRegistration resolveRegistration(
            String triggerName, String typedPrefix, CommandSource source
    ) {
        if (typedPrefix != null) {
            CommandRegistration registration = COMMAND_REGISTRY.get(triggerKey(typedPrefix, triggerName));
            if (registration != null || CommandPrefixes.isDefault(typedPrefix)) {
                return registration;
            }
            return COMMAND_REGISTRY.get(triggerKey(
                    DEFAULT_PREFIX,
                    normalize(typedPrefix + triggerName)
            ));
        }

        CommandRegistration defaultRegistration = COMMAND_REGISTRY.get(
                triggerKey(DEFAULT_PREFIX, triggerName)
        );
        if (defaultRegistration != null || source.isPlayer()) {
            return defaultRegistration;
        }
        return findUniqueRegistration(triggerName);
    }

    private static CommandRegistration findRegistration(String commandIdentifier) {
        if (commandIdentifier == null) {
            return null;
        }
        String trimmed = commandIdentifier.strip();
        if (trimmed.isEmpty()) {
            return null;
        }

        String prefix = CommandPrefixes.leadingPrefix(trimmed);
        if (prefix != null) {
            CommandRegistration registration = COMMAND_REGISTRY.get(triggerKey(
                    prefix,
                    normalize(trimmed.substring(prefix.length()))
            ));
            if (registration != null || CommandPrefixes.isDefault(prefix)) {
                return registration;
            }
            return COMMAND_REGISTRY.get(triggerKey(DEFAULT_PREFIX, normalize(trimmed)));
        }

        String name = normalize(trimmed);
        CommandRegistration defaultRegistration = COMMAND_REGISTRY.get(
                triggerKey(DEFAULT_PREFIX, name)
        );
        if (defaultRegistration != null) {
            return defaultRegistration;
        }
        return findUniqueRegistration(name);
    }

    private static CommandRegistration findUniqueRegistration(String name) {
        CommandRegistration found = null;
        for (CommandRegistration registration : uniqueRegistrations()) {
            boolean matches = registration.primaryName().equals(name)
                    || registration.aliases().contains(name);
            if (!matches) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = registration;
        }
        return found;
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
                resolveDisplayText(metadata.description()),
                resolveDisplayText(metadata.usage()),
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
                resolveDisplayText(subcommand.description()),
                resolveDisplayText(subcommand.usage()),
                permissions,
                capabilities,
                subcommand.cooldown(),
                subcommand.cooldownUnit()
        );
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

    private static boolean isAuthorized(CommandContext context, String[] permissions, Capability[] capabilities) {
        if (!context.isPlayer()) {
            return true;
        }

        IsoPlayer player = context.player();
        if (player == null) {
            return false;
        }

        boolean hasPermissionConstraint = hasPermissionConstraint(permissions);
        boolean hasCapabilityConstraint = hasCapabilityConstraint(capabilities);
        if (!hasPermissionConstraint && !hasCapabilityConstraint) {
            return true;
        }

        if (hasPermissionConstraint) {
            for (String permission : permissions) {
                if (permission != null && !permission.isBlank()
                        && PermissionsManager.hasPermission(player, permission)) {
                    return true;
                }
            }
        }

        if (hasCapabilityConstraint) {
            for (Capability capability : capabilities) {
                if (capability != null && capability != Capability.None
                        && PermissionsManager.hasCapability(player, capability)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean hasPermissionConstraint(String[] permissions) {
        if (permissions == null) {
            return false;
        }
        for (String permission : permissions) {
            if (permission != null && !permission.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCapabilityConstraint(Capability[] capabilities) {
        if (capabilities == null) {
            return false;
        }
        for (Capability capability : capabilities) {
            if (capability != null && capability != Capability.None) {
                return true;
            }
        }
        return false;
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
            pruneCooldowns(now);
        }
        return remaining[0];
    }

    private static void pruneCooldowns(long now) {
        COOLDOWNS.entrySet().removeIf(entry -> entry.getValue() <= now);
    }

    private static void clearCooldowns(CommandRegistration registration) {
        String primaryTrigger = registration.primaryTrigger();
        COOLDOWNS.keySet().removeIf(key -> key.commandPath().equals(primaryTrigger)
                || key.commandPath().startsWith(primaryTrigger + "."));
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
            SubcommandSnapshot subcommands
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

    private record CooldownKey(String identity, String commandPath) {
    }
}
