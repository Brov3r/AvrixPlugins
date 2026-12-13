package io.github.brov3r.chatx.ui.message;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds clickable web links in plain chat text.
 *
 * <p>Only HTTP and HTTPS targets are reported. An explicit {@code http://} or {@code https://} prefix is matched
 * ignoring case and accepts any valid zone, while a link written without a scheme (a bare or a {@code www.} domain)
 * must end with one of the popular zones listed in {@link #POPULAR_ZONES}; such a link is reported as HTTPS.
 * International domain names are converted to ASCII with {@link IDN#toASCII(String, int)}, so every target has a
 * punycode host. Any other text, including user-info, e-mail addresses, dotted names, version numbers, non-HTTP
 * schemes, backslashes and control characters, never yields a link.
 *
 * <p>Reported indexes are UTF-16 offsets of the visible link only: surrounding punctuation is excluded, characters
 * that cannot appear inside a URL (quotes, braces, guillemets) already terminate the match, and brackets that are
 * balanced inside the link are kept, so {@code https://example.com/a_(b)} stays intact.
 */
final class ChatLinks {
    private static final String HTTP = "http";
    private static final String HTTPS = "https";
    private static final String HTTP_PREFIX = "http://";
    private static final String HTTPS_PREFIX = "https://";
    private static final String PUNYCODE_PREFIX = "xn--";
    private static final String ASCII_URL_SYMBOLS = "-._~:/?#@!$&()*+,;=%";
    private static final int MAX_HOST_LENGTH = 253;
    private static final int MAX_LABEL_LENGTH = 63;
    private static final int MAX_PORT = 65535;
    private static final int MAX_AUTHORITY_LENGTH = MAX_HOST_LENGTH + 6;

    /**
     * Zones that are recognized for a link written without a scheme.
     */
    private static final Set<String> POPULAR_ZONES = Set.of(
            "com", "ru", "net", "org", "gg", "io", "me", "xn--p1ai", "info", "dev", "app", "co",
            "tv", "be", "pro", "online", "site", "xyz", "ai", "cc", "su", "by", "ua", "kz", "uk",
            "de", "fr", "es", "it", "pl", "br", "ca", "us", "au", "jp", "cn", "in", "eu");

    /**
     * Prevents instantiation of this utility class.
     */
    private ChatLinks() {
    }

    /**
     * A detected web link.
     *
     * @param start  UTF-16 index of the first visible character of the link
     * @param end    UTF-16 index just past the last visible character of the link
     * @param target absolute HTTP or HTTPS target with an ASCII host to open in a browser
     */
    record Link(int start, int end, URI target) {
    }

    /**
     * Finds every web link in the given text.
     *
     * @param text plain text to scan; {@code null} is treated as empty
     * @return immutable list of non-overlapping links ordered by start index, empty when nothing was found
     */
    static List<Link> find(String text) {
        if (text == null || text.indexOf('.') < 0) {
            return List.of();
        }
        List<Link> links = null;
        int index = 0;
        while (index < text.length()) {
            Link link = linkAt(text, index);
            if (link == null) {
                index++;
                continue;
            }
            if (links == null) {
                links = new ArrayList<>(2);
            }
            links.add(link);
            index = link.end();
        }
        return links == null ? List.of() : List.copyOf(links);
    }

    /**
     * Matches a link that starts exactly at the given index.
     *
     * @param text  text to scan
     * @param start candidate start index
     * @return the link that starts at the index, or {@code null} when no valid link starts there
     */
    private static Link linkAt(String text, int start) {
        if (!isStartBoundary(text, start)) {
            return null;
        }

        boolean secure = text.regionMatches(true, start, HTTPS_PREFIX, 0, HTTPS_PREFIX.length());
        boolean explicit = secure || text.regionMatches(true, start, HTTP_PREFIX, 0, HTTP_PREFIX.length());
        int authorityStart = start;
        if (secure) {
            authorityStart += HTTPS_PREFIX.length();
        } else if (explicit) {
            authorityStart += HTTP_PREFIX.length();
        }

        int end = authorityStart;
        int openings = 0;
        int closings = 0;
        while (end < text.length() && isUrlChar(text.charAt(end))) {
            char current = text.charAt(end);
            if (current == '(') {
                openings++;
            } else if (current == ')') {
                closings++;
            }
            end++;
        }
        if (end == authorityStart) {
            return null;
        }
        if (end < text.length() && isTerminator(text.charAt(end))) {
            return null;
        }
        end = trimPunctuation(text, authorityStart, end, Math.max(0, closings - openings));

        int authorityEnd = findAuthorityEnd(text, authorityStart, end);
        if (text.indexOf('.', authorityStart, authorityEnd) < 0
                || text.indexOf('@', authorityStart, authorityEnd) >= 0
                || authorityEnd - authorityStart > MAX_AUTHORITY_LENGTH) {
            return null;
        }

        String authority = text.substring(authorityStart, authorityEnd);
        String host = authority;
        int port = -1;
        int colon = authority.indexOf(':');
        if (colon >= 0) {
            if (authority.indexOf(':', colon + 1) >= 0) {
                return null;
            }
            host = authority.substring(0, colon);
            port = parsePort(authority, colon + 1);
            if (port < 0) {
                return null;
            }
        }
        String asciiHost = asciiHost(host, explicit);
        if (asciiHost == null) {
            return null;
        }

        StringBuilder target = new StringBuilder(asciiHost.length() + end - authorityEnd + 16);
        target.append(explicit && !secure ? HTTP : HTTPS).append("://").append(asciiHost);
        if (port >= 0) {
            target.append(':').append(port);
        }
        target.append(text, authorityEnd, end);
        try {
            return new Link(start, end, new URI(target.toString()));
        } catch (URISyntaxException e) {
            // Illegal path, query or fragment syntax means the text is not a real web URI.
            return null;
        }
    }

    /**
     * Reports whether a candidate may start at the given index.
     *
     * <p>A candidate must start with a host character and must not continue a word, a path, another scheme or a
     * user-info part, so domain fragments of foreign constructs are never extracted.
     *
     * @param text  text to inspect
     * @param start candidate start index
     * @return true when a link may start at the index
     */
    private static boolean isStartBoundary(String text, int start) {
        if (!isHostChar(text.charAt(start))) {
            return false;
        }
        if (start == 0) {
            return true;
        }
        char previous = text.charAt(start - 1);
        return !isHostChar(previous) && previous != '-' && previous != '.' && previous != '/' && previous != ':'
                && previous != '@' && previous != '\\' && previous != '%' && previous != '_';
    }

    /**
     * Finds where the authority of a candidate ends.
     *
     * @param text  text to scan
     * @param start index of the first authority character
     * @param end   index just past the candidate
     * @return index of the first path, query or fragment delimiter, or {@code end} when there is none
     */
    private static int findAuthorityEnd(String text, int start, int end) {
        for (int index = start; index < end; index++) {
            char current = text.charAt(index);
            if (current == '/' || current == '?' || current == '#') {
                return index;
            }
        }
        return end;
    }

    /**
     * Removes sentence punctuation and unmatched closing parentheses from the end of a candidate.
     *
     * @param text           text to scan
     * @param start          index of the first candidate character
     * @param end            index just past the candidate
     * @param excessClosings closing parentheses that have no matching opening one inside the candidate
     * @return index just past the last character that belongs to the link
     */
    private static int trimPunctuation(String text, int start, int end, int excessClosings) {
        while (end > start) {
            char last = text.charAt(end - 1);
            if (last == '.' || last == ',' || last == '!' || last == '?' || last == ';' || last == ':') {
                end--;
            } else if (last == ')' && excessClosings > 0) {
                end--;
                excessClosings--;
            } else {
                return end;
            }
        }
        return end;
    }

    /**
     * Parses a port written after the host.
     *
     * @param authority text that holds the port
     * @param from      index of the first port digit
     * @return the port in the range 1 to 65535, or -1 when it is missing, malformed or out of range
     */
    private static int parsePort(String authority, int from) {
        int length = authority.length() - from;
        if (length < 1 || length > 5) {
            return -1;
        }
        int port = 0;
        for (int index = from; index < authority.length(); index++) {
            char current = authority.charAt(index);
            if (current < '0' || current > '9') {
                return -1;
            }
            port = port * 10 + (current - '0');
        }
        return port >= 1 && port <= MAX_PORT ? port : -1;
    }

    /**
     * Validates a host and converts it to an ASCII form.
     *
     * @param host     host as written in the text
     * @param explicit true when the text spells out the scheme, which allows any valid zone
     * @return lowercase ASCII host, or {@code null} when the host is not a valid web host
     */
    private static String asciiHost(String host, boolean explicit) {
        if (explicit && !host.isEmpty() && isAsciiDigit(host.charAt(0))
                && isAsciiDigit(host.charAt(host.length() - 1)) && isIpv4(host)) {
            return host;
        }
        String ascii;
        try {
            ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES);
        } catch (IllegalArgumentException e) {
            // Non-LDH characters, empty labels or edge hyphens make the host unusable.
            return null;
        }
        ascii = ascii.toLowerCase(Locale.ROOT);
        if (ascii.length() > MAX_HOST_LENGTH) {
            return null;
        }
        String[] labels = ascii.split("\\.", -1);
        if (labels.length < 2) {
            return null;
        }
        for (String label : labels) {
            if (!isValidLabel(label)) {
                return null;
            }
        }
        return isWebZone(labels[labels.length - 1], explicit) ? ascii : null;
    }

    /**
     * Reports whether an ASCII host label follows the DNS rules for a host name.
     *
     * @param label label to validate
     * @return true when the label is 1 to 63 letters, digits or inner hyphens
     */
    private static boolean isValidLabel(String label) {
        int length = label.length();
        if (length == 0 || length > MAX_LABEL_LENGTH) {
            return false;
        }
        if (label.charAt(0) == '-' || label.charAt(length - 1) == '-') {
            return false;
        }
        for (int index = 0; index < length; index++) {
            char current = label.charAt(index);
            if (isAsciiLetter(current)) {
                continue;
            }
            if (current != '-' && (current < '0' || current > '9')) {
                return false;
            }
        }
        return true;
    }

    /**
     * Reports whether a top-level label may end a web link.
     *
     * @param zone     last ASCII label of the host in lowercase
     * @param explicit true when the text spells out the scheme, which allows any valid zone
     * @return true when the zone is a popular one without a scheme, or any alphabetic or punycode zone with one
     */
    private static boolean isWebZone(String zone, boolean explicit) {
        if (!explicit) {
            return POPULAR_ZONES.contains(zone);
        }
        if (zone.startsWith(PUNYCODE_PREFIX)) {
            return zone.length() > PUNYCODE_PREFIX.length();
        }
        if (zone.length() < 2) {
            return false;
        }
        for (int index = 0; index < zone.length(); index++) {
            if (!isAsciiLetter(zone.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Reports whether the given host is a dotted IPv4 address.
     *
     * @param host host to inspect
     * @return true when the host holds exactly four octets in the range 0 to 255
     */
    private static boolean isIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (!isIpv4Octet(part)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Reports whether the given text is a single decimal IPv4 octet.
     *
     * @param part text to inspect
     * @return true when the text is one to three digits without leading zeros and within 0 to 255
     */
    private static boolean isIpv4Octet(String part) {
        int length = part.length();
        if (length < 1 || length > 3 || (length > 1 && part.charAt(0) == '0')) {
            return false;
        }
        int value = 0;
        for (int index = 0; index < length; index++) {
            char current = part.charAt(index);
            if (current < '0' || current > '9') {
                return false;
            }
            value = value * 10 + (current - '0');
        }
        return value <= 255;
    }

    /**
     * Reports whether the character that ends a candidate makes the candidate unusable.
     *
     * <p>A backslash signals a broken or foreign path and any control character except whitespace signals binary
     * text, while a line break is a regular separator between a link and the following text.
     *
     * @param value character right after the candidate
     * @return true when the candidate must be rejected
     */
    private static boolean isTerminator(char value) {
        return value == '\\' || (Character.isISOControl(value) && !Character.isWhitespace(value));
    }

    /**
     * Reports whether the given character may appear inside a link.
     *
     * @param value character to test
     * @return true for letters, digits, marks and the ASCII characters that are legal in a URL
     */
    private static boolean isUrlChar(char value) {
        if (isHostChar(value)) {
            return true;
        }
        return value < 0x80 && ASCII_URL_SYMBOLS.indexOf(value) >= 0;
    }

    /**
     * Reports whether the given character may appear inside a host.
     *
     * @param value character to test
     * @return true for ASCII and international letters, digits and combining marks
     */
    private static boolean isHostChar(char value) {
        if (value < 0x80) {
            return isAsciiLetter(value) || (value >= '0' && value <= '9');
        }
        return Character.isLetterOrDigit(value) || Character.getType(value) == Character.NON_SPACING_MARK;
    }

    /**
     * Reports whether the given character is a decimal digit.
     *
     * @param value character to test
     * @return true for {@code 0} to {@code 9}
     */
    private static boolean isAsciiDigit(char value) {
        return value >= '0' && value <= '9';
    }

    /**
     * Reports whether the given character is a Latin letter.
     *
     * @param value character to test
     * @return true for {@code a} to {@code z} and {@code A} to {@code Z}
     */
    private static boolean isAsciiLetter(char value) {
        return (value >= 'a' && value <= 'z') || (value >= 'A' && value <= 'Z');
    }
}
