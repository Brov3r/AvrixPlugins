package com.avrix.api.commands;

import zombie.characters.Capability;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Immutable public description of a registered subcommand.
 *
 * @param name         canonical subcommand name
 * @param aliases      successfully registered aliases
 * @param description  human-readable description
 * @param usage        syntax usage guide
 * @param permissions  custom permission nodes
 * @param capabilities native Project Zomboid capabilities
 * @param cooldown     cooldown duration
 * @param cooldownUnit cooldown time unit
 */
public record SubcommandDescriptor(
        String name,
        Set<String> aliases,
        String description,
        String usage,
        List<String> permissions,
        List<Capability> capabilities,
        long cooldown,
        TimeUnit cooldownUnit
) {

    /**
     * Compact constructor normalizing nullable collections.
     *
     * @param name         canonical subcommand name
     * @param aliases      aliases
     * @param description  description
     * @param usage        usage
     * @param permissions  permissions
     * @param capabilities capabilities
     * @param cooldown     cooldown
     * @param cooldownUnit cooldown unit
     */
    public SubcommandDescriptor {
        aliases = aliases != null
                ? Collections.unmodifiableSet(new LinkedHashSet<>(aliases))
                : Collections.emptySet();
        description = description != null ? description : "";
        usage = usage != null ? usage : "";
        permissions = permissions != null ? List.copyOf(permissions) : Collections.emptyList();
        capabilities = capabilities != null ? List.copyOf(capabilities) : Collections.emptyList();
        cooldownUnit = cooldownUnit != null ? cooldownUnit : TimeUnit.SECONDS;
    }
}
