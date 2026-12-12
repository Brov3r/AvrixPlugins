package com.avrix.api.commands;

import zombie.characters.Capability;

import java.util.concurrent.TimeUnit;

/**
 * Represents a subcommand with its own permission, capability, and cooldown constraints.
 */
public interface Subcommand {

    /**
     * Shared empty string array to avoid GC allocations on default permission checks.
     */
    String[] EMPTY_PERMISSIONS = new String[0];

    /**
     * Shared empty capability array to avoid GC allocations on default capability checks.
     */
    Capability[] EMPTY_CAPABILITIES = new Capability[0];

    /**
     * Shared empty string array to avoid GC allocations on default alias checks.
     */
    String[] EMPTY_ALIASES = new String[0];

    /**
     * Executes the subcommand logic.
     *
     * @param context execution context with shifted arguments (args[0] is the first argument AFTER subcommand name)
     * @return response message for sender, or null if void
     * @throws Exception if an error occurs during execution
     */
    String execute(CommandContext context) throws Exception;

    /**
     * Alternative names that route to this subcommand.
     * <p>
     * Aliases are normalized to lowercase and must not contain whitespace.
     *
     * @return array of alias names
     */
    default String[] aliases() {
        return EMPTY_ALIASES;
    }

    /**
     * Syntax guide for this subcommand.
     *
     * @return usage string, or an empty string
     */
    default String usage() {
        return "";
    }

    /**
     * Server-side Avrix permissions that may authorize this subcommand.
     * The parent command's requirements still apply. Client execution does not evaluate these nodes.
     *
     * @return array of permission strings
     */
    default String[] permission() {
        return EMPTY_PERMISSIONS;
    }

    /**
     * Specific capabilities that may authorize this subcommand.
     * Access is granted when at least one capability matches. When both permissions and capabilities
     * are declared, either group may grant access.
     *
     * @return array of native capabilities
     */
    default Capability[] capability() {
        return EMPTY_CAPABILITIES;
    }

    /**
     * Individual cooldown duration for this specific subcommand.
     *
     * @return cooldown amount (0 for no cooldown)
     */
    default long cooldown() {
        return 0L;
    }

    /**
     * Time unit for the subcommand cooldown.
     *
     * @return time unit (defaults to SECONDS)
     */
    default TimeUnit cooldownUnit() {
        return TimeUnit.SECONDS;
    }

    /**
     * Short description of the subcommand.
     *
     * @return description string
     */
    default String description() {
        return "";
    }
}
