package com.avrix.api.chat;

import zombie.chat.ChatUtility;
import zombie.core.Color;
import zombie.core.Colors;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Fluent builder for Project Zomboid chat rich text.
 * <p>
 * The chat panel ({@code ISRichTextPanel}) supports line breaks, headings, alignment,
 * colors, font sizes, indentation, images, joypad icons, key bindings, and spaces. This
 * class exposes those decorations as a type-safe builder and also provides the native
 * color-tag helpers used by configuration-driven messages.
 * <p>
 * The {@code pushColor} / {@code popColor} pair is supported by the chat panel. The
 * tooltip renderer ({@code ISRichTextLayout}) supports {@code <RGB:...>} but not
 * {@code <PUSHRGB:...>} or {@code <POPRGB>}, so use {@link #color(String)} there.
 * <p>
 * {@link #parseChatMarkup(String)} and {@link #parseChatBubbleMarkup(String)} delegate
 * to the native chat parser and support both colors and chat icons.
 */
public final class ChatText {
    /**
     * Zero-width space used by the legacy Avrix chat helper as a trim-safe space.
     */
    public static final String SPACE_SYMBOL = "\u200B";

    private final StringBuilder text = new StringBuilder();

    /**
     * Creates an empty chat text builder.
     */
    public ChatText() {
    }

    /**
     * Creates an empty chat text builder.
     *
     * @return new builder
     */
    public static ChatText builder() {
        return new ChatText();
    }

    /**
     * Resolves a color value into a native {@code <RGB:r,g,b>} tag.
     * <p>
     * Supported forms are distinct color names such as {@code red} or {@code gold},
     * comma-separated byte channels such as {@code 255,128,0}, comma-separated float
     * channels such as {@code 1,0.5,0}, hex colors such as {@code #FF8000}, and
     * existing tags such as {@code <RGB:1,0.5,0>}. Comma-separated values without a
     * decimal point are interpreted as 0..255 bytes, matching the native chat parser.
     *
     * @param value color name, byte channels, float channels, hex color, or existing tag
     * @return normalized color tag, or an empty optional when the value is blank or invalid
     */
    public static Optional<String> colorTag(String value) {
        if (value == null) {
            return Optional.empty();
        }

        String clean = value.strip();
        if (clean.isEmpty()) {
            return Optional.empty();
        }

        if (clean.startsWith("#")) {
            return fromHex(clean);
        }

        if (clean.startsWith("<RGB:") && clean.endsWith(">")) {
            return fromTagChannels(clean.substring(5, clean.length() - 1));
        }
        if (clean.startsWith("RGB:") && clean.endsWith(">")) {
            return fromTagChannels(clean.substring(4, clean.length() - 1));
        }

        Color namedColor = Colors.GetColorByName(clean.toLowerCase(Locale.ROOT));
        if (namedColor != null) {
            return Optional.of(colorTag(namedColor));
        }

        if (clean.indexOf(',') >= 0) {
            return fromChannels(clean);
        }

        return Optional.empty();
    }

    /**
     * Builds a native color tag from a game color.
     *
     * @param color game color with channels in the 0..1 range
     * @return normalized color tag
     * @throws NullPointerException     if {@code color} is null
     * @throws IllegalArgumentException if a color channel is outside the 0..1 range
     */
    public static String colorTag(Color color) {
        Objects.requireNonNull(color, "Color cannot be null");
        return colorTag(color.r, color.g, color.b);
    }

    /**
     * Builds a native color tag from byte channels.
     *
     * @param red   red channel in the 0..255 range
     * @param green green channel in the 0..255 range
     * @param blue  blue channel in the 0..255 range
     * @return normalized color tag
     * @throws IllegalArgumentException if a channel is outside the 0..255 range
     */
    public static String colorTag(int red, int green, int blue) {
        requireByte(red, "red");
        requireByte(green, "green");
        requireByte(blue, "blue");
        return formatTag(red / 255.0f, green / 255.0f, blue / 255.0f);
    }

    /**
     * Builds a native color tag from float channels.
     *
     * @param red   red channel in the 0..1 range
     * @param green green channel in the 0..1 range
     * @param blue  blue channel in the 0..1 range
     * @return normalized color tag
     * @throws IllegalArgumentException if a channel is outside the 0..1 range
     */
    public static String colorTag(float red, float green, float blue) {
        requireUnit(red, "red");
        requireUnit(green, "green");
        requireUnit(blue, "blue");
        return formatTag(red, green, blue);
    }

    /**
     * Resolves a color value into a scoped {@code <PUSHRGB:r,g,b>} tag.
     *
     * @param value color name, byte channels, float channels, hex color, or existing tag
     * @return scoped color tag, or an empty optional when the value is invalid
     */
    public static Optional<String> pushColorTag(String value) {
        return colorTag(value).map(tag -> "<PUSHRGB:" + tag.substring(5, tag.length() - 1) + ">");
    }

    /**
     * Builds a scoped {@code <PUSHRGB:r,g,b>} tag from a game color.
     *
     * @param color game color with channels in the 0..1 range
     * @return scoped color tag
     * @throws NullPointerException     if {@code color} is null
     * @throws IllegalArgumentException if a color channel is outside the 0..1 range
     */
    public static String pushColorTag(Color color) {
        String tag = colorTag(color);
        return "<PUSHRGB:" + tag.substring(5, tag.length() - 1) + ">";
    }

    /**
     * Returns the tag that restores the previous color after {@code <PUSHRGB:...>}.
     *
     * @return native pop-color tag
     */
    public static String popColorTag() {
        return "<POPRGB>";
    }

    /**
     * Checks whether a value can be resolved into a color tag.
     *
     * @param value color candidate
     * @return {@code true} when {@link #colorTag(String)} resolves the value
     */
    public static boolean isColor(String value) {
        return colorTag(value).isPresent();
    }

    /**
     * Prepends a color tag to a message when the color is valid.
     *
     * @param text  message text
     * @param color color name, channels, hex value, or existing tag
     * @return colored text, or the original text when the color is invalid
     */
    public static String colorize(String text, String color) {
        String message = text == null ? "" : text;
        return colorTag(color)
                .map(tag -> message.isEmpty() ? tag : tag + " " + message)
                .orElse(message);
    }

    /**
     * Prepends a color tag to a message.
     *
     * @param text  message text
     * @param color game color
     * @return colored text
     * @throws NullPointerException     if {@code color} is null
     * @throws IllegalArgumentException if a color channel is outside the 0..1 range
     */
    public static String colorize(String text, Color color) {
        String message = text == null ? "" : text;
        String tag = colorTag(color);
        return message.isEmpty() ? tag : tag + " " + message;
    }

    /**
     * Converts native {@code *color*} and {@code *icon*} chat markup into rich text.
     * <p>
     * This method delegates to {@link ChatUtility#parseStringForChatLog(String)} and is
     * intended for the game thread because the native parser uses shared state.
     *
     * @param text chat text with native markup
     * @return text with native rich-text tags
     */
    public static String parseChatMarkup(String text) {
        return text == null ? "" : parseSpaceSymbols(ChatUtility.parseStringForChatLog(text));
    }

    /**
     * Converts legacy zero-width-space symbols into native {@code <SPACE>} tags.
     * <p>
     * The legacy Avrix chat helper used {@link #SPACE_SYMBOL} because the client's
     * {@code trim()} does not remove it. The native rich-text renderer understands the
     * explicit {@code <SPACE>} tag, so configuration values migrated from the legacy
     * helper can be normalized with this method.
     *
     * @param text text that may contain legacy space symbols
     * @return text with every space symbol replaced by {@code <SPACE>}
     */
    public static String parseSpaceSymbols(String text) {
        return text == null ? "" : text.replace(SPACE_SYMBOL, "<SPACE>");
    }

    /**
     * Converts native chat-bubble markup into {@code [col=...]} and {@code [img=...]} tags.
     * <p>
     * This method delegates to {@link ChatUtility#parseStringForChatBubble(String)} and is
     * intended for the game thread because the native parser uses shared state.
     *
     * @param text chat-bubble text with native markup
     * @return text with chat-bubble tags
     */
    public static String parseChatBubbleMarkup(String text) {
        return text == null ? "" : ChatUtility.parseStringForChatBubble(text);
    }

    /**
     * Appends plain text, escaping characters that the rich-text parser would treat as tags.
     *
     * @param value plain text
     * @return this builder
     */
    public ChatText append(String value) {
        if (value != null) {
            text.append(value.replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace(SPACE_SYMBOL, "<SPACE>"));
        }
        return this;
    }

    /**
     * Appends already formatted rich text without escaping.
     *
     * @param value rich text
     * @return this builder
     */
    public ChatText raw(String value) {
        if (value != null) {
            text.append(value);
        }
        return this;
    }

    /**
     * Appends native {@code *color*} / {@code *icon*} markup after parsing it.
     *
     * @param value native chat markup
     * @return this builder
     */
    public ChatText markup(String value) {
        return raw(parseChatMarkup(value));
    }

    /**
     * Inserts a single line break.
     *
     * @return this builder
     */
    public ChatText line() {
        return raw("<LINE>");
    }

    /**
     * Inserts a paragraph break.
     *
     * @return this builder
     */
    public ChatText paragraph() {
        return raw("<BR>");
    }

    /**
     * Inserts a native horizontal space token.
     *
     * @return this builder
     */
    public ChatText space() {
        return raw("<SPACE>");
    }

    /**
     * Switches to the large centered heading style.
     *
     * @return this builder
     */
    public ChatText heading1() {
        return raw("<H1>");
    }

    /**
     * Switches to the medium left-aligned heading style.
     *
     * @return this builder
     */
    public ChatText heading2() {
        return raw("<H2>");
    }

    /**
     * Switches to the default rich-text style.
     *
     * @return this builder
     */
    public ChatText textStyle() {
        return raw("<TEXT>");
    }

    /**
     * Centers subsequent text.
     *
     * @return this builder
     */
    public ChatText center() {
        return raw("<CENTRE>");
    }

    /**
     * Left-aligns subsequent text.
     *
     * @return this builder
     */
    public ChatText left() {
        return raw("<LEFT>");
    }

    /**
     * Right-aligns subsequent text.
     *
     * @return this builder
     */
    public ChatText right() {
        return raw("<RIGHT>");
    }

    /**
     * Changes the font size for subsequent text.
     *
     * @param size font size
     * @return this builder
     */
    public ChatText size(TextSize size) {
        Objects.requireNonNull(size, "Text size cannot be null");
        return raw("<SIZE:" + size.value() + ">");
    }

    /**
     * Sets a direct color for subsequent text.
     *
     * @param color color name, channels, hex value, or existing tag
     * @return this builder
     */
    public ChatText color(String color) {
        colorTag(color).ifPresent(this::raw);
        return this;
    }

    /**
     * Pushes a direct color onto the chat color stack.
     *
     * @param color color name, channels, hex value, or existing tag
     * @return this builder
     */
    public ChatText pushColor(String color) {
        pushColorTag(color).ifPresent(this::raw);
        return this;
    }

    /**
     * Pushes a game color onto the chat color stack.
     *
     * @param color game color
     * @return this builder
     */
    public ChatText pushColor(Color color) {
        return raw(pushColorTag(color));
    }

    /**
     * Restores the previous chat color.
     *
     * @return this builder
     */
    public ChatText popColor() {
        return raw(popColorTag());
    }

    /**
     * Applies the client good-highlight color.
     *
     * @return this builder
     */
    public ChatText goodHighlight() {
        return raw("<GHC>");
    }

    /**
     * Applies the client bad-highlight color.
     *
     * @return this builder
     */
    public ChatText badHighlight() {
        return raw("<BHC>");
    }

    /**
     * Applies the native red color tag.
     *
     * @return this builder
     */
    public ChatText red() {
        return raw("<RED>");
    }

    /**
     * Applies the native orange color tag.
     *
     * @return this builder
     */
    public ChatText orange() {
        return raw("<ORANGE>");
    }

    /**
     * Applies the native green color tag.
     *
     * @return this builder
     */
    public ChatText green() {
        return raw("<GREEN>");
    }

    /**
     * Sets the indentation of subsequent lines.
     *
     * @param columns indentation in pixels
     * @return this builder
     */
    public ChatText indent(int columns) {
        requireNonNegative(columns, "Indent");
        return raw("<INDENT:" + columns + ">");
    }

    /**
     * Moves the drawing cursor to an absolute X position.
     *
     * @param x target x position in pixels
     * @return this builder
     */
    public ChatText setX(int x) {
        requireNonNegative(x, "X");
        return raw("<SETX:" + x + ">");
    }

    /**
     * Inserts an image using its native texture size.
     *
     * @param texture texture name
     * @return this builder
     */
    public ChatText image(String texture) {
        return raw("<IMAGE:" + requireText(texture, "Texture") + ">");
    }

    /**
     * Inserts an image with explicit dimensions.
     *
     * @param texture texture name
     * @param width   image width in pixels
     * @param height  image height in pixels
     * @return this builder
     */
    public ChatText image(String texture, int width, int height) {
        requireNonNegative(width, "Image width");
        requireNonNegative(height, "Image height");
        return raw("<IMAGE:" + requireText(texture, "Texture") + "," + width + "," + height + ">");
    }

    /**
     * Inserts a centered image using its native texture size.
     *
     * @param texture texture name
     * @return this builder
     */
    public ChatText centeredImage(String texture) {
        return raw("<IMAGECENTRE:" + requireText(texture, "Texture") + ">");
    }

    /**
     * Inserts a centered image with explicit dimensions.
     *
     * @param texture texture name
     * @param width   image width in pixels
     * @param height  image height in pixels
     * @return this builder
     */
    public ChatText centeredImage(String texture, int width, int height) {
        requireNonNegative(width, "Image width");
        requireNonNegative(height, "Image height");
        return raw("<IMAGECENTRE:" + requireText(texture, "Texture") + "," + width + "," + height + ">");
    }

    /**
     * Inserts a centered video placeholder.
     *
     * @param video  video name
     * @param width  video width in pixels
     * @param height video height in pixels
     * @return this builder
     */
    public ChatText centeredVideo(String video, int width, int height) {
        requireNonNegative(width, "Video width");
        requireNonNegative(height, "Video height");
        return raw("<VIDEOCENTRE:" + requireText(video, "Video") + "," + width + "," + height + ">");
    }

    /**
     * Inserts a centered video with an explicit display size.
     *
     * @param video        video name
     * @param width        video width in pixels
     * @param height       video height in pixels
     * @param displayWidth displayed width in pixels
     * @param displayHeight displayed height in pixels
     * @return this builder
     */
    public ChatText centeredVideo(String video, int width, int height, int displayWidth, int displayHeight) {
        requireNonNegative(width, "Video width");
        requireNonNegative(height, "Video height");
        requireNonNegative(displayWidth, "Display width");
        requireNonNegative(displayHeight, "Display height");
        return raw("<VIDEOCENTRE:" + requireText(video, "Video") + "," + width + "," + height
                + "," + displayWidth + "," + displayHeight + ">");
    }

    /**
     * Inserts a joypad icon using its native size.
     *
     * @param command joypad texture command
     * @return this builder
     */
    public ChatText joypad(String command) {
        return raw("<JOYPAD:" + requireText(command, "Joypad command") + ">");
    }

    /**
     * Inserts a joypad icon with explicit dimensions.
     *
     * @param command joypad texture command
     * @param width   icon width in pixels
     * @param height  icon height in pixels
     * @return this builder
     */
    public ChatText joypad(String command, int width, int height) {
        requireNonNegative(width, "Joypad width");
        requireNonNegative(height, "Joypad height");
        return raw("<JOYPAD:" + requireText(command, "Joypad command") + "," + width + "," + height + ">");
    }

    /**
     * Inserts a key-binding placeholder that the client replaces with the bound key name.
     *
     * @param binding key binding identifier
     * @return this builder
     */
    public ChatText keybind(String binding) {
        return raw("<KEY:" + requireText(binding, "Key binding") + ">");
    }

    /**
     * Appends text wrapped in a scoped chat color.
     *
     * @param value plain text
     * @param color scoped color
     * @return this builder
     */
    public ChatText appendColored(String value, String color) {
        Optional<String> pushTag = pushColorTag(color);
        pushTag.ifPresent(this::raw);
        append(value);
        if (pushTag.isPresent()) {
            popColor();
        }
        return this;
    }

    /**
     * Returns the accumulated rich text.
     *
     * @return rich-text string
     */
    public String build() {
        return text.toString();
    }

    /**
     * Returns the accumulated rich text.
     *
     * @return rich-text string
     */
    @Override
    public String toString() {
        return build();
    }

    private static Optional<String> fromHex(String value) {
        String hex = value.substring(1);
        if (hex.length() == 3) {
            hex = "" + hex.charAt(0) + hex.charAt(0)
                    + hex.charAt(1) + hex.charAt(1)
                    + hex.charAt(2) + hex.charAt(2);
        }
        if (hex.length() != 6) {
            return Optional.empty();
        }
        try {
            int rgb = Integer.parseInt(hex, 16);
            return Optional.of(colorTag((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF));
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }

    private static Optional<String> fromTagChannels(String value) {
        String[] parts = value.split(",");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            float red = Float.parseFloat(parts[0].strip());
            float green = Float.parseFloat(parts[1].strip());
            float blue = Float.parseFloat(parts[2].strip());
            return Optional.of(colorTag(red, green, blue));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private static Optional<String> fromChannels(String value) {
        String[] parts = value.split(",");
        if (parts.length != 3) {
            return Optional.empty();
        }

        if (containsDecimal(parts)) {
            try {
                return Optional.of(colorTag(
                        Float.parseFloat(parts[0].strip()),
                        Float.parseFloat(parts[1].strip()),
                        Float.parseFloat(parts[2].strip())
                ));
            } catch (IllegalArgumentException exception) {
                return Optional.empty();
            }
        }

        try {
            return Optional.of(colorTag(
                    Integer.parseInt(parts[0].strip()),
                    Integer.parseInt(parts[1].strip()),
                    Integer.parseInt(parts[2].strip())
            ));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private static boolean containsDecimal(String[] parts) {
        for (String part : parts) {
            if (part.indexOf('.') >= 0) {
                return true;
            }
        }
        return false;
    }

    private static String formatTag(float red, float green, float blue) {
        return "<RGB:" + channel(red) + "," + channel(green) + "," + channel(blue) + ">";
    }

    private static String channel(float value) {
        String formatted = String.format(Locale.ROOT, "%.3f", value);
        while (formatted.endsWith("0")) {
            formatted = formatted.substring(0, formatted.length() - 1);
        }
        if (formatted.endsWith(".")) {
            formatted = formatted.substring(0, formatted.length() - 1);
        }
        return formatted;
    }

    private static void requireByte(int value, String name) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException(name + " channel must be in the 0..255 range");
        }
    }

    private static void requireUnit(float value, String name) {
        if (!Float.isFinite(value) || value < 0.0f || value > 1.0f) {
            throw new IllegalArgumentException(name + " channel must be in the 0..1 range");
        }
    }

    private static void requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || value.contains("<") || value.contains(">")) {
            throw new IllegalArgumentException(name + " must be nonblank and must not contain angle brackets");
        }
        return value;
    }

    /**
     * Font sizes supported by the chat rich-text renderer.
     */
    public enum TextSize {
        /**
         * Small chat text.
         */
        SMALL("small"),

        /**
         * Medium chat text.
         */
        MEDIUM("medium"),

        /**
         * Large chat text.
         */
        LARGE("large"),

        /**
         * Intro-sized text used by full-screen panels.
         */
        INTRO("intro"),

        /**
         * First credits font.
         */
        CREDITS1("credits1"),

        /**
         * Second credits font.
         */
        CREDITS2("credits2");

        private final String value;

        TextSize(String value) {
            this.value = value;
        }

        /**
         * Returns the value accepted by the native {@code <SIZE:...>} tag.
         *
         * @return size tag value
         */
        public String value() {
            return value;
        }
    }
}
