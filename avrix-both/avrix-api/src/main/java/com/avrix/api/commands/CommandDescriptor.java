package com.avrix.api.commands;

import zombie.characters.Capability;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Immutable public description of a registered command.
 *
 * @param name              primary command name
 * @param prefix            invocation prefix
 * @param aliases           successfully registered aliases
 * @param description       human-readable description
 * @param usage             syntax usage guide
 * @param scope             allowed execution scope
 * @param permissions       custom permission nodes
 * @param capabilities      native Project Zomboid capabilities
 * @param cooldown          cooldown duration
 * @param cooldownUnit      cooldown time unit
 * @param subcommands       registered subcommand names
 * @param subcommandDetails detailed descriptors keyed by subcommand name
 */
public record CommandDescriptor(
        String name,
        String prefix,
        Set<String> aliases,
        String description,
        String usage,
        CommandScope scope,
        List<String> permissions,
        List<Capability> capabilities,
        long cooldown,
        TimeUnit cooldownUnit,
        Set<String> subcommands,
        Map<String, SubcommandDescriptor> subcommandDetails
) {

    /**
     * Compact constructor normalizing nullable collections.
     *
     * @param name              primary command name
     * @param prefix            invocation prefix
     * @param aliases           aliases
     * @param description       description
     * @param usage             usage
     * @param scope             scope
     * @param permissions       permissions
     * @param capabilities      capabilities
     * @param cooldown          cooldown
     * @param cooldownUnit      cooldown unit
     * @param subcommands       subcommand names
     * @param subcommandDetails detailed subcommand descriptors
     */
    public CommandDescriptor {
        aliases = aliases != null ? Set.copyOf(aliases) : Collections.emptySet();
        prefix = prefix != null && !prefix.isBlank() ? prefix : CommandManager.DEFAULT_PREFIX;
        description = description != null ? description : "";
        usage = usage != null ? usage : "";
        scope = scope != null ? scope : CommandScope.BOTH;
        permissions = permissions != null ? List.copyOf(permissions) : Collections.emptyList();
        capabilities = capabilities != null ? List.copyOf(capabilities) : Collections.emptyList();
        cooldownUnit = cooldownUnit != null ? cooldownUnit : TimeUnit.SECONDS;
        subcommands = subcommands != null ? Set.copyOf(subcommands) : Collections.emptySet();
        subcommandDetails = subcommandDetails != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(subcommandDetails))
                : Collections.emptyMap();
    }

    /**
     * Creates a descriptor with explicit prefix but without detailed subcommand metadata.
     *
     * @param name         primary command name
     * @param prefix       invocation prefix
     * @param aliases      aliases
     * @param description  description
     * @param usage        usage
     * @param scope        scope
     * @param permissions  permissions
     * @param capabilities capabilities
     * @param cooldown     cooldown
     * @param cooldownUnit cooldown unit
     * @param subcommands  subcommand names
     */
    public CommandDescriptor(
            String name,
            String prefix,
            Set<String> aliases,
            String description,
            String usage,
            CommandScope scope,
            List<String> permissions,
            List<Capability> capabilities,
            long cooldown,
            TimeUnit cooldownUnit,
            Set<String> subcommands
    ) {
        this(
                name,
                prefix,
                aliases,
                description,
                usage,
                scope,
                permissions,
                capabilities,
                cooldown,
                cooldownUnit,
                subcommands,
                Collections.emptyMap()
        );
    }

    /**
     * Creates a descriptor for a command using the default prefix.
     *
     * @param name         primary command name
     * @param aliases      aliases
     * @param description  description
     * @param usage        usage
     * @param scope        scope
     * @param permissions  permissions
     * @param capabilities capabilities
     * @param cooldown     cooldown
     * @param cooldownUnit cooldown unit
     * @param subcommands  subcommand names
     */
    public CommandDescriptor(
            String name,
            Set<String> aliases,
            String description,
            String usage,
            CommandScope scope,
            List<String> permissions,
            List<Capability> capabilities,
            long cooldown,
            TimeUnit cooldownUnit,
            Set<String> subcommands
    ) {
        this(
                name,
                CommandManager.DEFAULT_PREFIX,
                aliases,
                description,
                usage,
                scope,
                permissions,
                capabilities,
                cooldown,
                cooldownUnit,
                subcommands,
                Collections.emptyMap()
        );
    }
}
