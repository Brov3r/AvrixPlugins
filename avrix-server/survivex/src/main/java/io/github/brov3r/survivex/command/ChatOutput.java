package io.github.brov3r.survivex.command;

import com.avrix.api.chat.ChatTextParser;
import com.avrix.api.utils.ChatMessageUtils;
import zombie.characters.IsoPlayer;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat delivery boundary for command replies and plugin alerts.
 * <p>
 * Trusted plugin text keeps its readable markup until it reaches this boundary. The markup is
 * converted to native rich text exactly once here, so combined templates and fragments keep a
 * single base color.
 */
public final class ChatOutput {

    private static final Pattern TAG = Pattern.compile("<([^<>]*)>");
    private static final Set<String> LINE_BREAK_TAGS = Set.of(
            "LINE", "BR", "NL", "NEWLINE", "PARAGRAPH", "P");
    private static final Set<String> PLACEHOLDER_TAGS = Set.of("PLAYER", "NAME", "X", "KEY");
    private static final Set<String> KNOWN_TAGS = Set.of(
            "RGB", "PUSHRGB", "POPRGB", "GHC", "BHC", "SIZE", "H1", "H2", "TEXT",
            "CENTRE", "LEFT", "RIGHT", "INDENT", "SETX", "IMAGE", "IMAGECENTRE", "VIDEOCENTRE",
            "JOYPAD", "KEY", "COLOR", "RED", "ORANGE", "GREEN", "GOOD", "BAD", "FONT", "ALIGN",
            "CENTER", "X", "IMG", "IMAGE-CENTER", "IMG-CENTER", "IMGCENTRE", "VIDEO-CENTER",
            "PAD", "KEYBIND");

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private ChatOutput() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Sends a rendered chat message to one player.
     *
     * @param player  recipient
     * @param message trusted message markup
     * @return {@code true} if the player's connection was ready and the message was submitted
     */
    public static boolean send(final IsoPlayer player, final String message) {
        return ChatMessageUtils.sendMessage(player, render(message));
    }

    /**
     * Broadcasts a rendered highlighted alert to every connected player.
     *
     * @param message trusted alert markup
     * @return {@code true} if the alert was submitted to server chat
     */
    public static boolean alert(final String message) {
        return ChatMessageUtils.broadcastAlert(render(message));
    }

    /**
     * Converts trusted readable markup into native rich text.
     * <p>
     * This is the only place where plugin messages are parsed, so callers must not pass already
     * rendered text here a second time.
     *
     * @param message trusted message markup
     * @return native rich text, or an empty string for {@code null}
     */
    static String render(final String message) {
        return ChatTextParser.parse(message);
    }

    /**
     * Converts a rendered message into tag-free plain text for console and RCON senders.
     * <p>
     * Known rich-text tags are removed, line-break tags become line breaks and {@code <SPACE>}
     * becomes a space; whitespace inside recognized tags is ignored. Usage placeholders such as
     * {@code <player>}, {@code <name>}, {@code <x>}, {@code <text>} and {@code <key>} without
     * arguments, unknown tags and ordinary text are kept as is. No rich-text parser is involved, so
     * spaces, existing line breaks and unmatched angle brackets are preserved exactly.
     *
     * @param message rendered message text
     * @return plain text without known rich-text tags, or an empty string for {@code null}
     */
    static String plain(final String message) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        Matcher matcher = TAG.matcher(message);
        StringBuilder result = new StringBuilder(message.length());
        int last = 0;
        while (matcher.find()) {
            result.append(message, last, matcher.start());
            String replacement = plainTag(matcher.group(1));
            result.append(replacement == null ? matcher.group() : replacement);
            last = matcher.end();
        }
        result.append(message, last, message.length());
        return result.toString();
    }

    /**
     * Resolves one angle-bracket body to its plain-text replacement.
     *
     * @param body tag body without the surrounding angle brackets
     * @return replacement text, an empty string for a removed tag, or {@code null} to keep the tag
     */
    private static String plainTag(final String body) {
        String trimmed = body.strip();
        boolean closing = trimmed.startsWith("/");
        String content = closing ? trimmed.substring(1).strip() : trimmed;
        int separator = content.indexOf(':');
        String name = (separator >= 0 ? content.substring(0, separator) : content).strip();
        String upper = name.toUpperCase(Locale.ROOT);
        boolean hasArguments = separator >= 0;

        if (isPreservedPlaceholder(name, upper, closing, hasArguments)) {
            return null;
        }
        if (!closing && LINE_BREAK_TAGS.contains(upper)) {
            return "\n";
        }
        if (!closing && "SPACE".equals(upper)) {
            return " ";
        }
        boolean removable = LINE_BREAK_TAGS.contains(upper) || "SPACE".equals(upper)
                || KNOWN_TAGS.contains(upper);
        return removable ? "" : null;
    }

    private static boolean isPreservedPlaceholder(final String name, final String upper,
                                                  final boolean closing, final boolean hasArguments) {
        if (closing || hasArguments) {
            return false;
        }
        return "text".equals(name) || PLACEHOLDER_TAGS.contains(upper);
    }

    /**
     * Prepares trusted command metadata such as configured help and usage text.
     * <p>
     * Literal {@code \n} sequences become real line breaks. The auto-generated leading white
     * {@code <RGB:1,1,1>} base tag is removed, while an explicitly configured leading native
     * {@code <RGB:1,1,1>} tag, including a lowercase {@code <rgb:1,1,1>} after whitespace, is kept.
     * Plain metadata and unknown tags such as {@code <player>} therefore remain readable for native
     * command help, which is not delivered through {@link #render(String)}.
     *
     * @param input trusted metadata text
     * @return native command metadata text without an auto-generated base color
     */
    static String metadata(final String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String source = input.replace("\\n", "\n");
        String parsed = ChatTextParser.parse(source);
        String base = ChatTextParser.DEFAULT_COLOR_TAG;
        if (parsed.startsWith(base) && !requestsLeadingDefaultColor(source)) {
            return parsed.substring(base.length());
        }
        return parsed;
    }

    private static boolean requestsLeadingDefaultColor(final String text) {
        int index = 0;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == '\n' || character == '\r' || !Character.isWhitespace(character)) {
                break;
            }
            index++;
        }
        String base = ChatTextParser.DEFAULT_COLOR_TAG;
        return text.regionMatches(true, index, base, 0, base.length());
    }
}
