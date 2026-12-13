package io.github.brov3r.chatx.ui.message;

import com.lixui.graphics.Color;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Immutable matcher for explicit {@code @username} mentions and known player names in chat markup.
 *
 * <p>An explicit mention starts with {@code @} that is not preceded by a letter, digit, combining
 * mark, underscore, dot, hyphen or another {@code @}. A known player name may appear with or without
 * the {@code @} prefix. Both forms require a token boundary, so a name never matches inside a longer
 * e-mail address, a dotted name, a hyphenated word or another name. Combining marks are allowed
 * after the first character of every name segment, and sentence punctuation is never swallowed.
 */
public final class ChatMentions {
    private static final Color MENTION_COLOR = Color.hex("#FFC857");
    private static final String NAME = "[\\p{L}\\p{N}_][\\p{L}\\p{N}\\p{M}_]*";
    private static final String FALLBACK = "@(" + NAME + "(?:[.\\-]" + NAME + ")*+)";
    private static final String PREFIX = "(?<![\\p{L}\\p{N}\\p{M}_.@\\-])";
    private static final String SUFFIX = "(?![\\p{L}\\p{N}\\p{M}_@\\-]|\\.(?=[\\p{L}\\p{N}\\p{M}_]))";

    /**
     * Default matcher that recognizes only explicit {@code @username} mentions.
     */
    public static final ChatMentions EXPLICIT = new ChatMentions("");

    private final Pattern pattern;

