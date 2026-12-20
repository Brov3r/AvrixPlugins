package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;

import java.util.LinkedHashSet;
import java.util.List;

/**
 * Pure text helpers shared by dialogue classification, formatting and privacy filtering.
 */
final class DialogueText {

    static final String DEFAULT_OPTION_FORMAT = "{0}. {1}";
    static final String DEFAULT_INPUT_HINT = "(Type your reply with #> <text> or /talk <text>.)";

    /**
     * Kind of explicit hash-prefixed dialogue form.
     */
    enum ExplicitKind {
        /**
         * Selects an option by number.
         */
        CHOICE,
        /**
         * Closes the active dialogue.
         */
        CLOSE,
        /**
         * Supplies free-form text after the {@code #>} prefix.
         */
        INPUT,
        /**
         * Reserves a malformed hash-prefixed form without executing an action.
         */
        MALFORMED
    }

    /**
     * Parsed explicit hash-prefixed form.
     *
     * @param kind explicit action kind
     * @param choice one-based choice index, zero for close and non-positive for invalid numbers
     * @param payload free-form text payload for input forms
     */
    record Explicit(ExplicitKind kind, int choice, String payload) {
    }

    /**
     * Prevents instantiation of this utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private DialogueText() {
        throw new UnsupportedOperationException("DialogueText is a utility class.");
    }

    /**
     * Parses an explicit privacy-reserved form such as {@code #1}, {@code #0} or {@code #> text}.
     *
     * @param text raw chat or radio text, may be null
     * @return parsed explicit form, or null when the text is not an explicit reserved form
     */
    static Explicit parseExplicit(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.length() < 2 || trimmed.charAt(0) != '#') {
            return null;
        }
        char marker = trimmed.charAt(1);
        if (marker == '>') {
            return new Explicit(ExplicitKind.INPUT, 0, trimmed.substring(2).strip());
        }
        if (!isAsciiDigit(marker)) {
            return null;
        }
        if (trimmed.length() != 2) {
            return new Explicit(ExplicitKind.MALFORMED, 0, "");
        }
        int choice = marker - '0';
        if (choice == 0) {
            return new Explicit(ExplicitKind.CLOSE, 0, "");
        }
        return new Explicit(ExplicitKind.CHOICE, choice, "");
    }

    /**
     * Parses a standalone single digit selection or close command.
     *
     * @param text raw chat text, may be null
     * @return digit value zero through nine, or -1 when the text is not a single digit
     */
    static int singleDigit(String text) {
        if (text == null) {
            return -1;
        }
        String trimmed = text.strip();
        if (trimmed.length() != 1 || !isAsciiDigit(trimmed.charAt(0))) {
            return -1;
        }
        return trimmed.charAt(0) - '0';
    }

    /**
     * Extracts the leading exact addressee token from text.
     *
     * @param text raw chat or command argument text, may be null
     * @return leading valid name token, or null when text does not start with a name
     */
    static String addressee(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        int end = nameEnd(trimmed);
        if (end == 0) {
            return null;
        }
        if (end < trimmed.length() && !isBoundary(trimmed.charAt(end))) {
            return null;
        }
        return trimmed.substring(0, end);
    }

    /**
     * Extracts ordered candidate citizen names from a leading command addressee.
     * <p>
     * When the text starts with the configured network prefix ignoring case, the name remaining
     * after that prefix is tried first so a typed network name such as {@code NPC_Alice} resolves
     * to the logical citizen name {@code Alice}. The raw leading name token is always included
     * afterwards as a fallback, which keeps exact logical names that literally contain the prefix
     * addressable and lets bare logical names work without a prefix. Duplicate candidates are
     * removed while preserving order.
     *
     * @param text raw chat or command argument text, may be null
     * @param prefix configured network name prefix, may be null or empty
     * @return immutable ordered candidate names, or an empty list when no name token starts the
     *         text
     */
    static List<String> addresseeCandidates(String text, String prefix) {
        if (text == null) {
            return List.of();
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        if (prefix != null && !prefix.isEmpty()
                && trimmed.length() > prefix.length()
                && trimmed.regionMatches(true, 0, prefix, 0, prefix.length())) {
            String stripped = addressee(trimmed.substring(prefix.length()));
            if (stripped != null) {
                candidates.add(stripped);
            }
        }
        String direct = addressee(trimmed);
        if (direct != null) {
            candidates.add(direct);
        }
        return List.copyOf(candidates);
    }

    /**
     * Extracts ordered candidate citizen names when the whole trimmed text is exactly a name.
     * <p>
     * Unlike {@link #addresseeCandidates(String, String)}, trailing words, punctuation or
     * greetings make the result empty. A configured network prefix is stripped first, then the raw
     * text is included as a fallback when it is itself a valid name token.
     *
     * @param text raw command argument text, may be null
     * @param prefix configured network name prefix, may be null or empty
     * @return immutable ordered candidate names, or an empty list when the whole text is not a name
     */
    static List<String> exactNameCandidates(String text, String prefix) {
        if (text == null) {
            return List.of();
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        if (prefix != null && !prefix.isEmpty()
                && trimmed.length() > prefix.length()
                && trimmed.regionMatches(true, 0, prefix, 0, prefix.length())) {
            String stripped = trimmed.substring(prefix.length());
            if (isNameToken(stripped)) {
                candidates.add(stripped);
            }
        }
        if (isNameToken(trimmed)) {
            candidates.add(trimmed);
        }
        return List.copyOf(candidates);
    }

    /**
     * Checks whether the whole value is a valid citizen name token.
     *
     * @param value text to inspect
     * @return true when the text is non-empty and consists only of name characters
     */
    private static boolean isNameToken(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        return nameEnd(value) == value.length();
    }

    /**
     * Returns the remainder of text after a leading exact citizen name and delimiter.
     * <p>
     * Returns null when the text does not start with the exact name or lacks a name boundary,
     * and an empty string when the text contains only the name.
     *
     * @param text raw chat text, may be null
     * @param name exact citizen display name, may be null
     * @return suffix after the name, or null when the name does not prefix the text
     */
    static String suffixAfterName(String text, String name) {
        if (text == null || name == null || name.isEmpty()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.length() < name.length()
                || !trimmed.regionMatches(true, 0, name, 0, name.length())) {
            return null;
        }
        if (trimmed.length() == name.length()) {
            return "";
        }
        char next = trimmed.charAt(name.length());
        if (!isBoundary(next)) {
            return null;
        }
        int start = name.length();
        while (start < trimmed.length() && isBoundary(trimmed.charAt(start))) {
            start++;
        }
        return trimmed.substring(start).strip();
    }

    /**
     * Formats a dialogue page as private multiline text with default options and input hint.
     *
     * @param page page to format
     * @return formatted text
     */
    static String formatPage(DialoguePage page) {
        return formatPage(page, DEFAULT_OPTION_FORMAT, DEFAULT_INPUT_HINT);
    }

    /**
     * Formats a dialogue page with configured option and input hint templates.
     *
     * @param page page to format
     * @param optionFormat template receiving the one-based index and option label
     * @param inputHint optional hint appended for pages requesting free-form input
     * @return formatted text
     */
    static String formatPage(DialoguePage page, String optionFormat, String inputHint) {
        return formatPage(page, formatDetails(page, optionFormat, inputHint));
    }

    static String formatPage(DialoguePage page, String details) {
        return details.isEmpty() ? page.text() : page.text() + "\n" + details;
    }

    /**
     * Formats only the option list and input hint of a page without its main text.
     *
     * @param page page whose controls are formatted
     * @param optionFormat template receiving the one-based index and option label
     * @param inputHint optional hint appended for pages requesting free-form input
     * @return formatted option and hint lines, or an empty string when the page has neither
     */
    static String formatDetails(DialoguePage page, String optionFormat, String inputHint) {
        String template = optionFormat == null ? DEFAULT_OPTION_FORMAT : optionFormat;
        StringBuilder builder = new StringBuilder();
        List<DialogueOption> options = page.options();
        for (int index = 0; index < options.size(); index++) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(applyTemplate(template, index + 1, options.get(index).label()));
        }
        if (!page.input().isEmpty() && inputHint != null && !inputHint.isBlank()) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(inputHint);
        }
        return builder.toString();
    }

    /**
     * Replaces positional {@code {0}}-style placeholders once without rescanning inserted text.
     *
     * @param template text template, may be null
     * @param arguments positional values referenced by zero-based placeholder indexes
     * @return substituted text
     */
    static String applyTemplate(String template, Object... arguments) {
        if (template == null) {
            return "";
        }
        Object[] values = arguments == null ? new Object[0] : arguments;
        StringBuilder builder = new StringBuilder(template.length());
        int index = 0;
        while (index < template.length()) {
            char character = template.charAt(index);
            if (character == '{') {
                int close = template.indexOf('}', index + 1);
                if (close > index + 1) {
                    String number = template.substring(index + 1, close);
                    int placeholder = parsePlaceholder(number);
                    if (placeholder >= 0 && placeholder < values.length) {
                        builder.append(values[placeholder]);
                        index = close + 1;
                        continue;
                    }
                }
            }
            builder.append(character);
            index++;
        }
        return builder.toString();
    }

    private static int parsePlaceholder(String value) {
        if (value.isEmpty()) {
            return -1;
        }
        for (int index = 0; index < value.length(); index++) {
            if (!isAsciiDigit(value.charAt(index))) {
                return -1;
            }
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException overflow) {
            return -1;
        }
    }

    /**
     * Checks whether text is a single ASCII digit.
     *
     * @param character character to inspect
     * @return true for characters zero through nine
     */
    private static boolean isAsciiDigit(char character) {
        return character >= '0' && character <= '9';
    }

    /**
     * Finds the end offset of a leading valid citizen name token.
     *
     * @param text trimmed text to inspect
     * @return exclusive end offset, or zero when no name token starts at offset zero
     */
    private static int nameEnd(String text) {
        int end = 0;
        while (end < text.length()) {
            int codePoint = text.codePointAt(end);
            if (!Character.isLetterOrDigit(codePoint) && codePoint != '_' && codePoint != '-') {
                break;
            }
            end += Character.charCount(codePoint);
        }
        return end;
    }

    /**
     * Checks whether a character separates a citizen name from following text.
     *
     * @param character character after a name token
     * @return true for whitespace and common greeting punctuation
     */
    private static boolean isBoundary(char character) {
        return Character.isWhitespace(character)
                || character == ',' || character == ':' || character == ';'
                || character == '!' || character == '?';
    }
}
