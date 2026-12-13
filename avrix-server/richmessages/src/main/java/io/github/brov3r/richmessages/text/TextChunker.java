package io.github.brov3r.richmessages.text;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits rendered chat messages into UTF-8 safe chunks.
 * <p>
 * Project Zomboid writes chat text with a signed 16-bit byte length, so messages of
 * 32768 bytes or more are dropped by the client. Chunks are split on explicit chat
 * line boundaries first and fall back to code-point boundaries for oversized lines.
 * Native color state is repeated at the beginning of every continuation chunk so that
 * text keeps its color after a line or byte boundary.
 */
public final class TextChunker {
    /**
     * Conservative maximum size of one chat packet in UTF-8 bytes.
     */
    public static final int MAX_MESSAGE_BYTES = 8192;

    private static final String LINE_TAG = "<LINE>";
    private static final String RGB_TAG_PREFIX = "<RGB:";
    private static final String PUSH_RGB_TAG_PREFIX = "<PUSHRGB:";
    private static final String POP_RGB_TAG = "<POPRGB>";
    private static final String SPACE_TAG = "<SPACE>";
    private static final String GOOD_HIGHLIGHT_TAG = "<GHC>";
    private static final String BAD_HIGHLIGHT_TAG = "<BHC>";
    private static final Pattern COLOR_TAG_PATTERN = Pattern.compile(
            "<(PUSH)?RGB:(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)>",
            Pattern.CASE_INSENSITIVE);
    private static final char TAG_OPEN = '<';
    private static final char TAG_CLOSE = '>';
    private static final char CARRIAGE_RETURN = '\r';
    private static final char LINE_FEED = '\n';

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private TextChunker() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Splits text into chunks no larger than the supplied UTF-8 byte limit.
     *
     * @param text     rendered text, or {@code null}
     * @param maxBytes maximum UTF-8 size of one chunk
     * @return ordered chunks; empty when there is no visible text
     * @throws IllegalArgumentException when {@code maxBytes} is smaller than one code point
     */
    public static List<String> split(String text, int maxBytes) {
        if (maxBytes < 4) {
            throw new IllegalArgumentException("maxBytes must be at least 4");
        }
        if (text == null || text.isEmpty()) {
            return List.of();
        }

        ChunkBuilder builder = new ChunkBuilder(maxBytes);
        int index = 0;
        while (index < text.length()) {
            if (text.regionMatches(true, index, LINE_TAG, 0, LINE_TAG.length())) {
                builder.flush();
                index += LINE_TAG.length();
                continue;
            }
            char character = text.charAt(index);
            if (character == CARRIAGE_RETURN || character == LINE_FEED) {
                builder.flush();
                index++;
                if (character == CARRIAGE_RETURN && index < text.length()
                        && text.charAt(index) == LINE_FEED) {
                    index++;
                }
                continue;
            }
            if (character == TAG_OPEN) {
                int end = findTagEnd(text, index);
                if (end >= 0) {
                    builder.tag(text.substring(index, end + 1));
                    index = end + 1;
                    continue;
                }
                builder.codePoint(TAG_OPEN);
                index++;
                continue;
            }
            int codePoint = text.codePointAt(index);
            builder.codePoint(codePoint);
            index += Character.charCount(codePoint);
        }
        builder.flush();
        return builder.result();
    }

