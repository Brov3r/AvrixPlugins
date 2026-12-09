package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.ui.widget.UiSupport;

import com.avrix.api.ui.AvrixUi;
import com.lixui.geometry.Rect;
import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import com.lixui.theme.WidgetStyle;
import com.lixui.widget.Widget;
import com.lixui.widget.container.TabPanel;
import com.lixui.widget.container.Window;
import com.lixui.widget.overlay.Popup;
import io.github.brov3r.chatx.chat.ChatLevels;
import io.github.brov3r.chatx.chat.ChatSender;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.message.ChatHistoryOverlay;
import io.github.brov3r.chatx.ui.message.ChatLogPanel;
import io.github.brov3r.chatx.ui.widget.ChatLevelSelector;
import io.github.brov3r.chatx.ui.widget.IconButton;
import io.github.brov3r.chatx.ui.widget.ResizeGrip;
import io.github.brov3r.chatx.ui.widget.SoundInput;
import org.lwjglx.input.Keyboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.chat.ChatManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.input.GameKeyboard;
import zombie.network.GameClient;
import zombie.network.ServerOptions;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Main ChatX window with room tabs, history and the message composer.
 */
public final class ChatXWindow extends Window {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatXWindow.class);
    private static final float DEFAULT_WIDTH = 460;
    private static final float DEFAULT_HEIGHT = 300;
    private static final float WINDOW_MARGIN = 24;
    private static final float SETTINGS_WIDTH = 320;
    private static final float SETTINGS_HEIGHT = 400;
    private static final float SETTINGS_MARGIN = 5;

    private final ChatDisplaySettings displaySettings;
    private final Popup settingsPopup = new Popup();
    private final Queue<Runnable> gameTasks = new ConcurrentLinkedQueue<>();
    private ChatSettingsPanel settingsPanel;
    private final ChatHistoryOverlay history;
    private final ChatTabPanel rooms;
    private final ChatLevelSelector levelSelect = new ChatLevelSelector();
    private final SoundInput composer = new SoundInput();
    private final SoundInput recipient = new SoundInput();
    private final IconButton settingsButton;
    private final ChatInputBar inputBar;
    private final ChatRoot root;
    private final Map<Integer, TabPanel.Tab> roomTabs = new LinkedHashMap<>();
    private final Map<Integer, String> roomTitles = new LinkedHashMap<>();
    private final Map<Integer, Integer> unreadMessages = new LinkedHashMap<>();
    private boolean initialPlacementDone;
    private boolean closingOffscreen;
    private boolean restoreDefaultOnLayout;
    private boolean sessionActive;
    private volatile boolean openState;
    private long nextMessageTime;
    private Rect closedBounds;
    private Rect lastViewport = Rect.EMPTY;
    private float appliedOpacity = -1;

    /**
     * Creates the chat window and wires the settings sidebar and closing history.
     *
     * @param displaySettings shared display settings
     * @param settingsPanel   settings sidebar positioned next to this window
     * @param history         fading history overlay shown after the window closes
     */
    public ChatXWindow(ChatDisplaySettings displaySettings, ChatSettingsPanel settingsPanel,
                       ChatHistoryOverlay history) {
        this.displaySettings = displaySettings;
        this.settingsPanel = settingsPanel;
        settingsPopup.setContent(settingsPanel);
        settingsPopup.setPadding(0);
        settingsPopup.setGap(0);
        settingsPopup.setCloseListener(displaySettings::save);
        this.history = history;
        this.rooms = new ChatTabPanel(List.of("message.svg", "shield.svg"));
        setTitle("ChatX");
        setBounds(new Rect(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT));
        setMinimumSize(150, 150);
        setHeaderHeight(26);
        setResizable(false);
        setPinnable(false);
        setCollapsible(false);
        setMaximizable(false);
        setClosable(true);

        rooms.setTabsMovable(false);
        rooms.setTabsClosable(false);
        rooms.setContentPadding(0);
        rooms.setOnChange(tab -> activateRoom());

        composer.setPlaceholder(ChatLocale.tr("composer.placeholder"));
        composer.setGrow(1);
        composer.setOnSubmit(this::submitMessage);
        composer.setOnEscape(this::handleEscape);
        recipient.setPlaceholder(ChatLocale.tr("composer.recipient"));
        recipient.setVisible(false);
        recipient.setOnSubmit(this::focusComposer);
        recipient.setOnEscape(this::handleEscape);

        IconButton sendButton = new IconButton("paper-plane.svg", 16, false);
        sendButton.setTooltipText(ChatLocale.tr("tooltip.send"));
        sendButton.setOnAction(this::submitMessage);

        settingsButton = new IconButton("settings.svg", 16, false);
        settingsButton.setTooltipText(ChatLocale.tr("tooltip.settings"));
        settingsButton.setOnAction(this::toggleSettings);

        inputBar = new ChatInputBar(levelSelect, recipient, composer, sendButton, settingsButton,
                new ResizeGrip(this));
        root = new ChatRoot(rooms, inputBar);
        setContent(root);
        setVisible(false);
        setOnClose(this::handleClose);
        UiSupport.configure(this);
        settingsPanel.setClearChatAction(this::clearChat);
    }

    /**
     * Queues an operation that touches game or network state so it runs on the game thread.
     *
     * @param task operation to run during the next game tick
     */
    public void enqueueGameTask(Runnable task) {
        if (task != null) {
            gameTasks.add(task);
        }
    }

    /**
     * Runs every queued game-thread operation, logging failures instead of breaking the tick.
     */
    public void drainGameTasks() {
        Runnable task;
        while ((task = gameTasks.poll()) != null) {
            try {
                task.run();
            } catch (RuntimeException exception) {
                LOGGER.warn("ChatX game operation failed", exception);
            }
        }
    }

    /**
     * Reports whether a settings popup or the level menu is currently open.
     *
     * @return true while a popup should consume Escape first
     */
    public boolean hasOpenPopup() {
        return settingsPopup.isOpen() || levelSelect.isMenuOpen();
    }

    /**
     * Reports the window visibility as seen from the game event thread.
     *
     * @return true while the chat window is open
     */
    public boolean isOpen() {
        return openState;
    }

    /**
     * Applies the configured window opacity to the window surface.
     *
     * @return translucent window surface
     */
    @Override
    protected WidgetStyle surfaceStyle() {
        return UiSupport.translucent(super.surfaceStyle(), displaySettings.opacity());
    }

    /**
     * Toggles the chat window from the game key binding.
     */
    public void toggleFromHotkey() {
        if (isOpen()) {
            close();
        } else {
            open();
        }
    }

    /**
     * Reports whether an active server session owns the chat.
     *
     * @return true while the in-game chat is enabled
     */
    public boolean isSessionActive() {
        return sessionActive;
    }

    /**
     * Enables the chat for a server session and starts with a closed window.
     */
    public void onSessionStarted() {
        if (sessionActive) {
            return;
        }
        sessionActive = true;
        nextMessageTime = 0;
        List.copyOf(roomTabs.keySet()).forEach(this::removeRoom);
        roomTitles.clear();
        unreadMessages.clear();
        composer.setText("");
        recipient.setText("");
        refreshChatLevels();
        history.clear();
        history.hide();
        closeSettingsPopup();
        setVisible(false);
        openState = false;
        closedBounds = null;
        applyDefaultBounds();
    }

    /**
     * Disables the chat outside a server session.
     */
    public void onSessionEnded() {
        sessionActive = false;
        List.copyOf(roomTabs.keySet()).forEach(this::removeRoom);
        roomTitles.clear();
        unreadMessages.clear();
        history.clear();
        history.hide();
        levelSelect.closeMenu();
        closeSettingsPopup();
        setVisible(false);
        openState = false;
        closedBounds = null;
    }

    /**
     * Rebuilds the allowed chat levels and room tabs for the current player.
     */
    public void refreshChatLevels() {
        int id = selectedRoomId();
        List<ChatEntry.Level> levels = ChatLevels.forRoom(id);
        levelSelect.setAvailableLevels(levels);
        levelSelect.setVisible(!levels.isEmpty());
    }

    /**
     * Adds an incoming game chat message.
     *
     * @param message message to append
     */
    public void addIncomingMessage(ChatEntry message) {
        addIncomingMessage(message, message.level() == ChatEntry.Level.ADMIN ? 1 : 0);
    }

    /**
     * Appends a message to the room selected by the server.
     *
     * @param message message to append
     * @param id zero-based game room ID
     */
    public void addIncomingMessage(ChatEntry message, int id) {
        TabPanel.Tab tab = roomTabs.get(id);
        if (!sessionActive || tab == null) {
            return;
        }
        if (message.role() == ChatEntry.Role.RADIO && !displaySettings.showRadio()) {
            return;
        }
        ChatLogPanel log = (ChatLogPanel) tab.content();
        log.addMessage(message);
        boolean activeRoom = id == selectedRoomId();
        if (!isVisible() || !activeRoom) {
            incrementUnread(id);
        }
        if (!isVisible() && activeRoom) {
            history.showMessages(log.messages(), historyArea(), displaySettings.fadeSeconds());
        }
    }

    /**
     * Opens the chat window from the game key binding.
     */
    public void openFromHotkey() {
        open();
    }

    /**
     * Closes the chat window from the game key binding.
     */
    public void closeFromHotkey() {
        if (isVisible()) {
            close();
        }
    }

    /**
     * Closes the chat from the game Escape key and consumes the release so the pause menu stays closed.
     */
    public void closeFromEscape() {
        eatEscape();
        closeFromHotkey();
    }

    private void handleEscape() {
        if (settingsPopup.isOpen()) {
            closeSettingsPopup();
            return;
        }
        if (levelSelect.isMenuOpen()) {
            levelSelect.closeMenu();
            return;
        }
        closeFromEscape();
    }

    /**
     * Closes the open popup or the window and consumes the Escape release.
     */
    public void closePopupFromEscape() {
        eatEscape();
        handleEscape();
    }

    private static void eatEscape() {
        try {
            GameKeyboard.eatKeyPress(Keyboard.KEY_ESCAPE);
        } catch (RuntimeException ignored) {
            // The key state may not be initialised yet in the first frames.
        }
    }

    /**
     * Focuses the composer from the game key binding.
     */
    public void focusComposerFromHotkey() {
        focusComposer();
    }

    /**
     * Selects the next available chat level and shows the matching room tab.
     */
    public void switchChatLevel() {
        refreshChatLevels();
        if (levelSelect.isVisible()) {
            levelSelect.nextLevel();
        }
    }

    /**
     * Cycles streams within the focused chat window before normal Tab focus traversal.
     * @param key pressed key
     * @param modifiers active keyboard modifiers
     * @param repeat whether the event is a held-key repeat
     * @return true when the chat handled the key
     */
    @Override
    protected boolean onKeyPressed(Key key, Modifiers modifiers, boolean repeat) {
        if (key == Key.ESCAPE && isVisible()) {
            if (!repeat) {
                handleEscape();
            }
            return true;
        }
        if (key == Key.TAB && isVisible()) {
            if (!repeat) {
                switchChatLevel();
                focusComposer();
            }
            return true;
        }
        return super.onKeyPressed(key, modifiers, repeat);
    }

    /**
     * Sizes the window content and keeps the settings sidebar beside the window.
     */
    @Override
    protected void onLayout() {
        if (context() != null && !context().viewport().isEmpty()) {
            lastViewport = context().viewport();
        }
        if ((!initialPlacementDone || restoreDefaultOnLayout) && context() != null) {
            Rect viewport = context().viewport();
            if (!viewport.isEmpty()) {
                initialPlacementDone = true;
                if (restoreDefaultOnLayout) {
                    restoreDefaultOnLayout = false;
                    setSize(DEFAULT_WIDTH, DEFAULT_HEIGHT);
                }
                setPosition(WINDOW_MARGIN,
                        Math.max(WINDOW_MARGIN, viewport.height() - bounds().height() - WINDOW_MARGIN));
            }
        }
        super.onLayout();
        applyHeaderOpacity();
        Widget content = content();
        if (content != null) {
            float width = Math.max(0, bounds().width() - contentInsetLeft() - contentInsetRight());
            float height = Math.max(0, bounds().height() - contentInsetTop() - contentInsetBottom());
            if (content.size().width() != width || content.size().height() != height) {
                content.setSize(width, height);
                super.onLayout();
            }
        }
    }

    private void submitMessage() {
        if (!sessionActive) {
            return;
        }
        String text = composer.text().strip();
        if (text.isEmpty() || rooms.selected() == null) {
            return;
        }
        ChatEntry.Level level = levelSelect.selectedLevel();
        int roomId = selectedRoomId();
        String target = recipient.text();
        enqueueGameTask(() -> submitOnGameThread(text, level, roomId, target));
    }

    private void submitOnGameThread(String text, ChatEntry.Level level, int roomId, String target) {
        if (!sessionActive || !GameClient.client || GameClient.connection == null) {
            return;
        }
        IsoPlayer player = IsoPlayer.getInstance();
        if (player == null) {
            return;
        }
        boolean slowMode = !player.getRole().hasCapability(Capability.IgnoreChatSlowMode);
        boolean chatMessage = ChatSender.isChatMessage(text);
        long now = System.currentTimeMillis();
        if (shouldBlockForSlowMode(slowMode, chatMessage, now, nextMessageTime)) {
            showSlowModeWarning(now);
            return;
        }
        String message = text;
        if (!player.getRole().hasCapability(Capability.EmptyLinesInChat)) {
            message = message.replace('\n', ' ').replace('\r', ' ');
        }
        boolean whisper = level == ChatEntry.Level.WHISPER && !message.startsWith("/");
        if (whisper && target.isBlank()) {
            AvrixUi.run(this::focusRecipient);
            return;
        }
        if (whisper && !isOnlinePlayer(target)) {
            String username = target.strip();
            ChatManager.getInstance().showServerChatMessage(
                    Translator.getText("UI_chat_whisper_player_not_found_error", username));
            return;
        }
        if (ChatSender.send(message, level, roomId, target)) {
            nextMessageTime = nextSlowModeTime(slowMode, chatMessage, now,
                    ServerOptions.getInstance().chatMessageSlowModeTime.getValue() * 1000L, nextMessageTime);
            AvrixUi.run(() -> {
                composer.setText("");
                focusComposer();
            });
        }
    }

    private void showSlowModeWarning(long now) {
        ChatManager.getInstance().showServerChatMessage(Translator.getText("IGUI_Chatbox_SlowMode")
                + " (" + Math.ceilDiv(nextMessageTime - now, 1000) + ")");
    }

    static boolean shouldBlockForSlowMode(boolean slowMode, boolean chatMessage, long now, long nextMessageTime) {
        return slowMode && chatMessage && now < nextMessageTime;
    }

    static long nextSlowModeTime(boolean slowMode, boolean chatMessage, long now, long cooldownMillis, long current) {
        return slowMode && chatMessage ? now + cooldownMillis : current;
    }

    private void focusRecipient() {
        if (context() != null) {
            context().requestFocus(recipient);
        }
    }

    private static boolean isOnlinePlayer(String username) {
        String target = username == null ? "" : username.strip();
        if (target.isEmpty() || !GameClient.client || GameClient.instance == null) {
            return false;
        }
        List<IsoPlayer> players = GameClient.instance.getPlayers();
        if (players == null || players.isEmpty()) {
            // The client list may not be populated yet; let the server validate the recipient.
            return true;
        }
        for (IsoPlayer player : players) {
            if (player != null && player.getUsername() != null
                    && player.getUsername().equalsIgnoreCase(target)) {
                return true;
            }
        }
        return false;
    }

    private void toggleSettings() {
        if (settingsPopup.isOpen()) {
            closeSettingsPopup();
        } else if (context() != null) {
            rebuildSettingsPanel();
            Rect viewport = context().viewport();
            Rect window = bounds();
            float height = Math.min(SETTINGS_HEIGHT,
                    Math.max(0, viewport.height() - WINDOW_MARGIN * 2));
            float x = window.right() + SETTINGS_MARGIN;
            if (x + SETTINGS_WIDTH > viewport.right() - WINDOW_MARGIN) {
                x = window.x() - SETTINGS_WIDTH - SETTINGS_MARGIN;
            }
            x = Math.clamp(x, viewport.x() + WINDOW_MARGIN,
                    Math.max(viewport.x() + WINDOW_MARGIN,
                            viewport.right() - SETTINGS_WIDTH - WINDOW_MARGIN));
            float y = Math.clamp(window.y(), viewport.y() + WINDOW_MARGIN,
                    Math.max(viewport.y() + WINDOW_MARGIN,
                            viewport.bottom() - height - WINDOW_MARGIN));
            Rect anchor = new Rect(x, y, 0, 0);
            settingsPopup.open(context(), anchor, SETTINGS_WIDTH, height);
        }
    }

    private void rebuildSettingsPanel() {
        if (settingsPanel != null) {
            settingsPanel.dispose();
        }
        settingsPanel = new ChatSettingsPanel(displaySettings);
        settingsPanel.setClearChatAction(this::clearChat);
        settingsPopup.setContent(settingsPanel);
    }

    private void handleClose() {
        levelSelect.closeMenu();
        closeSettingsPopup();
        openState = false;
        if (closingOffscreen) {
            closedBounds = null;
            applyDefaultBounds();
        } else {
            closedBounds = bounds();
            restoreDefaultOnLayout = false;
        }
        closingOffscreen = false;
        if (rooms.selected() != null) {
            ChatLogPanel log = (ChatLogPanel) rooms.selected().content();
            history.showMessages(log.messages(), historyArea(), displaySettings.fadeSeconds());
        }
    }

    private void open() {
        if (!sessionActive) {
            return;
        }
        refreshChatLevels();
        history.hide();
        if (restoreDefaultOnLayout) {
            closedBounds = null;
        } else if (closedBounds != null) {
            setBounds(closedBounds);
        }
        setVisible(true);
        openState = true;
        clearUnread(selectedRoomId());
        if (context() == null) {
            AvrixUi.add(this);
        }
        AvrixUi.run(this::focusComposer);
    }

    private void focusComposer() {
        if (context() != null) {
            context().requestFocus(composer);
        }
    }

    /** Opens the room announced by the game, retaining its history on duplicate announcements.
     * @param title localized game room title
     * @param id zero-based game room ID
     */
    public void addRoom(String title, int id) {
        if (!sessionActive) {
            return;
        }
        roomTitles.put(id, title);
        TabPanel.Tab tab = roomTabs.get(id);
        if (tab == null) {
            tab = rooms.addIconTab(title, new ChatLogPanel(List.of(), displaySettings), id);
            roomTabs.put(id, tab);
        }
        refreshRoomTitle(id);
        if (tab == rooms.selected()) {
            activateRoom();
        }
    }

    /** Discards a withdrawn room and its history.
     * @param id zero-based game room ID
     */
    public void removeRoom(int id) {
        TabPanel.Tab tab = roomTabs.remove(id);
        roomTitles.remove(id);
        unreadMessages.remove(id);
        if (tab != null) {
            history.hide();
            rooms.removeTab(tab);
            ((ChatLogPanel) tab.content()).dispose();
        }
    }

    /** Selects a room by the default title supplied by the game.
     * @param title localized game room title
     */
    public void selectDefaultRoom(String title) {
        roomTabs.entrySet().stream()
                .filter(entry -> title.equals(roomTitles.get(entry.getKey())))
                .map(Map.Entry::getValue)
                .findFirst()
                .ifPresent(rooms::select);
    }

    private void clearChat() {
        for (TabPanel.Tab tab : roomTabs.values()) {
            ((ChatLogPanel) tab.content()).clear();
        }
        unreadMessages.clear();
        roomTitles.keySet().forEach(this::refreshRoomTitle);
        history.clear();
        history.hide();
    }

    private int selectedRoomId() {
        for (var entry : roomTabs.entrySet()) {
            if (entry.getValue() == rooms.selected()) {
                return entry.getKey();
            }
        }
        return -1;
    }

    private void activateRoom() {
        int id = selectedRoomId();
        if (sessionActive && id >= 0) {
            clearUnread(id);
            enqueueGameTask(() -> focusRoom(id));
            refreshChatLevels();
            levelSelect.setLevel(id == 1 ? ChatEntry.Level.ADMIN : ChatEntry.Level.SAY);
        }
    }

    private void focusRoom(int id) {
        try {
            ChatManager.getInstance().focusOnTab((short) id);
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to focus chat tab {}", id, exception);
        }
    }

    private void closeSettingsPopup() {
        if (settingsPopup.isOpen()) {
            settingsPopup.close();
        }
        displaySettings.save();
    }

    private void incrementUnread(int id) {
        int count = unreadMessages.getOrDefault(id, 0);
        unreadMessages.put(id, count == Integer.MAX_VALUE ? count : count + 1);
        refreshRoomTitle(id);
    }

    private void clearUnread(int id) {
        if (id < 0 || unreadMessages.remove(id) == null) {
            return;
        }
        refreshRoomTitle(id);
    }

    private void refreshRoomTitle(int id) {
        TabPanel.Tab tab = roomTabs.get(id);
        String title = roomTitles.get(id);
        if (tab == null || title == null) {
            return;
        }
        int unread = unreadMessages.getOrDefault(id, 0);
        if (unread <= 0) {
            tab.setTitle(title);
            return;
        }
        String count = unread > 99 ? "99+" : Integer.toString(unread);
        tab.setTitle(title + " (" + count + ")");
    }

    private void applyHeaderOpacity() {
        if (context() == null || appliedOpacity == displaySettings.opacity()) {
            return;
        }
        appliedOpacity = displaySettings.opacity();
        WidgetStyle headerStyle = UiSupport.translucent(context().theme().panelStyle(),
                displaySettings.opacity());
        for (Widget child : children()) {
            if (child.getClass().getSimpleName().equals("Header")) {
                child.setStyle(headerStyle);
            }
        }
    }

    private void applyDefaultBounds() {
        Rect viewport = context() == null ? lastViewport : context().viewport();
        if (viewport.isEmpty()) {
            restoreDefaultOnLayout = true;
            return;
        }
        restoreDefaultOnLayout = false;
        initialPlacementDone = true;
        setSize(DEFAULT_WIDTH, DEFAULT_HEIGHT);
        setPosition(WINDOW_MARGIN,
                Math.max(WINDOW_MARGIN, viewport.height() - DEFAULT_HEIGHT - WINDOW_MARGIN));
    }

    /**
     * Marks the next close as caused by the window leaving the viewport.
     */
    @Override
    protected void onOffscreen() {
        closingOffscreen = true;
        super.onOffscreen();
    }

    private Rect historyArea() {
        if (!restoreDefaultOnLayout && rooms.selected() != null) {
            Widget log = rooms.selected().content();
            if (!log.bounds().isEmpty()) {
                var origin = log.absolutePosition();
                return new Rect(origin.x(), origin.y(), log.bounds().width(), log.bounds().height());
            }
        }
        float x = bounds().x() + 4;
        float y = bounds().y() + 4;
        float width = Math.max(0, bounds().width() - 8);
        float height = Math.max(0, bounds().height() - 8);
        return new Rect(x, y, width, height);
    }

    /** Closes floating settings when the chat leaves the overlay. */
    @Override
    protected void onDetached() {
        closeSettingsPopup();
        openState = false;
        super.onDetached();
    }
}
