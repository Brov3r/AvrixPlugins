package io.github.brov3r.chatx.event;

import com.avrix.api.chat.ChatText;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.ui.AvrixUi;
import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.message.ChatMentions;
import io.github.brov3r.chatx.ui.ChatXWindow;
import io.github.brov3r.chatx.ui.widget.GameSounds;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatBase;
import zombie.chat.ChatMessage;
import zombie.chat.defaultChats.WhisperChat;
import zombie.network.GameClient;
import zombie.network.chat.ChatType;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Bridges Project Zomboid chat events into the ChatX window.
 */
public final class ChatEventHandler {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final ChatXWindow window;
    private final BooleanSupplier mentionSound;
    private final ChatSession session = new ChatSession();
    private Set<String> knownPlayers = Set.of();
    private ChatMentions matcher = ChatMentions.EXPLICIT;

    /**
     * Creates a handler bound to the chat window with mention notifications enabled by default.
     *
     * @param window chat window that displays the messages
     * @throws NullPointerException if {@code window} is null
     */
    public ChatEventHandler(ChatXWindow window) {
        this(window, () -> true);
    }

    /**
     * Creates a handler bound to the chat window with a mention sound preference.
     *
     * @param window       chat window that displays the messages
     * @param mentionSound predicate that reports whether mention notifications are enabled
     * @throws NullPointerException if {@code window} or {@code mentionSound} is null
     */
    public ChatEventHandler(ChatXWindow window, BooleanSupplier mentionSound) {
        this.window = Objects.requireNonNull(window, "window");
        this.mentionSound = Objects.requireNonNull(mentionSound, "mentionSound");
    }

    /**
     * Starts the chat when the client enters a multiplayer session.
     */
    @SubscribeEvent("OnChatWindowInit")
    public void onChatWindowInit() {
        if (isMultiplayerClient()) {
            AvrixUi.run(session.schedule(session.start(this::activateSession)));
        }
    }

    /**
     * Resets a window left active by a previous session whose cleanup was discarded, then starts
     * the new session. A repeated start of the same generation never reaches this method.
     */
    private void activateSession() {
        if (window.isSessionActive()) {
            window.onSessionEnded();
        }
        window.onSessionStarted();
    }

    /**
     * Stops the chat in single-player. Multiplayer sessions are started by
     * {@link #onChatWindowInit()} because the chat system is not ready during this event.
     */
    @SubscribeEvent("OnGameStart")
    public void onGameStart() {
        if (!isMultiplayerClient()) {
            endSession();
        }
    }

    /**
     * Drains UI-initiated game operations once the render thread activated the session.
     */
    @SubscribeEvent("OnTick")
    public void onTick() {
        if (session.ready()) {
            window.drainGameTasks();
        }
    }

    /**
     * Reports whether the current chat session is active on the render thread.
     *
     * @return true when a multiplayer session was started and its activation already ran
     */
    public boolean isSessionReady() {
        return session.ready();
    }

    /**
     * Replays the session lifecycle and tab operations that the overlay dropped while unavailable.
     * <p>
     * This method runs only on the render thread; the plugin entrypoint calls it after attaching
     * the widgets to a new overlay.
     */
    public void restoreSession() {
        session.replayPending();
    }

    /**
     * Stops the chat when the client returns to the main menu.
     */
    @SubscribeEvent("OnMainMenuEnter")
    public void onMainMenuEnter() {
        endSession();
    }

    /**
     * Stops the chat when the client disconnects from the server.
     */
    @SubscribeEvent("OnDisconnect")
    public void onDisconnect() {
        endSession();
    }