    private static int findTagEnd(String text, int start) {
        for (int index = start + 1; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == TAG_CLOSE) {
                return index;
            }
            if (character == TAG_OPEN || character == CARRIAGE_RETURN || character == LINE_FEED) {
                return -1;
            }
        }
        return -1;
    }

    private static int utf8Length(String text) {
        int bytes = 0;
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            bytes += utf8Length(codePoint);
            index += Character.charCount(codePoint);
        }
        return bytes;
    }

    private static int utf8Length(int codePoint) {
        if (codePoint < 0x80) {
            return 1;
        }
        if (codePoint < 0x800) {
            return 2;
        }
        if (codePoint < 0x10000) {
            return 3;
        }
        return 4;
    }

    private static final class ChunkBuilder {
        private final int maxBytes;
        private final List<String> chunks = new ArrayList<>();
        private final StringBuilder body = new StringBuilder();
        private final StringBuilder prefix = new StringBuilder();
        private final Deque<Integer> pushOffsets = new ArrayDeque<>();
        private final Deque<Integer> highlightOffsets = new ArrayDeque<>();
        private final Deque<String> activeColors = new ArrayDeque<>();
        private int highlightStart = -1;
        private String activeColor = "";
        private int bodyBytes;
        private boolean hasContent;

        private ChunkBuilder(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        private void codePoint(int codePoint) {
            int bytes = utf8Length(codePoint);
            makeRoom(bytes);
            body.appendCodePoint(codePoint);
            bodyBytes += bytes;
            if (!Character.isWhitespace(codePoint)) {
                hasContent = true;
            }
        }

        private void tag(String tag) {
            if (POP_RGB_TAG.equalsIgnoreCase(tag)) {
                pop(tag);
                return;
            }
            if (GOOD_HIGHLIGHT_TAG.equalsIgnoreCase(tag)) {
                highlight(tag, GOOD_HIGHLIGHT_TAG);
                return;
            }
            if (BAD_HIGHLIGHT_TAG.equalsIgnoreCase(tag)) {
                highlight(tag, BAD_HIGHLIGHT_TAG);
                return;
            }
            Matcher matcher = COLOR_TAG_PATTERN.matcher(tag);
            if (matcher.matches()) {
                color(tag, matcher.group(2) + "," + matcher.group(3) + "," + matcher.group(4),
                        matcher.group(1) != null);
                return;
            }
            if (append(tag) && !SPACE_TAG.equalsIgnoreCase(tag)) {
                hasContent = true;
            }
        }

        private void color(String tag, String color, boolean push) {
            if (!append(tag)) {
                return;
            }
            if (push) {
                pushOffsets.addLast(prefix.length());
                highlightOffsets.addLast(highlightStart);
                activeColors.addLast(activeColor);
                highlightStart = -1;
                activeColor = RGB_TAG_PREFIX + color + TAG_CLOSE;
                prefix.append(PUSH_RGB_TAG_PREFIX).append(color).append(TAG_CLOSE);
                return;
            }
            boolean hasPush = !pushOffsets.isEmpty();
            prefix.setLength(hasPush ? pushOffsets.getLast() : 0);
            highlightStart = -1;
            activeColor = RGB_TAG_PREFIX + color + TAG_CLOSE;
            prefix.append(hasPush ? PUSH_RGB_TAG_PREFIX : RGB_TAG_PREFIX)
                    .append(color).append(TAG_CLOSE);
        }

        private void pop(String tag) {
            if (!append(tag)) {
                return;
            }
            if (!pushOffsets.isEmpty()) {
                prefix.setLength(pushOffsets.removeLast());
                highlightStart = highlightOffsets.removeLast();
                activeColor = activeColors.removeLast();
            }
        }

        private void highlight(String tag, String normalized) {
            if (!append(tag)) {
                return;
            }
            if (pushOffsets.isEmpty()) {
                prefix.setLength(0);
                highlightStart = -1;
            } else if (highlightStart >= 0) {
                prefix.setLength(highlightStart);
            } else {
                highlightStart = prefix.length();
            }
            activeColor = normalized;
            prefix.append(normalized);
        }

        private boolean append(String tag) {
            int bytes = utf8Length(tag);
            if (bytes > maxBytes) {
                flush();
                appendRaw(tag);
                return false;
            }
            makeRoom(bytes);
            body.append(tag);
            bodyBytes += bytes;
            return true;
        }

        private void makeRoom(int bytes) {
            if (bodyBytes + bytes > maxBytes) {
                flush();
            }
            if (body.length() == 0) {
                addPrefix(bytes);
            }
        }

        private void addPrefix(int bytes) {
            if (prefix.length() + bytes <= maxBytes) {
                body.append(prefix);
                bodyBytes = prefix.length();
            } else if (activeColor.length() + bytes <= maxBytes) {
                body.append(activeColor);
                bodyBytes = activeColor.length();
            }
        }

        private void flush() {
            if (hasContent && body.length() > 0) {
                chunks.add(body.toString());
            }
            body.setLength(0);
            bodyBytes = 0;
            hasContent = false;
        }

        private List<String> result() {
            return chunks.isEmpty() ? List.of() : List.copyOf(chunks);
        }

        private void appendRaw(String text) {
            int start = 0;
            while (start < text.length()) {
                int position = start;
                int bytes = 0;
                while (position < text.length()) {
                    int codePoint = text.codePointAt(position);
                    int codePointBytes = utf8Length(codePoint);
                    if (bytes + codePointBytes > maxBytes) {
                        break;
                    }
                    bytes += codePointBytes;
                    position += Character.charCount(codePoint);
                }
                if (position == start) {
                    position = start + Character.charCount(text.codePointAt(start));
                }
                chunks.add(text.substring(start, position));
                start = position;
            }
        }
    }
}
