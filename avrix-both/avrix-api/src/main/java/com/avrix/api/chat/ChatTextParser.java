package com.avrix.api.chat;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses readable decoration tags from a raw string into Project Zomboid rich text.
 * <p>
 * The parser is independent of any configuration format. It accepts convenient aliases
 * such as {@code <color:#FF0000>text</color>}, {@code <center>}, {@code <size:large>},
 * {@code <line>}, {@code <space>} and {@code <img:texture>}, and normalizes them to the
 * tags understood by the client chat panel. Native tags are accepted as well.
 * <p>
 * Color spans use the native {@code PUSHRGB} / {@code POPRGB} pair, so nested colors
 * restore the previous color automatically. Comma-separated channels are interpreted as
 * floats first; values above one fall back to 0..255 bytes. The legacy zero-width-space
 * symbol is converted to {@code <SPACE>}.
 * <p>
 * The client {@code ISRichTextPanel} trims tokens around inline tags, which can remove a
 * visible space. This parser replaces whitespace next to inline tags with {@code <SPACE>}
 * so the spacing survives rendering.
 */
public final class ChatTextParser {
    /**
     * White base color used when the caller does not specify one.
     */
    public static final String DEFAULT_COLOR_TAG = "<RGB:1,1,1>";

    private static final Pattern TAG = Pattern.compile("<[^<>]*>");
    private static final Pattern INLINE_TAG = Pattern.compile(
            "(?i)<(?:RGB:[^<>]*|PUSHRGB:[^<>]*|POPRGB|GHC|BHC|SIZE:[^<>]*|H1|H2|TEXT|"
                    + "CENTRE|LEFT|RIGHT|INDENT:[^<>]*|SETX:[^<>]*|IMAGE:[^<>]*|"
                    + "IMAGECENTRE:[^<>]*|VIDEOCENTRE:[^<>]*|JOYPAD:[^<>]*|KEY:[^<>]*)>"
    );
    private static final Set<String> SIZES = Set.of(
            "small", "medium", "large", "intro", "credits1", "credits2"
    );
    private static final Set<String> SCOPED_COLORS = Set.of("color", "red", "orange", "green");

    private ChatTextParser() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Parses readable decoration tags with colors enabled and a white base color.
     *
     * @param raw raw text
     * @return native rich text
     */
    public static String parse(String raw) {
        return parse(raw, true, null);
    }

    /**
     * Parses readable decoration tags with a white base color.
     * <p>
     * When {@code colorsEnabled} is {@code false}, color tags are removed while structural
     * decorations such as line breaks, sizes, images and alignment are preserved.
     *
     * @param raw           raw text
     * @param colorsEnabled whether color decorations are emitted
     * @return native rich text
     */
    public static String parse(String raw, boolean colorsEnabled) {
        return parse(raw, colorsEnabled, null);
    }

    /**
     * Parses readable decoration tags with a custom base color.
     * <p>
     * A blank or invalid base color falls back to {@link #DEFAULT_COLOR_TAG}. The base
     * tag is emitted only when the parsed text does not already start with a native
     * {@code <RGB:...>} tag.
     *
     * @param raw       raw text
     * @param baseColor base color in the same format as a {@code <color:...>} span
     * @return native rich text
     */
    public static String parse(String raw, String baseColor) {
        return parse(raw, true, baseColor);
    }

    /**
     * Parses readable decoration tags.
     *
     * @param raw           raw text
     * @param colorsEnabled whether color decorations are emitted
     * @param baseColor     base color, or {@code null} for white
     * @return native rich text
     */
    public static String parse(String raw, boolean colorsEnabled, String baseColor) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }

        String text = ChatText.parseSpaceSymbols(raw)
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace("\n", " <LINE> ");

        StringBuilder output = new StringBuilder(text.length());
        Deque<Boolean> colorSpans = new ArrayDeque<>();
        Matcher matcher = TAG.matcher(text);
        int copied = 0;
        while (matcher.find()) {
            output.append(text, copied, matcher.start());
            output.append(renderTag(matcher.group(), colorsEnabled, colorSpans));
            copied = matcher.end();
        }
        output.append(text, copied, text.length());

        String parsed = output.toString().strip();
        if (parsed.isEmpty()) {
            return parsed;
        }
        if (colorsEnabled && !parsed.startsWith("<RGB:")) {
            parsed = resolveNativeColor(baseColor).orElse(DEFAULT_COLOR_TAG) + parsed;
        }
        return preserveInlineSpaces(parsed);
    }

    private static String preserveInlineSpaces(String text) {
        Matcher matcher = INLINE_TAG.matcher(text);
        StringBuilder output = new StringBuilder(text.length());
        int copied = 0;
        while (matcher.find()) {
            String before = text.substring(copied, matcher.start());
            int trailing = trailingWhitespace(before);
            if (trailing > 0) {
                output.append(before, 0, before.length() - trailing).append("<SPACE>");
            } else {
                output.append(before);
            }
            output.append(matcher.group());

            int next = matcher.end();
            int leading = leadingWhitespace(text, next);
            if (leading > 0) {
                output.append("<SPACE>");
                next += leading;
            }
            copied = next;
        }
        output.append(text.substring(copied));
        return output.toString();
    }

    private static int trailingWhitespace(String text) {
        int index = text.length();
        while (index > 0 && Character.isWhitespace(text.charAt(index - 1))) {
            index--;
        }
        return text.length() - index;
    }

    private static int leadingWhitespace(String text, int offset) {
        int index = offset;
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index - offset;
    }

    private static String renderTag(String raw, boolean colorsEnabled, Deque<Boolean> colorSpans) {
        String inner = raw.substring(1, raw.length() - 1).strip();
        if (inner.isEmpty()) {
            return "";
        }

        boolean closing = inner.startsWith("/");
        String body = closing ? inner.substring(1).strip() : inner;
        int separator = body.indexOf(':');
        String name = (separator < 0 ? body : body.substring(0, separator)).strip().toLowerCase(Locale.ROOT);
        String value = separator < 0 ? "" : body.substring(separator + 1).strip();

        if (closing) {
            return renderClosing(name, colorSpans);
        }
        return renderOpening(raw, name, value, colorsEnabled, colorSpans);
    }

    private static String renderClosing(String name, Deque<Boolean> colorSpans) {
        if (SCOPED_COLORS.contains(name) && !colorSpans.isEmpty()) {
            return colorSpans.pop() ? "<POPRGB>" : "";
        }
        return "";
    }

    private static String renderOpening(
            String raw,
            String name,
            String value,
            boolean colorsEnabled,
            Deque<Boolean> colorSpans
    ) {
        return switch (name) {
            case "color" -> colorSpan(pushColorSpan(value), colorsEnabled, colorSpans);
            case "red" -> colorSpan(pushColorSpan("red"), colorsEnabled, colorSpans);
            case "orange" -> colorSpan(pushColorSpan("orange"), colorsEnabled, colorSpans);
            case "green" -> colorSpan(pushColorSpan("green"), colorsEnabled, colorSpans);
            case "good" -> colorsEnabled ? "<GHC>" : "";
            case "bad" -> colorsEnabled ? "<BHC>" : "";
            case "line", "newline", "nl" -> "<LINE>";
            case "br" -> "<BR>".equals(raw) ? "<BR>" : "<LINE>";
            case "paragraph", "p" -> "<BR>";
            case "space" -> "<SPACE>";
            case "size", "font" -> sizeTag(value);
            case "h1" -> "<H1>";
            case "h2" -> "<H2>";
            case "text" -> "<TEXT>";
            case "center", "centre" -> "<CENTRE>";
            case "left" -> "<LEFT>";
            case "right" -> "<RIGHT>";
            case "align" -> alignTag(value);
            case "indent" -> numberTag("INDENT", value);
            case "x", "setx" -> numberTag("SETX", value);
            case "image", "img" -> imageTag("IMAGE", value);
            case "image-center", "img-center", "imagecentre", "imgcentre" -> imageTag("IMAGECENTRE", value);
            case "video-center", "videocentre" -> imageTag("VIDEOCENTRE", value);
            case "joypad", "pad" -> imageTag("JOYPAD", value);
            case "key", "keybind" -> imageTag("KEY", value);
            case "rgb" -> colorsEnabled ? nativeRgbTag(value) : "";
            case "pushrgb" -> colorsEnabled ? nativePushRgbTag(value) : "";
            case "poprgb" -> colorsEnabled ? "<POPRGB>" : "";
            case "ghc" -> colorsEnabled ? "<GHC>" : "";
            case "bhc" -> colorsEnabled ? "<BHC>" : "";
            default -> raw;
        };
    }

    private static String colorSpan(Optional<String> tag, boolean colorsEnabled, Deque<Boolean> colorSpans) {
        boolean applied = colorsEnabled && tag.isPresent();
        colorSpans.push(applied);
        return applied ? tag.get() : "";
    }

    private static String sizeTag(String value) {
        String size = value.toLowerCase(Locale.ROOT);
        return SIZES.contains(size) ? "<SIZE:" + size + ">" : "";
    }

    private static String alignTag(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "center", "centre" -> "<CENTRE>";
            case "left" -> "<LEFT>";
            case "right" -> "<RIGHT>";
            default -> "";
        };
    }

    private static String numberTag(String tag, String value) {
        try {
            int number = Integer.parseInt(value);
            return number >= 0 ? "<" + tag + ":" + number + ">" : "";
        } catch (NumberFormatException exception) {
            return "";
        }
    }

    private static String imageTag(String tag, String value) {
        return value.isBlank() ? "" : "<" + tag + ":" + value + ">";
    }

    private static String nativeRgbTag(String value) {
        return resolveNativeColor(value).orElse("");
    }

    private static String nativePushRgbTag(String value) {
        return resolveNativeColor(value)
                .map(tag -> "<PUSHRGB:" + tag.substring(5, tag.length() - 1) + ">")
                .orElse("");
    }

    private static Optional<String> pushColorSpan(String value) {
        return resolveNativeColor(value)
                .map(tag -> "<PUSHRGB:" + tag.substring(5, tag.length() - 1) + ">");
    }

    private static Optional<String> resolveNativeColor(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        Optional<String> floatTag = ChatText.colorTag("<RGB:" + value + ">");
        return floatTag.isPresent() ? floatTag : ChatText.colorTag(value);
    }
}
