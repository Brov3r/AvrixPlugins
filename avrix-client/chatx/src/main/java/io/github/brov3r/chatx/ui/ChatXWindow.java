package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.ui.widget.UiSupport;

import com.avrix.api.ui.AvrixUi;
import com.lixui.geometry.Rect;
import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import com.lixui.theme.WidgetStyle;
import com.lixui.widget.FrameInfo;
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
import io.github.brov3r.chatx.ui.message.ChatMentions;
import io.github.brov3r.chatx.ui.widget.ChatLevelSelector;
import io.github.brov3r.chatx.ui.widget.IconButton;
import io.github.brov3r.chatx.ui.widget.ResizeGrip;
import io.github.brov3r.chatx.ui.widget.SoundInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.chat.ChatManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.network.DesktopBrowser;
import zombie.network.GameClient;
import zombie.network.ServerOptions;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Main ChatX window with room tabs, history and the message composer.
 */
public final class ChatXWindow extends Window {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatXWindow.class);
    private static final float TITLE_BAR_HEIGHT = 26;
    private static final float HIDDEN_TITLE_BAR_HEIGHT = 1;
    private static final float SETTINGS_WIDTH = 320;
    private static final float SETTINGS_HEIGHT = 400;
    private static final float SETTINGS_MARGIN = 5;

    private final ChatDisplaySettings displaySettings;
    private final WindowPlacement placement;
    private final Popup settingsPopup = new Popup();
    private final Queue<Runnable> gameTasks = new ConcurrentLinkedQueue<>();
    private ChatSettingsPanel settingsPanel;
    private final ChatHistoryOverlay history;
    private final ChatTabPanel rooms;
    private final ChatLevelSelector levelSelect = new ChatLevelSelector();
    private final SoundInput composer = new SoundInput();
    private final ComposerHistory inputHistory = new ComposerHistory(composer);
    private final SoundInput recipient = new SoundInput();
    private final IconButton settingsButton;
    private final ChatInputBar inputBar;
    private final ChatRoot root;
    private final Map<Integer, TabPanel.Tab> roomTabs = new LinkedHashMap<>();
    private final Map<Integer, String> roomTitles = new LinkedHashMap<>();
    private final Map<Integer, Integer> unreadMessages = new LinkedHashMap<>();
    private List<ChatEntry.Level> mainLevels = List.of();
    private volatile boolean sessionActive;
    private volatile boolean activeRoom;
    private volatile boolean openState;
    private volatile long nextMessageTime;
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
        this.placement = new WindowPlacement(displaySettings.windowBounds());
        this.settingsPanel = settingsPanel;
        settingsPopup.setContent(settingsPanel);
        settingsPopup.setPadding(0);
        settingsPopup.setGap(0);
        settingsPopup.setCloseListener(displaySettings::save);
        this.history = history;
        this.rooms = new ChatTabPanel(List.of("message.svg", "shield.svg"));
        setTitle("ChatX");
        setBounds(new Rect(0, 0, WindowPlacement.DEFAULT_WIDTH, WindowPlacement.DEFAULT_HEIGHT));
        setHeaderHeight(TITLE_BAR_HEIGHT);
        setResizable(false);
        setMinimumSize(ChatInputBar.MINIMUM_WIDTH + contentInsetLeft() + contentInsetRight(), 150);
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
        levelSelect.setOnMenuSelection(this::focusSelectedInput);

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
     * Reports whether a settings popup, the level menu or a message menu is currently open.
     *
     * @return true while a popup or menu should consume Escape first
     */
    public boolean hasOpenPopup() {
        return settingsPopup.isOpen() || levelSelect.isMenuOpen() || activeMessageMenu() != null;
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
     * Consumes any wheel input bubbling over the chat window so it cannot reach the game camera zoom.
     *
     * @param x      horizontal pointer position relative to the widget
     * @param y      vertical pointer position relative to the widget
     * @param deltaX horizontal scroll amount in wheel steps
     * @param deltaY vertical scroll amount in wheel steps
     * @return true when the window scrolled or any wheel step was present, including at the scroll boundary
     */
    @Override
    protected boolean onPointerScroll(float x, float y, float deltaX, float deltaY) {
        return super.onPointerScroll(x, y, deltaX, deltaY) || deltaX != 0 || deltaY != 0;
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
     * Reports whether the active session owns at least one room tab.
     *
     * @return true while a room exists in the active session
     */
    public boolean hasActiveRoom() {
        return activeRoom;
    }

    /**
     * Reports whether the active session currently owns the supplied game room tab.
     * Call this from the render thread, because the room tabs are updated by the overlay.
     *
     * @param id zero-based game room ID
     * @return true when the room tab exists in the active session
     */
    public boolean hasRoom(int id) {
        return sessionActive && roomTabs.containsKey(id);
    }

    /**
     * Enables the chat for a server session, drops stale game operations and starts closed.
     */
    public void onSessionStarted() {
        if (sessionActive) {
            return;
        }
        inputHistory.clear();
        gameTasks.clear();
        sessionActive = true;
        nextMessageTime = 0;
        mainLevels = List.of();
        closeMessageMenus();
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
        applyStoredPlacement();
        refreshActiveRoom();
    }

    /**
     * Disables the chat outside a server session and drops the pending game operations.
     */
    public void onSessionEnded() {
        capturePlacement();
        closeMessageMenus();
        sessionActive = false;
        nextMessageTime = 0;
        mainLevels = List.of();
        gameTasks.clear();
        activeRoom = false;
        inputHistory.clear();
        composer.setText("");
        recipient.setText("");
        List.copyOf(roomTabs.keySet()).forEach(this::removeRoom);
        roomTitles.clear();
        unreadMessages.clear();
        history.clear();
        history.hide();
        levelSelect.closeMenu();
        closeSettingsPopup();
        setVisible(false);
        openState = false;
    }

    /**
     * Rebuilds the allowed chat levels and room tabs for the current player.
     */
    public void refreshChatLevels() {
        int id = selectedRoomId();
        List<ChatEntry.Level> levels = ChatLevels.forRoom(id);
        if (id == 0) {
            mainLevels = levels;
        }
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
        addIncomingMessage(message, id, ChatMentions.EXPLICIT);
    }

    /**
     * Appends a message and its mention snapshot to the room selected by the server.
     *
     * @param message message to append
     * @param id      zero-based game room ID
     * @param mentions player names captured when the message arrived
     * @throws NullPointerException if {@code message} or {@code mentions} is null
     */
    public void addIncomingMessage(ChatEntry message, int id, ChatMentions mentions) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(mentions, "mentions");
        TabPanel.Tab tab = roomTabs.get(id);
        if (!sessionActive || tab == null) {
            return;
        }
        ChatLogPanel log = (ChatLogPanel) tab.content();
        log.addMessage(message, mentions);
        if (message.role() == ChatEntry.Role.RADIO && !displaySettings.showRadio()) {
            return;
        }
        boolean activeRoom = id == selectedRoomId();
        if (!isVisible() || !activeRoom) {
            incrementUnread(id);
        }
        if (!isVisible() && activeRoom) {
            history.showLog(log, historyArea(), displaySettings.fadeSeconds());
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
     * Closes the chat window routed from the game Escape key.
     */
    public void closeFromEscape() {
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
     * Closes the open message menu or popup, or the window when neither is open.
     */
    public void closePopupFromEscape() {
        if (closeActiveMessageMenu()) {
            return;
        }
        handleEscape();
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
     * Sizes the window content, restores the preferred geometry and keeps the settings sidebar beside the window.
     */
    @Override
    protected void onLayout() {
        Rect viewport = context() == null ? Rect.EMPTY : context().viewport();
        if (!viewport.isEmpty()) {
            lastViewport = viewport;
            if (isVisible()) {
                capturePlacement(viewport);
            }
            fitToViewport(viewport);
        }
        applyTitleBarVisibility();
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
        if (!isVisible() && history.isVisible()) {
            Rect area = historyArea();
            if (!area.equals(history.bounds())) {
                history.setBounds(area);
            }
        }
    }

    /**
     * Feeds the slow-mode deadline to the composer while the window is visible.
     *
     * @param frame timing information for the current frame
     */
    @Override
    protected void onUpdate(FrameInfo frame) {
        super.onUpdate(frame);
        inputHistory.applyResults();
        if (isVisible()) {
            inputBar.updateSlowMode(nextMessageTime, System.currentTimeMillis());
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
        enqueueGameTask(inputHistory.prepareSend(text,
                () -> submitOnGameThread(text, level, roomId, target)));
    }

    private boolean submitOnGameThread(String text, ChatEntry.Level level, int roomId, String target) {
        if (!sessionActive || !GameClient.client || GameClient.connection == null) {
            return false;
        }
        IsoPlayer player = IsoPlayer.getInstance();
        if (player == null) {
            return false;
        }
        boolean slowMode = !player.getRole().hasCapability(Capability.IgnoreChatSlowMode);
        boolean chatMessage = ChatSender.isChatMessage(text);
        long now = System.currentTimeMillis();
        if (shouldBlockForSlowMode(slowMode, chatMessage, now, nextMessageTime)) {
            showSlowModeWarning(now);
            return false;
        }
        String message = text;
        if (!player.getRole().hasCapability(Capability.EmptyLinesInChat)) {
            message = message.replace('\n', ' ').replace('\r', ' ');
        }
        boolean whisper = level == ChatEntry.Level.WHISPER && chatMessage && !message.startsWith("/");
        String recipientName = target;
        if (whisper) {
            if (target.isBlank()) {
                AvrixUi.run(this::focusRecipient);
                return false;
            }
            recipientName = canonicalRecipient(target);
            if (recipientName == null) {
                String username = target.strip();
                ChatManager.getInstance().showServerChatMessage(
                        Translator.getText("UI_chat_whisper_player_not_found_error", username));
                return false;
            }
        }
        boolean sent = chatMessage
                ? ChatSender.send(message, level, roomId, recipientName)
                : ChatSender.sendCommand(message);
        if (sent) {
            nextMessageTime = nextSlowModeTime(slowMode, chatMessage, now,
                    ServerOptions.getInstance().chatMessageSlowModeTime.getValue() * 1000L, nextMessageTime);
        }
        return sent;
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

    private static String canonicalRecipient(String target) {
        String name = target == null ? "" : target.strip();
        if (name.isEmpty() || !GameClient.client || GameClient.instance == null) {
            return null;
        }
        List<IsoPlayer> players = GameClient.instance.getPlayers();
        if (players == null || players.isEmpty()) {
            // The client list may not be populated yet; let the server validate the recipient.
            return name;
        }
        List<String> usernames = new ArrayList<>();
        for (IsoPlayer player : players) {
            if (player != null && player.getUsername() != null) {
                usernames.add(player.getUsername());
            }
        }
        return resolveRecipient(name, usernames);
    }

    /**
     * Resolves a plain whisper target to the canonical online player name.
     *
     * @param target    typed recipient name
     * @param usernames online usernames to match against
     * @return the exact match, a unique case-insensitive match, or null when absent or ambiguous
     */
    static String resolveRecipient(String target, List<String> usernames) {
        if (target == null || target.isBlank() || usernames == null) {
            return null;
        }
        String name = target.strip();
        String caseInsensitive = null;
        int caseInsensitiveMatches = 0;
        for (String username : usernames) {
            if (username == null || username.isBlank()) {
                continue;
            }
            String candidate = username.strip();
            if (candidate.equals(name)) {
                return candidate;
            }
            if (candidate.equalsIgnoreCase(name)) {
                caseInsensitive = candidate;
                caseInsensitiveMatches++;
            }
        }
        return caseInsensitiveMatches == 1 ? caseInsensitive : null;
    }

    private void toggleSettings() {
        if (settingsPopup.isOpen()) {
            closeSettingsPopup();
        } else if (context() != null) {
            rebuildSettingsPanel();
            Rect viewport = context().viewport();
            Rect window = bounds();
            float height = Math.min(SETTINGS_HEIGHT,
                    Math.max(0, viewport.height() - WindowPlacement.DEFAULT_MARGIN * 2));
            float x = window.right() + SETTINGS_MARGIN;
            if (x + SETTINGS_WIDTH > viewport.right() - WindowPlacement.DEFAULT_MARGIN) {
                x = window.x() - SETTINGS_WIDTH - SETTINGS_MARGIN;
            }
            x = Math.clamp(x, viewport.x() + WindowPlacement.DEFAULT_MARGIN,
                    Math.max(viewport.x() + WindowPlacement.DEFAULT_MARGIN,
                            viewport.right() - SETTINGS_WIDTH - WindowPlacement.DEFAULT_MARGIN));
            float y = Math.clamp(window.y(), viewport.y() + WindowPlacement.DEFAULT_MARGIN,
                    Math.max(viewport.y() + WindowPlacement.DEFAULT_MARGIN,
                            viewport.bottom() - height - WindowPlacement.DEFAULT_MARGIN));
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
        closeMessageMenus();
        capturePlacement();
        levelSelect.closeMenu();
        closeSettingsPopup();
        openState = false;
        if (rooms.selected() != null) {
            ChatLogPanel log = (ChatLogPanel) rooms.selected().content();
            history.showLog(log, historyArea(), displaySettings.fadeSeconds());
        }
    }

    private void open() {
        if (!sessionActive) {
            return;
        }
        refreshChatLevels();
        history.hide();
        applyStoredPlacement();
        setVisible(true);
        openState = true;
        clearUnread(selectedRoomId());
        inputHistory.applyResults();
        AvrixUi.run(this::focusComposer);
    }

    private void focusComposer() {
        if (context() != null) {
            context().requestFocus(composer);
        }
    }

    private void focusSelectedInput() {
        if (!isVisible() || context() == null || hasOpenPopup()) {
            return;
        }
        boolean whisper = levelSelect.selectedLevel() == ChatEntry.Level.WHISPER;
        recipient.setVisible(whisper);
        context().requestFocus(whisper ? recipient : composer);
    }

    private void replyPrivately(String author) {
        String name = author == null ? "" : author.strip();
        if (name.isEmpty() || !canReplyPrivately()) {
            return;
        }
        TabPanel.Tab mainTab = roomTabs.get(0);
        if (mainTab == null) {
            return;
        }
        rooms.select(mainTab);
        refreshChatLevels();
        if (!mainLevels.contains(ChatEntry.Level.WHISPER)) {
            return;
        }
        levelSelect.setLevel(ChatEntry.Level.WHISPER);
        if (levelSelect.selectedLevel() != ChatEntry.Level.WHISPER) {
            return;
        }
        recipient.setText(name);
        recipient.setVisible(true);
        focusComposer();
    }

    private boolean canReplyPrivately() {
        return canReplyPrivately(isVisible(), sessionActive, roomTabs.containsKey(0), mainLevels);
    }

    /**
     * Opens a validated web link in the desktop browser during the next game tick.
     *
     * @param target validated absolute web link
     */
    private void openLink(URI target) {
        if (target == null) {
            return;
        }
        enqueueGameTask(() -> {
            if (!DesktopBrowser.openURL(target.toASCIIString())) {
                LOGGER.warn("Failed to open a chat link on host {}", target.getHost());
            }
        });
    }

    /**
     * Reports whether a reply can be drafted with the main room's whisper level.
     *
     * @param windowVisible     whether the chat window is shown
     * @param sessionActive     whether a server session owns the chat
     * @param mainRoomAvailable whether the main room tab exists
     * @param levels            saved levels of the main room, or an empty list when they are unknown
     * @return true when a private reply can be prepared
     */
    static boolean canReplyPrivately(boolean windowVisible, boolean sessionActive, boolean mainRoomAvailable,
                                     List<ChatEntry.Level> levels) {
        return windowVisible && sessionActive && mainRoomAvailable
                && levels != null && levels.contains(ChatEntry.Level.WHISPER);
    }

    /** Opens the room announced by the game, retaining its history on duplicate announcements.
     * @param title localized game room title
     * @param id zero-based game room ID
     */
    public void addRoom(String title, int id) {
        if (!sessionActive) {
            return;
        }
        if (id == 0) {
            mainLevels = ChatLevels.forRoom(0);
        }
        roomTitles.put(id, title);
        TabPanel.Tab tab = roomTabs.get(id);
        if (tab == null) {
            tab = rooms.addIconTab(title,
                    new ChatLogPanel(displaySettings, this::replyPrivately, this::canReplyPrivately,
                            this::openLink), id);
            roomTabs.put(id, tab);
        }
        refreshRoomTitle(id);
        refreshActiveRoom();
        if (tab == rooms.selected()) {
            activateRoom();
        }
    }

    /** Discards a withdrawn room and its history.
     * @param id zero-based game room ID
     */
    public void removeRoom(int id) {
        closeMessageMenus();
        TabPanel.Tab tab = roomTabs.remove(id);
        roomTitles.remove(id);
        unreadMessages.remove(id);
        refreshActiveRoom();
        if (tab != null) {
            history.clear();
            history.hide();
            rooms.removeTab(tab);
            ((ChatLogPanel) tab.content()).dispose();
        }
    }

    private void refreshActiveRoom() {
        activeRoom = sessionActive && !roomTabs.isEmpty();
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
        inputHistory.clear();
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
        closeMessageMenus();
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

    private void applyTitleBarVisibility() {
        boolean visible = displaySettings.showTitleBar();
        float height = visible ? TITLE_BAR_HEIGHT : HIDDEN_TITLE_BAR_HEIGHT;
        if (headerHeight() != height) {
            setHeaderHeight(height);
        }
        for (Widget child : children()) {
            if (isHeader(child)) {
                child.setVisible(visible);
            }
        }
    }

    private void applyHeaderOpacity() {
        if (context() == null || appliedOpacity == displaySettings.opacity()) {
            return;
        }
        appliedOpacity = displaySettings.opacity();
        WidgetStyle headerStyle = UiSupport.translucent(context().theme().panelStyle(),
                displaySettings.opacity());
        for (Widget child : children()) {
            if (isHeader(child)) {
                child.setStyle(headerStyle);
            }
        }
    }

    private static boolean isHeader(Widget child) {
        return child.getClass().getSimpleName().equals("Header");
    }

    private void fitToViewport(Rect viewport) {
        Rect target = placement.fit(viewport, minimumWidth(), minimumHeight());
        if (!target.isEmpty() && !target.equals(bounds())) {
            setBounds(target);
        }
    }

    private void applyStoredPlacement() {
        Rect viewport = currentViewport();
        if (!viewport.isEmpty()) {
            fitToViewport(viewport);
        }
    }

    private void capturePlacement() {
        capturePlacement(currentViewport());
    }

    private void capturePlacement(Rect viewport) {
        if (viewport.isEmpty()) {
            return;
        }
        if (placement.capture(bounds(), viewport, minimumWidth(), minimumHeight())) {
            displaySettings.setWindowBounds(placement.preferred());
        }
    }

    private Rect currentViewport() {
        Rect viewport = context() == null ? Rect.EMPTY : context().viewport();
        return viewport.isEmpty() ? lastViewport : viewport;
    }

    private ChatLogPanel activeMessageMenu() {
        TabPanel.Tab tab = rooms.selected();
        if (tab != null && tab.content() instanceof ChatLogPanel log && log.isMessageMenuOpen()) {
            return log;
        }
        return null;
    }

    private boolean closeActiveMessageMenu() {
        ChatLogPanel log = activeMessageMenu();
        if (log == null) {
            return false;
        }
        log.closeMessageMenu();
        return true;
    }

    private void closeMessageMenus() {
        for (TabPanel.Tab tab : roomTabs.values()) {
            if (tab.content() instanceof ChatLogPanel log) {
                log.closeMessageMenu();
            }
        }
    }

    private Rect historyArea() {
        if (rooms.selected() != null) {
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

    /**
     * Keeps the open flag in sync with visibility after the overlay is recreated.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        openState = isVisible();
    }

    /**
     * Closes an open message menu when the UI context is replaced or rescaled.
     */
    @Override
    protected void onContextChanged() {
        closeMessageMenus();
        super.onContextChanged();
    }

    /** Closes floating settings and persists the last window geometry when the chat leaves the overlay. */
    @Override
    protected void onDetached() {
        closeMessageMenus();
        capturePlacement();
        closeSettingsPopup();
        openState = false;
        super.onDetached();
    }
}
