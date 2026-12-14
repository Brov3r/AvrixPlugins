package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.mixins.ChatChannelsAccessor;
import io.github.brov3r.citizens.npc.Citizen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.chat.ChatBase;
import zombie.chat.ChatMessage;
import zombie.core.raknet.UdpConnection;
import zombie.network.chat.ChatType;

import java.util.HashMap;

/**
 * Sends private citizen speech through the server say chat channel.
 */
public final class CitizenSpeech {

    private static final Logger LOGGER = LoggerFactory.getLogger(CitizenSpeech.class);
    private static final int MAX_TEXT_LENGTH = 256;
    private static final String AUTHOR_PREFIX = "NPC_";

    /**
     * Prevents instantiation of the static speech helper.
     */
    private CitizenSpeech() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Sends one citizen speech message privately to the given connection through the say channel.
     *
     * <p>The message is sent with the author {@code NPC_<citizen name>} so the receiving client can
     * attribute the speech bubble to the matching citizen player. The message is rejected when the
     * text is blank or longer than 256 characters, when the say channel is unavailable or disabled,
     * or when the connection is not a member of the say channel.</p>
     *
     * @param connection client connection that should receive the speech message
     * @param npc citizen speaking the message
     * @param text message text to send
     * @return true when the message was sent to the connection, false otherwise
     */
    public static boolean say(UdpConnection connection, Citizen npc, String text) {
        if (connection == null || npc == null || text == null || text.isBlank()) {
            return false;
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            LOGGER.warn("Citizen speech from {} rejected because it exceeds {} characters",
                    npc.name(), MAX_TEXT_LENGTH);
            return false;
        }
        try {
            HashMap<ChatType, ChatBase> channels = ChatChannelsAccessor.getDefaultChats();
            if (channels == null) {
                LOGGER.warn("Citizen speech from {} dropped because the chat channels are unavailable",
                        npc.name());
                return false;
            }
            ChatBase sayChat = channels.get(ChatType.say);
            if (sayChat == null) {
                LOGGER.warn("Citizen speech from {} dropped because the say channel is unavailable",
                        npc.name());
                return false;
            }
            if (!sayChat.isEnabled()) {
                LOGGER.debug("Citizen speech from {} dropped because the say channel is disabled",
                        npc.name());
                return false;
            }
            if (!sayChat.hasMember(connection)) {
                LOGGER.debug("Citizen speech from {} dropped because the connection is not a say channel member",
                        npc.name());
                return false;
            }
            ChatMessage message = sayChat.createMessage(text);
            message.setAuthor(AUTHOR_PREFIX + npc.name());
            sayChat.sendMessageToPlayer(connection, message);
            return true;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to send citizen speech from {}", npc.name(), e);
            return false;
        }
    }
}
