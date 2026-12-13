package com.avrix.api.placeholders;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Immutable text template that resolves placeholders when rendered.
 * <p>
 * The text is parsed once when the template is created. Named placeholders use the form
 * {@code %name%}, where the name matches {@code [A-Za-z_][A-Za-z0-9_]*}. Positional
 * placeholders use {@code %1} through {@code %9}, and {@code %%} produces a literal percent
 * sign. Malformed placeholders are preserved unchanged. Line breaks written as {@code <br>}
 * or {@code <BR>} in the template render as newlines, while line breaks inside resolved
 * values are left untouched.
 * <p>
 * Named placeholders are resolved on every render. A non-null value from the render context
 * takes precedence over the current {@link Placeholders} registrations. An unknown name, a
 * {@code null} result, or a failing resolver leaves the original placeholder text in the
 * output. Resolved values are appended verbatim and are never parsed again.
 */
public final class PlaceholderTemplate {
    private static final Logger LOGGER = LoggerFactory.getLogger(PlaceholderTemplate.class);

    private final int sourceLength;
    private final List<Part> parts;

    /**
     * Parses the template text into immutable literal and placeholder parts.
     *
     * @param text template source text
     * @throws NullPointerException if {@code text} is null
     */
    PlaceholderTemplate(String text) {
        String source = Objects.requireNonNull(text, "text");
        this.sourceLength = source.length();
        this.parts = parse(source);
    }

    /**
     * Renders this template with the given context and positional arguments.
     * <p>
     * A missing positional argument leaves its {@code %n} token unchanged, while a present
     * {@code null} argument renders as an empty string. Integral {@link Double} arguments are
     * rendered without a fractional part.
     *
     * @param context render context with optional named placeholder overrides
     * @param args    values for positional placeholders, starting at index one
     * @return rendered text with resolved values and preserved unresolved placeholders
     * @throws NullPointerException if {@code context} is null
     */
    public String resolve(PlaceholderContext context, Object... args) {
        Objects.requireNonNull(context, "context");
        if (parts.size() == 1 && parts.getFirst() instanceof Literal literal) {
            return literal.text();
        }

        Map<String, Function<PlaceholderContext, String>> resolvers = null;
        StringBuilder result = new StringBuilder(sourceLength);
        for (Part part : parts) {
            if (part instanceof Literal literal) {
                result.append(literal.text());
            } else if (part instanceof Positional positional) {
                appendPositional(result, positional.index(), args);
            } else if (part instanceof Named named) {
                if (resolvers == null) {
                    resolvers = Placeholders.snapshot();
                }
                appendNamed(result, named.name(), context, resolvers);
            }
        }
        return result.toString();
    }

    private static void appendPositional(StringBuilder result, int position, Object[] args) {
        if (args == null || position > args.length) {
            result.append('%').append(position);
            return;
        }
        result.append(formatArgument(args[position - 1]));
    }

    private static void appendNamed(
            StringBuilder result,
            String name,
            PlaceholderContext context,
            Map<String, Function<PlaceholderContext, String>> resolvers
    ) {
        String value = null;
        try {
            value = context.value(name);
            if (value == null) {
                Function<PlaceholderContext, String> resolver = resolvers.get(name);
                if (resolver != null) {
                    value = resolver.apply(context);
                }
            }
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to resolve placeholder '%{}%'", name, ex);
        }

        if (value == null) {
            result.append('%').append(name).append('%');
        } else {
            result.append(value);
        }
    }

    private static String formatArgument(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Double number && number == (double) number.longValue()) {
            return Long.toString(number.longValue());
        }
        return String.valueOf(value);
    }

    private static List<Part> parse(String text) {
        List<Part> parts = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int index = 0;

        while (index < text.length()) {
            char current = text.charAt(index);
            if (current != '%') {
                if (text.startsWith("<br>", index) || text.startsWith("<BR>", index)) {
                    literal.append('\n');
                    index += 4;
                } else {
                    literal.append(current);
                    index++;
                }
                continue;
            }
            if (index + 1 == text.length()) {
                literal.append('%');
                index++;
                continue;
            }

            char next = text.charAt(index + 1);
            if (next == '%') {
                literal.append('%');
                index += 2;
                continue;
            }
            if (next >= '1' && next <= '9') {
                flushLiteral(parts, literal);
                parts.add(new Positional(next - '0'));
                index += 2;
                continue;
            }
            if (Placeholders.isNameStart(next)) {
                int nameEnd = index + 2;
                while (nameEnd < text.length() && Placeholders.isNamePart(text.charAt(nameEnd))) {
                    nameEnd++;
                }
                if (nameEnd < text.length() && text.charAt(nameEnd) == '%') {
                    flushLiteral(parts, literal);
                    parts.add(new Named(text.substring(index + 1, nameEnd)));
                    index = nameEnd + 1;
                    continue;
                }
                literal.append(text, index, nameEnd);
                index = nameEnd;
                continue;
            }

            literal.append('%');
            index++;
        }

        flushLiteral(parts, literal);
        if (parts.isEmpty()) {
            parts.add(new Literal(""));
        }
        return List.copyOf(parts);
    }

    private static void flushLiteral(List<Part> parts, StringBuilder literal) {
        if (!literal.isEmpty()) {
            parts.add(new Literal(literal.toString()));
            literal.setLength(0);
        }
    }

    private sealed interface Part permits Literal, Named, Positional {
    }

    private record Literal(String text) implements Part {
    }

    private record Named(String name) implements Part {
    }

    private record Positional(int index) implements Part {
    }
}
