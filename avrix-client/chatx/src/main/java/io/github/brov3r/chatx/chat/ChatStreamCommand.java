package io.github.brov3r.chatx.chat;

import io.github.brov3r.chatx.ui.message.ChatEntry.Level;

import java.util.List;
import java.util.Locale;

/**
 * Chat stream commands understood by the vanilla chat input, matching {@code ISChat.allChatStreams}.
 */
enum ChatStreamCommand {
    /** Local say chat. */
    SAY(Level.SAY, "/say", "/s"),
    /** Shout chat. */
    YELL(Level.YELL, "/yell", "/y"),
    /** Private whisper chat. */
    WHISPER(Level.WHISPER, "/whisper", "/w"),
    /** Faction chat. */
    FACTION(Level.FACTION, "/faction", "/f"),
    /** Safehouse chat. */
    SAFEHOUSE(Level.SAFEHOUSE, "/safehouse", "/sh"),
    /** General chat. */
    GENERAL(Level.ALL, "/all"),
    /** Admin chat. */
    ADMIN(Level.ADMIN, "/admin", "/a");

    private final List<String> prefixes;
    private final Level level;

    ChatStreamCommand(Level level, String... prefixes) {
        this.level = level;
        this.prefixes = List.of(prefixes);
    }

    /**
     * Finds the command that starts the supplied input.
     *
     * @param text raw composer text
     * @return matching command, or null for plain text
     */
    static ChatStreamCommand match(String text) {
        if (text == null) {
            return null;
        }
        String name = text.substring(0, commandEnd(text)).toLowerCase(Locale.ROOT);
        for (ChatStreamCommand command : values()) {
            if (command.prefixes.contains(name)) {
                return command;
            }
        }
        return null;
    }

    /**
     * Returns the chat level for this command.
     *
     * @return chat level
     */
    Level level() {
        return level;
    }

    /**
     * Removes the command prefix from the supplied input.
     *
     * @param text raw composer text
     * @return message payload without the command prefix
     */
    String payload(String text) {
        return text.substring(commandEnd(text)).strip();
    }

    /**
     * Returns a debug-friendly command name.
     *
     * @return lower-case command name
     */
    String commandName() {
        return prefixes.getFirst();
    }

    private static int commandEnd(String text) {
        int index = 0;
        while (index < text.length() && !Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }
}
