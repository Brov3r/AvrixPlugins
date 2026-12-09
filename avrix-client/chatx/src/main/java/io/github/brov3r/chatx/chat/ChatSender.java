package io.github.brov3r.chatx.chat;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import com.avrix.api.commands.CommandManager;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.Lua.LuaManager;
import zombie.network.GameClient;

/**
 * Routes composer text through the vanilla chat commands and chat manager.
 */
public final class ChatSender {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatSender.class);

    private ChatSender() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Sends composer text to the selected level or executes a slash command.
     *
     * @param input raw composer text
     * @param level selected chat level
     * @return true when the input was recognized and dispatched
     */
    public static boolean send(String input, ChatEntry.Level level) {
        return send(input, level, level == ChatEntry.Level.ADMIN ? 1 : 0);
    }

    /**
     * Identifies input subject to the game's chat message cooldown.
     * @param text trimmed composer input
     * @return true for plain text and stream commands
     */
    public static boolean isChatMessage(String text) {
        return !text.startsWith("/") || ChatStreamCommand.match(text) != null;
    }

    /**
     * Dispatches commands independently of the selected channel and validates the room for chat text.
     * @param input composer text
     * @param level selected channel for plain text
     * @param roomId zero-based ID of the active game room
     * @return true when the input was dispatched
     */
    public static boolean send(String input, ChatEntry.Level level, int roomId) {
        return send(input, level, roomId, null);
    }

    /**
     * Sends composer text, using a separate recipient for plain private messages.
     * @param input composer text or explicit slash command
     * @param level selected channel
     * @param roomId zero-based game room ID
     * @param recipient target username, or null for the native inline whisper syntax
     * @return true when the input was dispatched
     */
    public static boolean send(String input, ChatEntry.Level level, int roomId, String recipient) {
        String text = input == null ? "" : input.strip();
        if (text.isEmpty()) {
            return false;
        }
        ChatStreamCommand command = ChatStreamCommand.match(text);
        if (command != null) {
            String payload = command.payload(text);
            if (payload.isEmpty()) {
                return false;
            }
            level = command.level();
            recipient = null;
            text = payload;
            int target = level == ChatEntry.Level.ADMIN ? 1 : 0;
            if (target != roomId) {
                LuaManager.GlobalObject.showWrongChatTabMessage(roomId, target, command.commandName());
                return false;
            }
        } else if (text.startsWith("/")) {
            try {
                String result = CommandManager.handleClientCommand(text, IsoPlayer.getInstance());
                if (result == null) {
                    GameClient.SendCommandToServer(text);
                } else if (!result.isBlank()) {
                    ChatManager.getInstance().showServerChatMessage(result);
                }
                return true;
            } catch (RuntimeException exception) {
                LOGGER.warn("Failed to execute chat command {}", text, exception);
                return false;
            }
        }
        return ChatLevels.forRoom(roomId).contains(level) && dispatchLevel(level, text, recipient);
    }

    private static boolean dispatchLevel(ChatEntry.Level level, String text, String recipient) {
        try {
            switch (level) {
                case ALL -> LuaManager.GlobalObject.processGeneralMessage(text);
                case SAY -> LuaManager.GlobalObject.processSayMessage(text);
                case YELL -> LuaManager.GlobalObject.processShoutMessage(text);
                case ADMIN -> LuaManager.GlobalObject.ProcessAdminChatMessage(text);
                case SAFEHOUSE -> LuaManager.GlobalObject.ProcessSafehouseMessage(text);
                case FACTION -> LuaManager.GlobalObject.ProceedFactionMessage(text);
                case WHISPER -> {
                    if (recipient == null) {
                        return !LuaManager.GlobalObject.proceedPM(text).isEmpty();
                    }
                    if (recipient.isBlank()) {
                        return false;
                    }
                    ChatManager.getInstance().sendWhisperMessage(recipient.strip(), text);
                }
                default -> {
                    LOGGER.warn("Unsupported chat level {}", level);
                    return false;
                }
            }
            return true;
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to send chat message to {}", level, exception);
            return false;
        }
    }
}
