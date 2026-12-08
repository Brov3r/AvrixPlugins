package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.settings.ChatFontSize;

import com.lixui.graphics.Color;
import zombie.Lua.LuaManager;
import zombie.core.Core;
import zombie.core.textures.ColorInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Parses Project Zomboid rich-text chat markup into colored text runs.
 *
 * <p>Recognized angle tags are {@code <LINE>}, {@code <BR>}, {@code <SPACE>}, {@code <RGB:r,g,b>},
 * {@code <PUSHRGB:r,g,b>} and {@code <POPRGB>}. Recognized bracket tags produced by the native
 * chat-bubble parser are {@code [img=name]}, {@code [col=r,g,b]} and {@code [/]}. Tag names are
 * case-insensitive. Unrecognized tags are preserved as literal text, structural decorations are
 * removed, and escaped {@code &lt;} / {@code &gt;} entities are decoded.
 */
public final class ChatMarkupParser {

    private ChatMarkupParser() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * A contiguous piece of text rendered in a single color.
     *
     * @param text   literal text of the run, may contain line breaks
     * @param color  color used to render the run
     * @param size   explicit markup size, or null to inherit the configured chat font
     * @param symbol whether the run is a standalone symbol that needs a glyph-capable font
     */
    public record Run(String text, Color color, ChatFontSize size, boolean symbol) {
        /**
         * Creates text in the configured chat font.
         *
         * @param text  literal run content
         * @param color foreground color
         */
        public Run(String text, Color color) {
            this(text, color, null, false);
        }

        /**
         * Creates text with an explicit markup size.
         *
         * @param text  literal run content
         * @param color foreground color
         * @param size  explicit markup size, or null to inherit the configured chat font
         */
        public Run(String text, Color color, ChatFontSize size) {
            this(text, color, size, false);
        }
    }