    /**
     * Ends the current session on the game thread and schedules the render-thread cleanup.
     * <p>
     * The cleanup is not guarded, so it still runs when the next session starts immediately.
     */
    private void endSession() {
        session.end();
        knownPlayers = Set.of();
        matcher = ChatMentions.EXPLICIT;
        AvrixUi.run(session.schedule(() -> window.onSessionEnded()));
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
    @SubscribeEvent("OnAddMessage")
    public void onAddMessage(ChatMessage message, int tabId) {
        if (message == null || message.getChat() == null || !session.started()) {
            return;
        }
        IsoPlayer localPlayer = IsoPlayer.getInstance();
        String username = localPlayer == null ? null : localPlayer.getUsername();
        ChatEntry converted = convert(message, username);
        ChatMentions mentions = matcherFor(collectPlayerNames(converted, username));
        boolean notify = isMentionNotification(converted, username, mentions);
        AvrixUi.run(session.guard(() -> {
            if (!window.hasRoom(tabId)) {
                return;
            }
            window.addIncomingMessage(converted, tabId, mentions);
            if (notify) {
                GameSounds.mention();
            }
        }));
    }

    private ChatMentions matcherFor(Set<String> names) {
        if (!names.equals(knownPlayers)) {
            matcher = ChatMentions.forPlayers(names);
            knownPlayers = names;
        }
        return matcher;
    }

    private static Set<String> collectPlayerNames(ChatEntry message, String username) {
        Set<String> names = new HashSet<>();
        addName(names, username);
        if (GameClient.client && GameClient.instance != null) {
            var players = GameClient.instance.getPlayers();
            if (players != null) {
                for (IsoPlayer player : players) {
                    if (player != null) {
                        addName(names, player.getUsername());
                    }
                }
            }
        }
        if (message.role() == ChatEntry.Role.PLAYER || message.role() == ChatEntry.Role.ADMIN) {
            addName(names, message.author());
        }
        addName(names, message.recipient());
        return names;
    }

    private static void addName(Set<String> names, String name) {
        if (name == null) {
            return;
        }
        String stripped = name.strip();
        if (!stripped.isEmpty()) {
            names.add(stripped);
        }
    }

    private boolean isMentionNotification(ChatEntry message, String username, ChatMentions mentions) {
        if (!session.ready() || !mentionSound.getAsBoolean()) {
            return false;
        }
        return shouldNotify(message, username, mentions);
    }

    /**
     * Reports whether a chat message should produce one native mention notification for the player.
     * Only player and admin messages count, and the author must not be the mentioned player.
     *
     * @param message  converted incoming message
     * @param username local player name, compared case-insensitively with the author
     * @return true when the player is mentioned by another player or administrator
     */
    static boolean shouldNotify(ChatEntry message, String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        return shouldNotify(message, username, ChatMentions.forPlayers(Set.of(username)));
    }

    static boolean shouldNotify(ChatEntry message, String username, ChatMentions mentions) {
        if (message.role() != ChatEntry.Role.PLAYER && message.role() != ChatEntry.Role.ADMIN) {
            return false;
        }
        if (username == null || username.isBlank()) {
            return false;
        }
        if (message.author().equalsIgnoreCase(username)) {
            return false;
        }
        return mentions.mentionsPlayer(message.text(), username);
    }

    /** Adds the named room announced by the game.
     * @param title localized room name
     * @param id zero-based game tab ID
     */
    @SubscribeEvent("OnTabAdded")
    public void onTabAdded(String title, int id) {
        AvrixUi.run(session.schedule(session.guard(() -> window.addRoom(title, id))));
    }

    /** Removes the room withdrawn by the game.
     * @param title localized room name
     * @param id zero-based game tab ID
     */
    @SubscribeEvent("OnTabRemoved")
    public void onTabRemoved(String title, int id) {
        AvrixUi.run(session.schedule(session.guard(() -> window.removeRoom(id))));
    }

    /** Selects the default room announced by the game.
     * @param title localized default room name
     */
    @SubscribeEvent("OnSetDefaultTab")
    public void onSetDefaultTab(String title) {
        AvrixUi.run(session.schedule(session.guard(() -> window.selectDefaultRoom(title))));
    }

    private static boolean isMultiplayerClient() {
        return GameClient.client && GameClient.connection != null;
    }

    private static ChatEntry convert(ChatMessage message, String username) {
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
                levelFor(type), "", "", author, text, whisperRecipient(message, username));
    }

    private static String whisperRecipient(ChatMessage message, String username) {
        if (!(message.getChat() instanceof WhisperChat whisperChat)) {
            return "";
        }
        if (username == null || message.getAuthor() == null || !username.equalsIgnoreCase(message.getAuthor())) {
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
        ChatEntry.Role role = roleFor(serverAuthor, type);
        if (role == ChatEntry.Role.PLAYER || role == ChatEntry.Role.ADMIN) {
            // Real players may legitimately be named Server, Radio or System, so keep their names.
            return author;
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
