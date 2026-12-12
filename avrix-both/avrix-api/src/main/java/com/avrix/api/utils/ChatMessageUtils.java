package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.chat.defaultChats.ServerChat;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;
import zombie.network.chat.ChatServer;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;

/**
 * Server-side helpers for sending messages through the vanilla chat subsystem.
 * <p>
 * Call these helpers on the server game thread. Server messages and alerts use the
 * server chat in the main tab; admin messages use the admin tab. A successful call
 * hands the message to vanilla chat without confirming client receipt. Broadcasts
 * can be submitted even when no players are online. All send methods return
 * {@code false} before chat initialization. Actor-aware overloads check
 * {@link Capability#DisplayServerMessage} or {@link Capability#AdminChat}.
 */
public final class ChatMessageUtils {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatMessageUtils.class);
    private static final Field SERVER_CHAT_FIELD = findServerChatField();

    private ChatMessageUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Checks whether the server chat subsystem is available.
     *
     * @return {@code true} if the server is running and chat has been initialized
     */
    public static boolean isAvailable() {
        return GameServer.server && ChatServer.isInited();
    }

    /**
     * Sends a server chat message to every player.
     *
     * @param message message text
     * @return {@code true} if the message was submitted to server chat
     */
    public static boolean broadcast(String message) {
        if (!canSend(message)) {
            return false;
        }
        ChatServer.getInstance().sendMessageToServerChat(message.strip());
        return true;
    }

    /**
     * Sends a server chat message to every player after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param message message text
     * @return {@code true} if the actor is allowed and the message was submitted
     */
    public static boolean broadcast(IsoPlayer actor, String message) {
        return PermissionsManager.hasCapability(actor, Capability.DisplayServerMessage)
                && broadcast(message);
    }

    /**
     * Sends a server chat message to a specific player.
     *
     * @param player  target player
     * @param message message text
     * @return {@code true} if the player's connection was ready and the message was submitted
     */
    public static boolean sendMessage(IsoPlayer player, String message) {
        if (player == null) {
            return false;
        }
        return PlayerLookupUtils.getConnection(player)
                .map(connection -> sendMessage(connection, message))
                .orElse(false);
    }

    /**
     * Sends a server chat message to a player by username.
     *
     * @param username target username
     * @param message  message text
     * @return {@code true} if the player was found, their connection was ready, and the message was submitted
     */
    public static boolean sendMessage(String username, String message) {
        return PlayerLookupUtils.getPlayerByUsername(username)
                .map(player -> sendMessage(player, message))
                .orElse(false);
    }

    /**
     * Sends a server chat message to a player after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param target  target player
     * @param message message text
     * @return {@code true} if the actor is allowed, the target's connection was ready, and the message was submitted
     */
    public static boolean sendMessage(IsoPlayer actor, IsoPlayer target, String message) {
        return PermissionsManager.hasCapability(actor, Capability.DisplayServerMessage)
                && sendMessage(target, message);
    }

    /**
     * Sends a server chat message to a specific network connection.
     *
     * @param connection target connection
     * @param message    message text
     * @return {@code true} if the active connection had joined server chat and the message was submitted
     */
    public static boolean sendMessage(UdpConnection connection, String message) {
        if (connection == null || !canSend(message)) {
            return false;
        }
        UdpEngine engine = GameServer.udpEngine;
        if (engine == null || !connection.isFullyConnected()
                || engine.getActiveConnection(connection.getConnectedGUID()) != connection
                || !hasServerChatMember(connection)) {
            return false;
        }
        ChatServer.getInstance().sendMessageToServerChat(connection, message.strip());
        return true;
    }

    /**
     * Sends a highlighted server alert to every player.
     *
     * @param message alert text
     * @return {@code true} if the alert was submitted to server chat
     */
    public static boolean broadcastAlert(String message) {
        if (!canSend(message)) {
            return false;
        }
        ChatServer.getInstance().sendServerAlertMessageToServerChat(message.strip());
        return true;
    }

    /**
     * Sends a highlighted server alert after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param message alert text
     * @return {@code true} if the actor is allowed and the alert was submitted
     */
    public static boolean broadcastAlert(IsoPlayer actor, String message) {
        return PermissionsManager.hasCapability(actor, Capability.DisplayServerMessage)
                && broadcastAlert(message);
    }

    /**
     * Sends a highlighted server alert with a visible signature in the message text.
     * The signature does not need to match an online player. Surrounding whitespace is
     * stripped from the signature and message; internal line breaks are preserved.
     *
     * @param author  name displayed in brackets before the message
     * @param message alert text
     * @return {@code true} if the alert was submitted to server chat
     */
    public static boolean broadcastAlert(String author, String message) {
        if (author == null || author.isBlank() || !canSend(message)) {
            return false;
        }
        ChatServer.getInstance().sendServerAlertMessageToServerChat("[" + author.strip() + "] " + message.strip());
        return true;
    }

    /**
     * Sends a message to the admin chat.
     *
     * @param message message text
     * @return {@code true} if the message was submitted to admin chat
     */
    public static boolean sendAdminMessage(String message) {
        if (!canSend(message)) {
            return false;
        }
        ChatServer.getInstance().sendMessageToAdminChat(message.strip());
        return true;
    }

    /**
     * Sends a message to the admin chat after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param message message text
     * @return {@code true} if the actor is allowed and the message was submitted
     */
    public static boolean sendAdminMessage(IsoPlayer actor, String message) {
        return PermissionsManager.hasCapability(actor, Capability.AdminChat)
                && sendAdminMessage(message);
    }

    private static boolean hasServerChatMember(UdpConnection connection) {
        if (SERVER_CHAT_FIELD == null) {
            return false;
        }
        try {
            return SERVER_CHAT_FIELD.get(null) instanceof ServerChat chat && chat.hasMember(connection);
        } catch (IllegalAccessException ex) {
            LOGGER.warn("Could not check server chat membership", ex);
            return false;
        }
    }

    private static Field findServerChatField() {
        // The game exposes the membership check on ServerChat, but not the server's chat instance.
        try {
            Field field = ChatServer.class.getDeclaredField("serverChat");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException | InaccessibleObjectException | SecurityException ex) {
            LOGGER.warn("Could not access server chat for targeted messages", ex);
            return null;
        }
    }

    /**
     * Validates chat availability and message text.
     *
     * @param message message text
     * @return {@code true} if the message can be sent
     */
    private static boolean canSend(String message) {
        return isAvailable() && message != null && !message.isBlank();
    }
}
