package com.avrix.api.commands;

import java.util.Locale;
import java.util.Set;

/**
 * Tracks the prefixes currently used by registered commands.
 * <p>
 * The default {@code "/"} prefix is always active. Custom prefixes are added and
 * removed together with the commands that declare them in {@link CommandInfo}.
 */
final class CommandPrefixes {

    static final String DEFAULT_PREFIX = "/";

    /**
     * Prevents instantiation of the static prefix registry.
     */
    private CommandPrefixes() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Validates and normalizes a prefix declared by a command.
     *
     * @param prefix       declared prefix
     * @param commandClass command class used in validation messages
     * @return trimmed prefix
     * @throws IllegalArgumentException if the prefix is blank, contains whitespace,
     *                                  quotes or a backslash, or has no non-alphanumeric character
     */
    static String validate(String prefix, Class<?> commandClass) {
        if (prefix == null) {
            throw new IllegalArgumentException("Command prefix cannot be null in class: "
                    + commandClass.getName());
        }

        String trimmed = prefix.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Command prefix cannot be blank in class: "
                    + commandClass.getName());
        }

        boolean hasSymbol = false;
        for (int index = 0; index < trimmed.length(); index++) {
            char character = trimmed.charAt(index);
            if (Character.isWhitespace(character)) {
                throw new IllegalArgumentException("Command prefix cannot contain whitespace in class: "
                        + commandClass.getName());
            }
            if (character == '"' || character == '\'' || character == '\\') {
                throw new IllegalArgumentException("Command prefix cannot contain quotes or backslashes in class: "
                        + commandClass.getName());
            }
            if (!Character.isLetterOrDigit(character)) {
                hasSymbol = true;
            }
        }

        if (!hasSymbol) {
            throw new IllegalArgumentException("Command prefix must contain a non-alphanumeric character in class: "
                    + commandClass.getName());
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * Finds the longest active prefix that starts the input.
     *
     * @param input raw command input
     * @param prefixes active prefixes from one command registry snapshot
     * @return matched prefix or {@code null} if the input has no active prefix
     */
    static String leadingPrefix(String input, Set<String> prefixes) {
        if (input == null || input.isBlank()) {
            return null;
        }

        String trimmed = input.stripLeading();
        String matched = null;
        for (String prefix : prefixes) {
            if (matches(trimmed, prefix) && (matched == null || prefix.length() > matched.length())) {
                matched = prefix;
            }
        }
        return matched;
    }

    /**
     * Checks whether the prefix is the default {@code "/"} prefix.
     *
     * @param prefix prefix to check
     * @return {@code true} for the default prefix
     */
    static boolean isDefault(String prefix) {
        return DEFAULT_PREFIX.equals(prefix);
    }

    private static boolean matches(String input, String prefix) {
        return input.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
