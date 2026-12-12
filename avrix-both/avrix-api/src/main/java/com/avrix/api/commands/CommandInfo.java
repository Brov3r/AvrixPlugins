package com.avrix.api.commands;

import zombie.characters.Capability;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

/**
 * Declares command metadata, prefixes, triggers, usage syntax, execution scope, cooldowns, and authorization rules.
 */
@Documented
@Inherited
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface CommandInfo {

    /**
     * Primary name/trigger of the command (without the prefix).
     *
     * @return primary command name
     */
    String name();

    /**
     * Prefix that introduces this command in chat and console input.
     * <p>
     * The default is {@code "/"}. A custom prefix replaces the default one for this command
     * and must contain at least one non-alphanumeric character.
     *
     * @return command prefix
     */
    String prefix() default "/";

    /**
     * Optional aliases for the command (e.g., {@code {"tp", "teleport"}}).
     *
     * @return array of alias triggers
     */
    String[] aliases() default {};

    /**
     * Human-readable description or a {@code UI_} translation key resolved for each descriptor snapshot.
     *
     * @return command description
     */
    String description() default "";

    /**
     * Literal syntax guide or a {@code UI_} translation key resolved for each descriptor snapshot.
     *
     * @return syntax usage string
     */
    String usage() default "";

    /**
     * Server-side Avrix permission nodes that may authorize this command.
     * <p>
     * Access is granted when at least one non-blank node matches. When both permissions and capabilities
     * are declared, either group may grant server-side access. Client execution does not evaluate these nodes.
     *
     * @return array of permission strings
     */
    String[] permission() default {};

    /**
     * Standard Project Zomboid capabilities that may authorize this command.
     * <p>
     * Access is granted when at least one capability matches. When both permissions and capabilities
     * are declared, either group may grant access.
     *
     * @return array of native capabilities
     */
    Capability[] capability() default {};

    /**
     * Allowed execution environment (Chat only, Console only, or Both).
     *
     * @return the execution scope
     */
    CommandScope scope() default CommandScope.BOTH;

    /**
     * Cooldown duration between executions for players.
     *
     * @return cooldown amount (0 for no cooldown)
     */
    long cooldown() default 0;

    /**
     * Time unit for the cooldown duration.
     *
     * @return time unit (defaults to SECONDS)
     */
    TimeUnit cooldownUnit() default TimeUnit.SECONDS;

    /**
     * Allows this command to replace an existing Project Zomboid command with the same name.
     * <p>
     * If {@code false}, a conflicting slash primary name rejects the registration and a conflicting alias is skipped.
     *
     * @return {@code true} to allow replacing a vanilla command
     */
    boolean overrideVanilla() default false;
}
