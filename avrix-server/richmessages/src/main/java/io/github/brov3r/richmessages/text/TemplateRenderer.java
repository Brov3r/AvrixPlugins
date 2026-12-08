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
 * {@code <RGB:...>}. Literal {@code \n} sequences are normalized to real newlines.
 */
public final class TemplateRenderer {
    private static final Pattern PLACEHOLDER = Pattern.compile("<([A-Za-z0-9_]+)>");

    private TemplateRenderer() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Renders one message template.
     *
     * @param template     text with optional {@code <NAME>} placeholders
     * @param placeholders placeholder values keyed by upper-case name
     * @return rendered text with placeholders replaced
     */
    public static String render(String template, Map<String, String> placeholders) {
        if (template == null || template.isEmpty()) {
            return "";
        }

        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder rendered = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1).toUpperCase(Locale.ROOT);
            String value = placeholders.get(name);
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(value == null ? matcher.group() : value));
        }
        matcher.appendTail(rendered);

        return rendered.toString().replace("\\n", "\n");
    }
}
