package io.github.brov3r.richmessages.text;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces {@code <NAME>} placeholders in message templates.
 * <p>
 * Known placeholders are case-insensitive. Unknown tags are left intact for the Avrix
 * chat text parser, which handles native rich-text tags such as {@code <LINE>} and
 * {@code <RGB:...>}. Literal {@code \n} sequences in the template are normalized to real
 * newlines before substitution; placeholder values are inserted as plain text and cannot
 * introduce markup or control characters.
 */
public final class TemplateRenderer {
    private static final Pattern PLACEHOLDER = Pattern.compile("<([A-Za-z0-9_]+)>");
    private static final char FULLWIDTH_LESS_THAN = '\uFF1C';
    private static final char FULLWIDTH_GREATER_THAN = '\uFF1E';
    private static final char SPACE = ' ';

    private TemplateRenderer() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Renders one message template.
     * <p>
     * Template markup stays intact, while substituted values cannot introduce new tags,
     * line breaks, or control characters.
     *
     * @param template     text with optional {@code <NAME>} placeholders
     * @param placeholders placeholder values keyed by upper-case name
     * @return rendered text with placeholders replaced
     */
    public static String render(String template, Map<String, String> placeholders) {
        if (template == null || template.isEmpty()) {
            return "";
        }

        String normalizedTemplate = template.replace("\\n", "\n");
        Matcher matcher = PLACEHOLDER.matcher(normalizedTemplate);
        StringBuilder rendered = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1).toUpperCase(Locale.ROOT);
            String value = placeholders.get(name);
            String replacement = value == null ? matcher.group() : sanitize(value);
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(rendered);

        return rendered.toString();
    }

    private static String sanitize(String value) {
        StringBuilder sanitized = new StringBuilder(value.length());
        int index = 0;
        while (index < value.length()) {
            int codePoint = value.codePointAt(index);
            index += Character.charCount(codePoint);
            if (codePoint == '<') {
                sanitized.append(FULLWIDTH_LESS_THAN);
            } else if (codePoint == '>') {
                sanitized.append(FULLWIDTH_GREATER_THAN);
            } else if (codePoint == '\r' || codePoint == '\n' || Character.isISOControl(codePoint)
                    || Character.getType(codePoint) == Character.LINE_SEPARATOR
                    || Character.getType(codePoint) == Character.PARAGRAPH_SEPARATOR) {
                sanitized.append(SPACE);
            } else {
                sanitized.appendCodePoint(codePoint);
            }
        }
        return sanitized.toString();
    }
}
