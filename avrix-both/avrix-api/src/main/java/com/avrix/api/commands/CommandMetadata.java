package com.avrix.api.commands;

import zombie.characters.Capability;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Immutable command metadata used for programmatic command registration.
 * <p>
 * Annotations are convenient for static commands; this type is intended for commands created
 * at runtime, where the name, prefix, permissions, or other metadata are not known at compile time.
 *
 * @param name            primary command name without the prefix
 * @param prefix          invocation prefix
 * @param aliases         alternative command names without the prefix
 * @param description     human-readable description or a {@code UI_} translation key
 * @param usage           syntax guide or a {@code UI_} translation key
 * @param permissions     custom permission nodes
 * @param capabilities    native Project Zomboid capabilities
 * @param scope           allowed execution scope
 * @param cooldown        cooldown duration for players
 * @param cooldownUnit    cooldown time unit
 * @param overrideVanilla whether the command may replace a vanilla command with the same name
 */
public record CommandMetadata(
        String name,
        String prefix,
        Set<String> aliases,
        String description,
        String usage,
        List<String> permissions,
        List<Capability> capabilities,
        CommandScope scope,
        long cooldown,
        TimeUnit cooldownUnit,
        boolean overrideVanilla
) {

    /**
     * Normalizes nullable collections and applies default metadata values.
     *
     * @throws NullPointerException if {@code name} or {@code prefix} is null
     */
    public CommandMetadata {
        Objects.requireNonNull(name, "Command name cannot be null");
        Objects.requireNonNull(prefix, "Command prefix cannot be null");
        aliases = aliases != null
                ? Collections.unmodifiableSet(new LinkedHashSet<>(aliases))
                : Collections.emptySet();
        description = description != null ? description : "";
        usage = usage != null ? usage : "";
        permissions = permissions != null ? List.copyOf(permissions) : Collections.emptyList();
        capabilities = capabilities != null ? List.copyOf(capabilities) : Collections.emptyList();
        scope = scope != null ? scope : CommandScope.BOTH;
        cooldownUnit = cooldownUnit != null ? cooldownUnit : TimeUnit.SECONDS;
    }

    /**
     * Creates metadata from a declarative {@link CommandInfo} annotation.
     *
     * @param info command annotation
     * @return metadata mirroring the annotation values
     * @throws NullPointerException if {@code info} is null
     */
    public static CommandMetadata from(CommandInfo info) {
        Objects.requireNonNull(info, "Command info cannot be null");
        return new CommandMetadata(
                info.name(),
                info.prefix(),
                new LinkedHashSet<>(List.of(info.aliases())),
                info.description(),
                info.usage(),
                List.of(info.permission()),
                List.of(info.capability()),
                info.scope(),
                info.cooldown(),
                info.cooldownUnit(),
                info.overrideVanilla()
        );
    }

    /**
     * Creates a new metadata builder with default values.
     *
     * @return metadata builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Mutable builder for {@link CommandMetadata}.
     */
    public static final class Builder {

        private String name;
        private String prefix = CommandManager.DEFAULT_PREFIX;
        private final Set<String> aliases = new LinkedHashSet<>();
        private String description = "";
        private String usage = "";
        private final List<String> permissions = new ArrayList<>();
        private final List<Capability> capabilities = new ArrayList<>();
        private CommandScope scope = CommandScope.BOTH;
        private long cooldown;
        private TimeUnit cooldownUnit = TimeUnit.SECONDS;
        private boolean overrideVanilla;

        private Builder() {
        }

        /**
         * Sets the primary command name without the prefix.
         *
         * @param name primary command name
         * @return this builder
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * Sets the command prefix.
         *
         * @param prefix command prefix
         * @return this builder
         */
        public Builder prefix(String prefix) {
            this.prefix = prefix;
            return this;
        }

        /**
         * Adds alternative command names without the prefix.
         *
         * @param aliases aliases to add, or {@code null} to ignore
         * @return this builder
         */
        public Builder aliases(String... aliases) {
            if (aliases != null) {
                for (String alias : aliases) {
                    if (alias != null) {
                        this.aliases.add(alias);
                    }
                }
            }
            return this;
        }

        /**
         * Adds alternative command names without the prefix.
         *
         * @param aliases aliases to add, or {@code null} to ignore
         * @return this builder
         */
        public Builder aliases(Collection<String> aliases) {
            if (aliases != null) {
                for (String alias : aliases) {
                    if (alias != null) {
                        this.aliases.add(alias);
                    }
                }
            }
            return this;
        }

        /**
         * Sets the command description.
         *
         * @param description description or a {@code UI_} translation key
         * @return this builder
         */
        public Builder description(String description) {
            this.description = description;
            return this;
        }

        /**
         * Sets the command usage guide.
         *
         * @param usage syntax guide or a {@code UI_} translation key
         * @return this builder
         */
        public Builder usage(String usage) {
            this.usage = usage;
            return this;
        }

        /**
         * Adds custom permission nodes that may authorize the command.
         *
         * @param permissions permission nodes to add, or {@code null} to ignore
         * @return this builder
         */
        public Builder permission(String... permissions) {
            if (permissions != null) {
                for (String permission : permissions) {
                    if (permission != null) {
                        this.permissions.add(permission);
                    }
                }
            }
            return this;
        }

        /**
         * Adds custom permission nodes that may authorize the command.
         *
         * @param permissions permission nodes to add, or {@code null} to ignore
         * @return this builder
         */
        public Builder permission(Collection<String> permissions) {
            if (permissions != null) {
                for (String permission : permissions) {
                    if (permission != null) {
                        this.permissions.add(permission);
                    }
                }
            }
            return this;
        }

        /**
         * Adds native Project Zomboid capabilities that may authorize the command.
         *
         * @param capabilities capabilities to add, or {@code null} to ignore
         * @return this builder
         */
        public Builder capability(Capability... capabilities) {
            if (capabilities != null) {
                for (Capability capability : capabilities) {
                    if (capability != null) {
                        this.capabilities.add(capability);
                    }
                }
            }
            return this;
        }

        /**
         * Sets the allowed execution scope.
         *
         * @param scope execution scope
         * @return this builder
         */
        public Builder scope(CommandScope scope) {
            this.scope = scope;
            return this;
        }

        /**
         * Sets the player cooldown duration.
         *
         * @param cooldown cooldown amount
         * @return this builder
         */
        public Builder cooldown(long cooldown) {
            this.cooldown = cooldown;
            return this;
        }

        /**
         * Sets the cooldown time unit.
         *
         * @param cooldownUnit cooldown time unit
         * @return this builder
         */
        public Builder cooldownUnit(TimeUnit cooldownUnit) {
            this.cooldownUnit = cooldownUnit;
            return this;
        }

        /**
         * Allows this command to replace a vanilla command with the same name.
         *
         * @param overrideVanilla {@code true} to allow replacement
         * @return this builder
         */
        public Builder overrideVanilla(boolean overrideVanilla) {
            this.overrideVanilla = overrideVanilla;
            return this;
        }

        /**
         * Builds immutable command metadata.
         *
         * @return command metadata
         * @throws IllegalArgumentException if the command name was not set
         */
        public CommandMetadata build() {
            if (name == null) {
                throw new IllegalArgumentException("Command name must be set");
            }
            return new CommandMetadata(
                    name,
                    prefix,
                    aliases,
                    description,
                    usage,
                    permissions,
                    capabilities,
                    scope,
                    cooldown,
                    cooldownUnit,
                    overrideVanilla
            );
        }
    }
}
