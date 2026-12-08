package io.github.brov3r.chatx.chat;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import zombie.chat.ChatManager;
import zombie.chat.ChatUtility;
import zombie.network.chat.ChatType;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves which chat levels the local player may use on the current server.
 */
public final class ChatLevels {
    private static final List<ChatEntry.Level> MAIN_STREAMS = List.of(ChatEntry.Level.SAY,
            ChatEntry.Level.YELL, ChatEntry.Level.WHISPER, ChatEntry.Level.FACTION,
            ChatEntry.Level.SAFEHOUSE, ChatEntry.Level.ALL);

    /**
     * Returns enabled composer channels in vanilla cycling order for a game room.
     * @param id zero-based game room ID
     * @return permitted channels, empty for an unrecognized room
     */
    public static List<ChatEntry.Level> forRoom(int id) {
        return switch (id) {
            case 0 -> MAIN_STREAMS.stream().filter(ChatLevels::isAvailable).toList();
            case 1 -> isAvailable(ChatEntry.Level.ADMIN) ? List.of(ChatEntry.Level.ADMIN) : List.of();
            default -> List.of();
        };
    }

    private ChatLevels() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns the allowed levels in declaration order.
     *
     * @return immutable level list, containing at least {@code Say}
     */
    public static List<ChatEntry.Level> available() {
        List<ChatEntry.Level> levels = new ArrayList<>();
        for (ChatEntry.Level level : ChatEntry.Level.values()) {
            if (isAvailable(level)) {
                levels.add(level);
            }
        }
        if (levels.isEmpty()) {
            levels.add(ChatEntry.Level.SAY);
        }
        return List.copyOf(levels);
    }

    /**
     * Reports whether the player may send messages to the supplied level.
     *
     * @param level chat level
     * @return true when the server enables the stream and the player meets its requirements
     */
    public static boolean isAvailable(ChatEntry.Level level) {
        ChatType type = typeOf(level);
        if (!ChatUtility.chatStreamEnabled(type)) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(ChatManager.getInstance().isPlayerCanUseChat(type));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /**
     * Maps a display level to the game chat channel.
     *
     * @param level chat level
     * @return game chat type
     */
    public static ChatType typeOf(ChatEntry.Level level) {
        return switch (level) {
            case ALL -> ChatType.general;
            case SAY -> ChatType.say;
            case YELL -> ChatType.shout;
            case ADMIN -> ChatType.admin;
            case SAFEHOUSE -> ChatType.safehouse;
            case FACTION -> ChatType.faction;
            case WHISPER -> ChatType.whisper;
        };
    }
}