    private ChatMentions(String known) {
        this.pattern = Pattern.compile(
                PREFIX + "(?:" + (known.isEmpty() ? "" : "@?(" + known + ")|") + FALLBACK + ")" + SUFFIX,
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /**
     * Creates a matcher that recognizes the given player names with or without an {@code @} prefix.
     *
     * <p>{@code null} and blank names are ignored. The list is copied, duplicates are removed and
     * longer names are matched first, so a full name wins over a shorter one with the same prefix.
     *
     * @param usernames player names to recognize; {@code null} is treated as empty
     * @return matcher for the given snapshot, or {@link #EXPLICIT} when no valid name is present
     */
    public static ChatMentions forPlayers(Collection<String> usernames) {
        if (usernames == null) {
            return EXPLICIT;
        }
        String known = usernames.stream()
                .filter(username -> username != null && !username.isBlank())
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote)
                .collect(Collectors.joining("|"));
        return known.isEmpty() ? EXPLICIT : new ChatMentions(known);
    }

    /**
     * Reports whether chat markup mentions the given player by name or explicit {@code @name}.
     *
     * <p>A blank or {@code null} name never matches.
     *
     * @param markup   chat markup to scan; {@code null} is treated as empty
     * @param username player name to look for
     * @return true when the exact name is present with or without the {@code @} prefix
     */
    public static boolean mentions(String markup, String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        return forPlayers(List.of(username)).mentionsPlayer(markup, username);
    }

    /**
     * Reports whether chat markup addresses the given player with this matcher.
     *
     * <p>The whole matched name is compared ignoring case and must equal the requested name, either
     * with or without the {@code @} prefix. Known names from longer alternatives win, so a full
     * known name such as {@code Bob Smith} is never reported as a mention of {@code Bob}. Explicit
     * {@code @name} mentions of names unknown to this matcher are still recognized.
     *
     * @param markup   chat markup to scan; {@code null} is treated as empty
     * @param username player name to look for; a blank name never matches
     * @return true when this matcher addresses exactly this player
     */
    public boolean mentionsPlayer(String markup, String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String text = plainText(ChatMarkupParser.parse(markup, Color.WHITE));
        Matcher matcher = pattern.matcher(maskLinks(text, ChatLinks.find(text)));
        while (matcher.find()) {
            // The fallback is group 2 only when a known-name group precedes it.
            String matched = matcher.group(1);
            if (matched == null) {
                matched = matcher.group(2);
            }
            if (matched != null && matched.equalsIgnoreCase(username)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Splits the given runs around explicit mentions and accents every mention with the accent color.
     *
     * @param runs parsed chat runs to highlight
     * @return runs in source order where mention fragments use the accent color
     */
    static List<ChatMarkupParser.Run> highlight(List<ChatMarkupParser.Run> runs) {
        return EXPLICIT.highlightNames(runs);
    }

    /**
     * Splits the given runs around known player names and explicit mentions.
     *
     * @param runs parsed chat runs to highlight
     * @return runs in source order where matched fragments use the accent color
     */
    List<ChatMarkupParser.Run> highlightNames(List<ChatMarkupParser.Run> runs) {
        String text = plainText(runs);
        return highlightNames(runs, text, ChatLinks.find(text));
    }

    /**
     * Splits the given runs around known player names and explicit mentions outside web links.
     *
     * <p>Matches are located in the joined plain text with link ranges masked, then applied to each
     * run by intersection, so a name split across colored runs is highlighted in every run while
     * keeping its size, the surrounding colors and symbol flags. Symbol runs are copied unchanged.
     *
     * @param runs  parsed chat runs to highlight
     * @param text  plain text of the runs, used for link-aware matching
     * @param links web links found in the same text; their ranges are never treated as names
     * @return runs in source order where matched fragments use the accent color
     */
    List<ChatMarkupParser.Run> highlightNames(List<ChatMarkupParser.Run> runs, String text,
                                              List<ChatLinks.Link> links) {
        if (runs.isEmpty()) {
            return runs;
        }
        if (this == EXPLICIT && !containsMentionMarker(runs)) {
            return runs;
        }
        Matcher matcher = pattern.matcher(maskLinks(text, links));
        if (!matcher.find()) {
            return runs;
        }

        List<ChatMarkupParser.Run> highlighted = new ArrayList<>(runs.size() + 1);
        int offset = 0;
        boolean active = true;
        for (ChatMarkupParser.Run run : runs) {
            String value = run.text();
            int runStart = offset;
            int runEnd = offset + value.length();
            offset = runEnd;
            if (run.symbol()) {
                highlighted.add(run);
                continue;
            }
            while (active && matcher.end() <= runStart) {
                active = matcher.find();
            }
            if (!active || matcher.start() >= runEnd) {
                highlighted.add(run);
                continue;
            }

            int cursor = runStart;
            while (active && matcher.start() < runEnd) {
                int start = Math.max(matcher.start(), runStart);
                int end = Math.min(matcher.end(), runEnd);
                if (start < end) {
                    if (start > cursor) {
                        highlighted.add(new ChatMarkupParser.Run(
                                value.substring(cursor - runStart, start - runStart), run.color(), run.size(), false));
                    }
                    highlighted.add(new ChatMarkupParser.Run(
                            value.substring(start - runStart, end - runStart),
                            MENTION_COLOR, run.size(), false));
                    cursor = end;
                }
                if (end < matcher.end()) {
                    break;
                }
                active = matcher.find();
            }
            if (cursor < runEnd) {
                highlighted.add(new ChatMarkupParser.Run(
                        value.substring(cursor - runStart), run.color(), run.size(), false));
            }
        }
        return List.copyOf(highlighted);
    }

    /**
     * Joins the literal text of all runs, ignoring colors and markup.
     *
     * @param runs runs to join
     * @return concatenated run text in source order
     */
    static String plainText(List<ChatMarkupParser.Run> runs) {
        StringBuilder text = new StringBuilder();
        for (ChatMarkupParser.Run run : runs) {
            text.append(run.text());
        }
        return text.toString();
    }

    private static String maskLinks(String text, List<ChatLinks.Link> links) {
        if (links == null || links.isEmpty()) {
            return text;
        }
        // Keep UTF-16 offsets intact so run intersection stays aligned with the original text.
        char[] masked = text.toCharArray();
        for (ChatLinks.Link link : links) {
            int start = Math.max(0, link.start());
            int end = Math.min(masked.length, link.end());
            for (int index = start; index < end; index++) {
                masked[index] = '\u0000';
            }
        }
        return new String(masked);
    }

    private static boolean containsMentionMarker(List<ChatMarkupParser.Run> runs) {
        for (ChatMarkupParser.Run run : runs) {
            if (run.text().indexOf('@') >= 0) {
                return true;
            }
        }
        return false;
    }
}
