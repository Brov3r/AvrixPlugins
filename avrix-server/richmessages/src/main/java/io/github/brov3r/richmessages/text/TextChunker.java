package io.github.brov3r.richmessages.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits rendered chat messages into UTF-8 safe chunks.
 * <p>
 * Project Zomboid writes chat text with a signed 16-bit byte length, so messages of
 * 32768 bytes or more are dropped by the client. Chunks are split on explicit chat
 * line boundaries first and fall back to code-point boundaries for oversized lines.
 */
public final class TextChunker {
    /**
     * Conservative maximum size of one chat packet in UTF-8 bytes.
     */
    public static final int MAX_MESSAGE_BYTES = 8192;

    private static final String LINE_TAG = "<LINE>";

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

        List<String> chunks = new ArrayList<>();
        for (String line : splitLines(text)) {
            if (!line.isEmpty()) {
                appendChunks(line, maxBytes, chunks);
            }
        }
        return chunks.isEmpty() ? List.of() : List.copyOf(chunks);
    }

    private static List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int index = 0;
        while (index < text.length()) {
            if (text.regionMatches(true, index, LINE_TAG, 0, LINE_TAG.length())) {
                lines.add(current.toString());
                current.setLength(0);
                index += LINE_TAG.length();
                continue;
            }
            char character = text.charAt(index);
            if (character == '\r' || character == '\n') {
                lines.add(current.toString());
                current.setLength(0);
                index++;
                if (character == '\r' && index < text.length() && text.charAt(index) == '\n') {
                    index++;
                }
                continue;
            }
            current.append(character);
            index++;
        }
        lines.add(current.toString());
        return lines;
    }

    private static void appendChunks(String line, int maxBytes, List<String> chunks) {
        if (utf8Length(line) <= maxBytes) {
            chunks.add(line);
            return;
        }

        int start = 0;
        while (start < line.length()) {
            int position = start;
            int bytes = 0;
            boolean insideTag = false;
            while (position < line.length()) {
                int codePoint = line.codePointAt(position);
                int codePointBytes = utf8Length(codePoint);
                if (codePoint == '<') {
                    insideTag = true;
                }
                if (bytes + codePointBytes > maxBytes && !insideTag && position > start) {
                    break;
                }
                bytes += codePointBytes;
                if (codePoint == '>') {
                    insideTag = false;
                }
                position += Character.charCount(codePoint);
            }
            if (position == start) {
                position = start + Character.charCount(line.codePointAt(start));
            }
            chunks.add(line.substring(start, position));
            start = position;
        }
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
}
