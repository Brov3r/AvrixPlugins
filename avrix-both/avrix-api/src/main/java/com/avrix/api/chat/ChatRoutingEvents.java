package com.avrix.api.chat;

import com.avrix.api.chat.ChatMessageRouted.Source;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import zombie.chat.ChatMessage;
import zombie.network.chat.ChatType;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects native chat routing notifications until the chat registry monitor has been released.
 */
public final class ChatRoutingEvents {
    private static final ThreadLocal<Batch> PENDING = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> COMMAND_REPLY = new ThreadLocal<>();

    private ChatRoutingEvents() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Runs the native player packet route and publishes its completed routing notifications on the caller's thread.
     *
     * @param monitor native chat registry monitor
     * @param process native packet handler
     */
    public static void observePlayerPacket(Object monitor, Runnable process) {
        if (PENDING.get() != null || Thread.holdsLock(monitor)) {
            process.run();
            return;
        }
        Batch batch = new Batch();
        PENDING.set(batch);
        try {
            process.run();
        } finally {
            PENDING.remove();
            batch.notifications.forEach(ChatRoutingEvents::publish);
        }
    }

    /**
     * Marks the processed message that the player packet passed to the native chat router.
     *
     * @param message message passed by the packet handler after native moderation
     * @param route native routing call
     */
    public static void forwardPlayerMessage(ChatMessage message, Runnable route) {
        Batch batch = PENDING.get();
        if (batch == null) {
            route.run();
            return;
        }
        ChatMessage previous = batch.playerMessage;
        batch.playerMessage = message;
        try {
            route.run();
        } finally {
            batch.playerMessage = previous;
        }
    }

    /**
     * Captures a player message after the game has run the channel's member routing.
     *
     * @param channel native channel that routed the message
     * @param message message after native moderation and routing
     */
    public static void playerRouted(ChatType channel, ChatMessage message) {
        Batch batch = PENDING.get();
        if (batch == null || batch.playerMessage != message
                || !EventManager.hasListeners(AvrixEvents.CHAT_MESSAGE_ROUTED)) {
            return;
        }
        batch.playerMessage = null;
        boolean expose = ChatMessageRouted.exposesPlayerContent(channel);
        batch.notifications.add(new ChatMessageRouted(expose ? message.getAuthor() : null, channel, Source.PLAYER,
                expose ? message.getText() : null));
    }

    /**
     * Captures a completed server broadcast, deferring publication if it was called from a player chat route.
     *
     * @param monitor native chat registry monitor
     * @param message native server announcement
     */
    public static void announcementRouted(Object monitor, ChatMessage message) {
        if (COMMAND_REPLY.get() != null || !EventManager.hasListeners(AvrixEvents.CHAT_MESSAGE_ROUTED)) {
            return;
        }
        Batch batch = PENDING.get();
        if (Thread.holdsLock(monitor) && batch == null) {
            return;
        }
        String author = message.isServerAuthor() ? null : message.getAuthor();
        ChatMessageRouted context = new ChatMessageRouted(author, ChatType.server, Source.SERVER_ANNOUNCEMENT,
                message.getText());
        if (batch != null) {
            batch.notifications.add(context);
        } else {
            publish(context);
        }
    }

    /**
     * Runs the game's broadcast of a command reply without treating it as an announcement.
     *
     * @param reply native command reply routing call
     */
    public static void forwardCommandReply(Runnable reply) {
        if (COMMAND_REPLY.get() != null) {
            reply.run();
            return;
        }
        COMMAND_REPLY.set(true);
        try {
            reply.run();
        } finally {
            COMMAND_REPLY.remove();
        }
    }

    private static void publish(ChatMessageRouted context) {
        EventManager.publish(AvrixEvents.CHAT_MESSAGE_ROUTED, context);
    }

    private static final class Batch {
        private final List<ChatMessageRouted> notifications = new ArrayList<>();
        private ChatMessage playerMessage;
    }
}
