package com.avrix.api.commands;

import java.util.ArrayList;
import java.util.List;

/**
 * Lexer splitting command input into positional arguments.
 * <p>
 * Single and double quotes group whitespace-containing arguments. A backslash
 * escapes the following character, including quotes and whitespace. Unclosed
 * quotes are rejected instead of silently producing malformed tokens.
 */
public final class CommandArgumentParser {

    private CommandArgumentParser() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Parses a raw command string into an immutable list of tokens.
     *
     * @param rawInput raw input string (for example {@code /heal "Miss Bekket" 100})
     * @return immutable list of tokens with quote wrappers removed
     * @throws IllegalArgumentException if a quote is not closed
     */
    public static List<String> parseTokens(String rawInput) {
        return new Cursor(rawInput).remaining();
    }

    static final class Cursor {
        private final String input;
        private int index;

        Cursor(String rawInput) {
            input = rawInput == null ? "" : rawInput.strip();
            index = input.startsWith("/") ? 1 : 0;
        }

        Cursor(String input, int index) {
            this.input = input;
            this.index = index;
        }

        String next() {
            while (index < input.length() && Character.isWhitespace(input.charAt(index))) {
                index++;
            }
            if (index == input.length()) {
                return null;
            }
            StringBuilder token = new StringBuilder();
            char quote = 0;
            while (index < input.length()) {
                char character = input.charAt(index++);
                if (character == '\\' && index < input.length()) {
                    token.append(input.charAt(index++));
                } else if (quote != 0) {
                    if (character == quote) {
                        quote = 0;
                    } else {
                        token.append(character);
                    }
                } else if (character == '\'' || character == '"') {
                    quote = character;
                } else if (Character.isWhitespace(character)) {
                    break;
                } else {
                    token.append(character);
                }
            }
            if (quote != 0) {
                throw new IllegalArgumentException("Unclosed " + (quote == '"' ? "double" : "single") + " quote");
            }
            return token.toString();
        }

        List<String> remaining() {
            List<String> tokens = new ArrayList<>();
            String token;
            while ((token = next()) != null) {
                tokens.add(token);
            }
            return List.copyOf(tokens);
        }
    }
}
