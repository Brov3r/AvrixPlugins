package com.avrix.api.chat;

import zombie.network.chat.ChatType;

import java.util.Objects;

/**
 * Snapshot of a message after the server's chat routing call. It does not confirm delivery to a client.
 *
 * @param author  game-supplied author name or announcement label, or {@code null} if absent or withheld
 * @param channel native chat channel; it does not identify a particular private conversation
 * @param source  player chat or server announcement
 * @param text    processed server text before client rendering, or {@code null} for a restricted player channel
 */
public record ChatMessageRouted(String author, ChatType channel, Source source, String text) {
    /**
     * Identifies the server route that handled the message.
     */
    public enum Source {
        /** A player message accepted by the server chat packet handler. */
        PLAYER,
        /** A broadcast through the native server announcement channel. */
        SERVER_ANNOUNCEMENT
    }

    /**
     * Creates a snapshot and withholds the author and text from restricted player channels.
     * Player text is exposed only for general chat and local say/shout.
     *
     * @throws NullPointerException if the channel or source is null
     */
    public ChatMessageRouted {
        Objects.requireNonNull(channel, "Chat channel cannot be null");
        Objects.requireNonNull(source, "Chat source cannot be null");
        if (source == Source.PLAYER && !exposesPlayerContent(channel)) {
            author = null;
            text = null;
        }
    }

    static boolean exposesPlayerContent(ChatType channel) {
        return channel == ChatType.general || channel == ChatType.say || channel == ChatType.shout;
    }
}
