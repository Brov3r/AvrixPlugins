package io.github.brov3r.chatx.event;

import com.avrix.api.chat.ChatText;
import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.ui.AvrixUi;
import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.ChatXWindow;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatBase;
import zombie.chat.ChatManager;
import zombie.chat.ChatMessage;
import zombie.chat.defaultChats.WhisperChat;
import zombie.network.GameClient;
import zombie.network.chat.ChatType;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * Bridges Project Zomboid chat events into the ChatX window.
 */
public final class ChatEventHandler {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final String CUSTOM_EVENT_ADD_MESSAGE = "OnAddMessage";

    private final ChatXWindow window;

    /**
     * Creates a handler bound to the chat window.
     *
     * @param window chat window that displays the messages
     */
    public ChatEventHandler(ChatXWindow window) {
        this.window = Objects.requireNonNull(window, "window");
    }

    /**
     * Starts the chat when the client enters a multiplayer session.
     */
    @SubscribeEvent(custom = "OnChatWindowInit")
    public void onChatWindowInit() {
        if (isMultiplayerClient()) {
            AvrixUi.run(window::onSessionStarted);
        }
    }

    /**
     * Stops the chat in single-player. Multiplayer sessions are started by
     * {@link #onChatWindowInit()} because the chat system is not ready during this event.
     */
    @SubscribeEvent(DefaultEvents.ON_GAME_START)
    public void onGameStart() {
        if (!isMultiplayerClient()) {
            AvrixUi.run(window::onSessionEnded);
        }
    }

    /**
     * Drains UI-initiated game operations on the game thread.
     */
    @SubscribeEvent(DefaultEvents.ON_TICK)
    public void onTick() {
        window.drainGameTasks();
    }

    /**
     * Stops the chat when the client returns to the main menu.
     */
    @SubscribeEvent(DefaultEvents.ON_MAIN_MENU_ENTER)
    public void onMainMenuEnter() {
        AvrixUi.run(window::onSessionEnded);
    }

    /**
     * Stops the chat when the client disconnects from the server.
     */
    @SubscribeEvent(DefaultEvents.ON_DISCONNECT)
    public void onDisconnect() {
        AvrixUi.run(window::onSessionEnded);
    }

    /**
     * Appends an incoming game chat message to the active chat room.
     *
     * @param message game chat message
     */
    public void onAddMessage(ChatMessage message) {
        if (message != null && message.getChat() != null) {
            onAddMessage(message, message.getChat().getType() == ChatType.admin ? 1 : 0);
        }
    }

    /**
     * Delivers the message to the room specified by the game.
     *
     * @param message incoming game message
     * @param tabId destination tab from OnAddMessage
     */
    @SubscribeEvent(custom = CUSTOM_EVENT_ADD_MESSAGE)
    public void onAddMessage(ChatMessage message, int tabId) {
        if (message == null || message.getChat() == null) {
            return;
        }
        ChatEntry converted = convert(message);
        AvrixUi.run(() -> {
            if (!window.isSessionActive()) {
                if (!isMultiplayerSession()) {
                    return;
                }
                window.onSessionStarted();
            }
            window.addIncomingMessage(converted, tabId);
        });
    }

    /** Adds the named room announced by the game.
     * @param title localized room name
     * @param id zero-based game tab ID
     */
    @SubscribeEvent(custom = "OnTabAdded")
    public void onTabAdded(String title, int id) {
        AvrixUi.run(() -> window.addRoom(title, id));
    }

    /** Removes the room withdrawn by the game.
     * @param title localized room name
     * @param id zero-based game tab ID
     */
    @SubscribeEvent(custom = "OnTabRemoved")
    public void onTabRemoved(String title, int id) {
        AvrixUi.run(() -> window.removeRoom(id));
    }

    /** Selects the default room announced by the game.
     * @param title localized default room name
     */
    @SubscribeEvent(custom = "OnSetDefaultTab")
    public void onSetDefaultTab(String title) {
        AvrixUi.run(() -> window.selectDefaultRoom(title));
    }

    private static boolean isMultiplayerClient() {
        return GameClient.client && GameClient.connection != null;
    }

    private static boolean isMultiplayerSession() {
        ChatManager manager = ChatManager.getInstance();
        return isMultiplayerClient() && manager.isWorking() && !manager.isSinglePlayerMode();
    }

    private static ChatEntry convert(ChatMessage message) {
        ChatBase chat = message.getChat();
        ChatType type = chat.getType();
        boolean serverMessage = isServerMessage(message.isServerAuthor(), type);
        String raw = serverMessage ? message.getText() : message.getTextWithReplacedParentheses();
        String text = ChatText.parseChatMarkup(raw);
        if (message.isCustomColor() && message.getTextColor() != null) {
            text = ChatText.colorTag(message.getTextColor()) + " " + text;
        }
        LocalDateTime datetime = message.getDatetime() == null ? LocalDateTime.now() : message.getDatetime();
        String author = authorFor(message.isServerAuthor(), type, message.getAuthor());
        return new ChatEntry(roleFor(message.isServerAuthor(), type), datetime.format(TIME_FORMAT),
                levelFor(type), "", "", author, text, whisperRecipient(message));
    }

    private static String whisperRecipient(ChatMessage message) {
        if (!(message.getChat() instanceof WhisperChat whisperChat)) {
            return "";
        }
        IsoPlayer player = IsoPlayer.getInstance();
        if (player == null || player.getUsername() == null || message.getAuthor() == null
                || !player.getUsername().equalsIgnoreCase(message.getAuthor())) {
            return "";
        }
        String companion = whisperChat.getCompanionName();
        return companion == null ? "" : companion;
    }

    static String authorFor(boolean serverAuthor, ChatType type, String rawAuthor) {
        if (type == ChatType.radio) {
            return ChatLocale.tr("author.radio");
        }
        String author = rawAuthor == null ? "" : rawAuthor;
        if (serverAuthor || (type == ChatType.server && author.isBlank())) {
            return ChatLocale.tr("author.server");
        }
        return switch (author.strip().toLowerCase(Locale.ROOT)) {
            case "server" -> ChatLocale.tr("author.server");
            case "radio" -> ChatLocale.tr("author.radio");
            case "system" -> ChatLocale.tr("author.system");
            default -> author;
        };
    }

    static boolean isServerMessage(boolean serverAuthor, ChatType type) {
        return serverAuthor || type == ChatType.server;
    }

    static ChatEntry.Role roleFor(boolean serverAuthor, ChatType type) {
        if (type == ChatType.radio) {
            return ChatEntry.Role.RADIO;
        }
        if (isServerMessage(serverAuthor, type)) {
            return ChatEntry.Role.SERVER;
        }
        return type == ChatType.admin ? ChatEntry.Role.ADMIN : ChatEntry.Role.PLAYER;
    }

    static ChatEntry.Level levelFor(ChatType type) {
        return switch (type) {
            case general, server -> ChatEntry.Level.ALL;
            case admin -> ChatEntry.Level.ADMIN;
            case safehouse -> ChatEntry.Level.SAFEHOUSE;
            case faction -> ChatEntry.Level.FACTION;
            case whisper -> ChatEntry.Level.WHISPER;
            case shout -> ChatEntry.Level.YELL;
            case say, radio, notDefined -> ChatEntry.Level.SAY;
        };
    }
}
