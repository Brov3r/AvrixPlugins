package io.github.brov3r.chatx.chat;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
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
     * Sends composer text to the selected level or executes a command.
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
     * <p>
     * Slash-prefixed input counts as a chat message only for stream commands. Every other
     * command, including Avrix commands with custom prefixes, bypasses the cooldown and
     * channel routing; all remaining input is plain chat text.
     *
     * @param text trimmed composer input
     * @return true for plain text and stream commands, false for commands
     */
    public static boolean isChatMessage(String text) {
        return !isCommandInput(text) || ChatStreamCommand.match(text) != null;
    }

    /**
     * Checks whether the input designates a command rather than plain chat text.
     *
     * @param text trimmed composer input
     * @return true for slash-prefixed input and registered commands with a custom prefix
     */
    private static boolean isCommandInput(String text) {
        return text.startsWith("/") || CommandManager.isCommandRegistered(text);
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
     * <p>
     * Stream commands keep their channel, slash commands and registered custom-prefix commands
     * are dispatched as commands regardless of the selected channel, and only the remaining
     * input is routed to the selected level.
     *
     * @param input composer text, a stream command, or a command with a registered prefix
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
        } else if (isCommandInput(text)) {
            return sendCommand(text);
        }
        return ChatLevels.forRoom(roomId).contains(level) && dispatchLevel(level, text, recipient);
    }

    /**
     * Dispatches a command without routing it through a chat channel.
     * <p>
     * Slash-prefixed input uses the client command dispatcher and may fall back to the vanilla
     * server command packet. Any other input is dispatched only while a command with a custom
     * prefix is still registered; unregistered custom input is rejected instead of being sent
     * as chat text.
     *
     * @param text composer input, optionally with the command prefix
     * @return true when the command was dispatched, false for empty, plain, or unregistered input
     */
    public static boolean sendCommand(String text) {
        String command = text == null ? "" : text.strip();
        if (command.isEmpty()) {
            return false;
        }
        try {
            String result;
            if (command.startsWith("/")) {
                result = CommandManager.handleClientCommand(command, IsoPlayer.getInstance());
                if (result == null) {
                    GameClient.SendCommandToServer(command);
                    return true;
                }
            } else {
                result = CommandManager.dispatchPrefixedCommand(command, true,
                        () -> CommandSource.client(IsoPlayer.getInstance()));
                if (result == null) {
                    return false;
                }
            }
            if (!result.isBlank()) {
                ChatManager.getInstance().showServerChatMessage(result);
            }
            return true;
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to execute chat command", exception);
            return false;
        }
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
                    String target;
                    if (recipient == null) {
                        target = LuaManager.GlobalObject.proceedPM(text);
                    } else {
                        if (recipient.isBlank()) {
                            return false;
                        }
                        target = recipient.strip();
                        ChatManager.getInstance().sendWhisperMessage(target, text);
                    }
                    IsoPlayer player = IsoPlayer.getInstance();
                    return player != null && isWhisperTargetDeliverable(target, player.getUsername());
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

    /**
     * Checks whether a whisper target can receive a message from the local user.
     * <p>
     * The native whisper sender rejects messages addressed to the local user, so such a target
     * must not be reported as dispatched.
     *
     * @param target username resolved by the game, may be null or blank
     * @param username local username, may be null
     * @return true when the target is non-blank and differs from the local username ignoring case
     */
    static boolean isWhisperTargetDeliverable(String target, String username) {
        if (target == null || target.isBlank()) {
            return false;
        }
        return username == null || !target.strip().equalsIgnoreCase(username.strip());
    }
}