    /**
     * Parses chat markup into an ordered list of colored runs.
     *
     * <p>Color components are interpreted as floats in the {@code 0..1} range when any
     * component contains a decimal point or when all components fit that range. Otherwise
     * components are treated as bytes in the {@code 0..255} range. Out-of-range values
     * are clamped.
     *
     * @param text         markup source; {@code null} is treated as empty
     * @param defaultColor color used before the first color tag and when the color stack is empty
     * @return immutable list of runs in source order, empty when there is no text
     * @throws NullPointerException when {@code defaultColor} is {@code null}
     */
    public static List<Run> parse(String text, Color defaultColor) {
        Objects.requireNonNull(defaultColor, "defaultColor");
        if (text == null || text.isEmpty()) {
            return List.of();
        }

        List<Run> runs = new ArrayList<>();
        Deque<Color> colorStack = new ArrayDeque<>();
        StringBuilder buffer = new StringBuilder();
        Color currentColor = defaultColor;
        ChatFontSize currentSize = null;
        int index = 0;

        while (index < text.length()) {
            char marker = text.charAt(index);
            if (marker == '[') {
                int end = text.indexOf(']', index + 1);
                if (end < 0) {
                    buffer.append(text, index, text.length());
                    break;
                }

                String literal = text.substring(index, end + 1);
                String body = text.substring(index + 1, end).trim();
                String lower = body.toLowerCase(Locale.ROOT);
                boolean recognized = true;
                boolean symbol = false;
                Color nextColor = currentColor;
                ChatFontSize nextSize = currentSize;
                if (body.equals("/")) {
                    nextColor = defaultColor;
                    nextSize = null;
                } else if (lower.startsWith("img=")) {
                    String image = body.substring(4).trim();
                    if (image.isEmpty()) {
                        recognized = false;
                    } else if (isMusicImage(image)) {
                        symbol = true;
                    }
                } else if (lower.startsWith("col=")) {
                    Color color = parseColor(body.substring(4).trim());
                    if (color == null) {
                        recognized = false;
                    } else {
                        nextColor = color;
                    }
                } else if (lower.equals("br/")) {
                    buffer.append('\n');
                } else {
                    recognized = false;
                }

                if (!recognized) {
                    buffer.append(literal);
                } else {
                    if (!nextColor.equals(currentColor) || nextSize != currentSize) {
                        flush(runs, buffer, currentColor, currentSize);
                        currentColor = nextColor;
                        currentSize = nextSize;
                    }
                    if (symbol) {
                        flush(runs, buffer, currentColor, currentSize);
                        runs.add(new Run("\u266A", currentColor, currentSize, true));
                    }
                }
                index = end + 1;
                continue;
            }

            if (marker != '<') {
                buffer.append(marker);
                index++;
                continue;
            }

            int end = text.indexOf('>', index + 1);
            if (end < 0) {
                buffer.append(text, index, text.length());
                break;
            }

            String literal = text.substring(index, end + 1);
            String body = text.substring(index + 1, end).trim();
            int colon = body.indexOf(':');
            String name = (colon < 0 ? body : body.substring(0, colon)).trim().toUpperCase(Locale.ROOT);
            String value = colon < 0 ? "" : body.substring(colon + 1).trim();

            boolean recognized = true;
            boolean symbol = false;
            Color nextColor = currentColor;
            ChatFontSize nextSize = currentSize;
            switch (name) {
                case "LINE" -> {
                    if (value.isEmpty()) {
                        buffer.append('\n');
                    } else {
                        recognized = false;
                    }
                }
                case "SPACE" -> {
                    if (value.isEmpty()) {
                        buffer.append(' ');
                    } else {
                        recognized = false;
                    }
                }
                case "RGB" -> {
                    Color color = parseColor(value);
                    if (color == null) {
                        recognized = false;
                    } else {
                        nextColor = color;
                    }
                }
                case "PUSHRGB" -> {
                    Color color = parseColor(value);
                    if (color == null) {
                        recognized = false;
                    } else {
                        colorStack.push(currentColor);
                        nextColor = color;
                    }
                }
                case "POPRGB" -> {
                    if (value.isEmpty()) {
                        if (!colorStack.isEmpty()) {
                            nextColor = colorStack.pop();
                        }
                    } else {
                        recognized = false;
                    }
                }
                case "RED" -> nextColor = Color.rgb(1f, 0f, 0f);
                case "GREEN" -> nextColor = Color.rgb(0f, 1f, 0f);
                case "ORANGE" -> nextColor = Color.rgb(0.9f, 0.3f, 0f);
                case "GHC", "BHC" -> {
                    Core core = Core.getInstance();
                    ColorInfo highlight = name.equals("GHC")
                            ? core.getGoodHighlitedColor()
                            : core.getBadHighlitedColor();
                    nextColor = Color.rgb(highlight.getR(), highlight.getG(), highlight.getB());
                }
                case "SIZE" -> nextSize = switch (value.toLowerCase(Locale.ROOT)) {
                    case "small" -> ChatFontSize.SMALL;
                    case "medium" -> ChatFontSize.MEDIUM;
                    case "large", "intro", "credits1", "credits2" -> ChatFontSize.LARGE;
                    default -> currentSize;
                };
                case "TEXT" -> {
                    nextColor = defaultColor;
                    nextSize = null;
                }
                case "H1", "H2" -> {
                    boolean large = name.equals("H1");
                    nextSize = large ? ChatFontSize.LARGE : ChatFontSize.MEDIUM;
                    nextColor = large ? Color.rgb(1f, 1f, 1f) : Color.rgb(0.8f, 0.8f, 0.8f);
                }
                case "KEY" -> {
                    String binding = LuaManager.GlobalObject.getKeyName(Core.getInstance().getKey(value));
                    buffer.append(binding == null ? value : binding);
                }
                case "BR" -> {
                    if (value.isEmpty()) {
                        buffer.append("\n\n");
                    } else {
                        recognized = false;
                    }
                }
                case "IMAGE", "IMAGECENTRE" -> {
                    if (isMusicImage(value)) {
                        symbol = true;
                    }
                }
                case "CENTRE", "LEFT", "RIGHT", "INDENT", "SETX", "VIDEOCENTRE", "JOYPAD" -> {
                    // Structural decorations are handled by the label layout, not by inline text.
                }
                default -> recognized = false;
            }

            if (!recognized) {
                buffer.append(literal);
            } else {
                if (!nextColor.equals(currentColor) || nextSize != currentSize) {
                    flush(runs, buffer, currentColor, currentSize);
                    currentColor = nextColor;
                    currentSize = nextSize;
                }
                if (symbol) {
                    flush(runs, buffer, currentColor, currentSize);
                    runs.add(new Run("\u266A", currentColor, currentSize, true));
                }
            }
            index = end + 1;
        }

        flush(runs, buffer, currentColor, currentSize);
        return List.copyOf(runs);
    }

    private static boolean isMusicImage(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.equals("music") || lower.contains("icon_music_notes");
    }

    private static void flush(List<Run> runs, StringBuilder buffer, Color color, ChatFontSize size) {
        if (buffer.isEmpty()) {
            return;
        }
        runs.add(new Run(unescape(buffer.toString()), color, size));
        buffer.setLength(0);
    }

    private static String unescape(String text) {
        if (text.indexOf('&') < 0) {
            return text;
        }
        return text.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    private static Color parseColor(String value) {
        if (value.isEmpty()) {
            return null;
        }

        String[] parts = value.split(",", -1);
        if (parts.length != 3) {
            return null;
        }

        float[] components = new float[3];
        boolean floatingPoint = false;
        boolean byteRange = false;
        for (int i = 0; i < components.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) {
                return null;
            }
            try {
                components[i] = Float.parseFloat(part);
                if (!Float.isFinite(components[i])) {
                    return null;
                }
            } catch (NumberFormatException exception) {
                return null;
            }
            if (part.indexOf('.') >= 0) {
                floatingPoint = true;
            }
            if (components[i] > 1f || components[i] < 0f) {
                byteRange = true;
            }
        }

        if (floatingPoint || !byteRange) {
            return Color.rgb(unit(components[0]), unit(components[1]), unit(components[2]));
        }
        return Color.rgb(byteValue(components[0]), byteValue(components[1]), byteValue(components[2]));
    }

    private static float unit(float component) {
        return Math.max(0f, Math.min(1f, component));
    }

    private static int byteValue(float component) {
        return (int) Math.round(Math.max(0f, Math.min(255f, component)));
    }
}
