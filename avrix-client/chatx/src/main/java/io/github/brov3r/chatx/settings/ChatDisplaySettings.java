package io.github.brov3r.chatx.settings;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.graphics.Color;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Mutable display preferences shared by the chat window, history and settings panel.
 */
public final class ChatDisplaySettings {
    public static final boolean DEFAULT_SHOW_TIME = true;
    public static final boolean DEFAULT_SHOW_ICONS = true;
    public static final boolean DEFAULT_SHOW_LEVEL = true;
    public static final boolean DEFAULT_SHOW_SERVER_AUTHOR = false;
    public static final boolean DEFAULT_SHOW_PREFIXES = false;
    public static final boolean DEFAULT_SHOW_SUFFIXES = false;
    public static final boolean DEFAULT_SHOW_RADIO = true;
    public static final boolean DEFAULT_SHOW_TITLE_BAR = true;
    public static final boolean DEFAULT_GROUP_MESSAGES = false;
    public static final boolean DEFAULT_MENTION_SOUND = true;
    public static final ChatFontSize DEFAULT_FONT_SIZE = ChatFontSize.MEDIUM;
    public static final float DEFAULT_OPACITY = 1f;
    public static final float DEFAULT_SHADOW_OPACITY = 0.85f;
    public static final float DEFAULT_HISTORY_OPACITY = 1f;
    public static final int DEFAULT_HISTORY_LIMIT = 500;
    public static final int MAX_HISTORY_LIMIT = 2000;
    public static final int DEFAULT_MESSAGE_SPACING = 3;
    public static final int MAX_MESSAGE_SPACING = 16;
    public static final int MIN_OPACITY_PERCENT = 10;
    public static final int MIN_HISTORY_OPACITY_PERCENT = 10;
    public static final float DEFAULT_FADE_SECONDS = 10f;
    public static final String DEFAULT_COLOR_PLAYER = "#7EA6F5";
    public static final String DEFAULT_COLOR_ADMIN = "#E7B75F";
    public static final String DEFAULT_COLOR_SERVER = "#86C46A";
    public static final String DEFAULT_COLOR_TIME = "#9AA3AD";
    public static final String DEFAULT_COLOR_PREFIX = "#C39BF2";
    public static final String DEFAULT_COLOR_SUFFIX = "#E39A5B";
    public static final String DEFAULT_COLOR_TEXT = "#F2F2F2";
    public static final String DEFAULT_COLOR_LEVEL_ALL = "#86C46A";
    public static final String DEFAULT_COLOR_LEVEL_SAY = "#7EA6F5";
    public static final String DEFAULT_COLOR_LEVEL_ADMIN = "#E7B75F";
    public static final String DEFAULT_COLOR_LEVEL_SAFEHOUSE = "#C39BF2";
    public static final String DEFAULT_COLOR_LEVEL_FACTION = "#E39A5B";
    public static final String DEFAULT_COLOR_LEVEL_WHISPER = "#9AA3AD";
    public static final String DEFAULT_COLOR_LEVEL_YELL = "#F29B76";

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatDisplaySettings.class);

    private final List<Runnable> listeners = new ArrayList<>();
    private final Config<ChatXConfig> config;
    private boolean dirty;
    private boolean showTime;
    private boolean showIcons;
    private boolean showLevel;
    private boolean showServerAuthor;
    private boolean showPrefixes;
    private boolean showSuffixes;
    private boolean showRadio;
    private boolean showTitleBar;
    private boolean groupMessages;
    private volatile boolean mentionSound;
    private ChatFontSize fontSize;
    private float opacity;
    private float shadowOpacity;
    private float historyOpacity;
    private int historyLimit;
    private float fadeSeconds;
    private int messageSpacing;
    private int windowX;
    private int windowY;
    private int windowWidth;
    private int windowHeight;
    private Color playerColor;
    private Color adminColor;
    private Color serverColor;
    private Color timeColor;
    private Color prefixColor;
    private Color suffixColor;
    private Color textColor;
    private Color levelAllColor;
    private Color levelSayColor;
    private Color levelAdminColor;
    private Color levelSafehouseColor;
    private Color levelFactionColor;
    private Color levelWhisperColor;
    private Color levelYellColor;

    /**
     * Creates settings loaded from the plugin configuration.
     *
     * @param config persistent configuration container
     */
    public ChatDisplaySettings(Config<ChatXConfig> config) {
        this.config = Objects.requireNonNull(config, "config");
        ChatXConfig value = config.get();
        showTime = value.showTime;
        showIcons = value.showIcons;
        showLevel = value.showLevel;
        showServerAuthor = value.showServerAuthor;
        showPrefixes = value.showPrefixes;
        showSuffixes = value.showSuffixes;
        showRadio = value.showRadio;
        showTitleBar = value.showTitleBar;
        groupMessages = value.groupMessages;
        mentionSound = value.mentionSound;
        fontSize = parseFontSize(value.fontSize);
        opacity = Math.clamp(value.opacity / 100f, MIN_OPACITY_PERCENT / 100f, 1);
        shadowOpacity = Math.clamp(value.shadowOpacity / 100f, 0, 1);
        historyOpacity = Math.clamp(value.historyOpacity / 100f, MIN_HISTORY_OPACITY_PERCENT / 100f, 1);
        historyLimit = Math.clamp(value.historyLimit, 1, MAX_HISTORY_LIMIT);
        fadeSeconds = Math.max(0.1f, value.fadeSeconds);
        messageSpacing = Math.clamp(value.messageSpacing, 0, MAX_MESSAGE_SPACING);
        windowX = value.windowX;
        windowY = value.windowY;
        windowWidth = Math.max(0, value.windowWidth);
        windowHeight = Math.max(0, value.windowHeight);
        ChatXConfig.Colors colors = value.colors == null ? new ChatXConfig.Colors() : value.colors;
        playerColor = parseColor(colors.player, DEFAULT_COLOR_PLAYER);
        adminColor = parseColor(colors.admin, DEFAULT_COLOR_ADMIN);
        serverColor = parseColor(colors.server, DEFAULT_COLOR_SERVER);
        timeColor = parseColor(colors.time, DEFAULT_COLOR_TIME);
        prefixColor = parseColor(colors.prefix, DEFAULT_COLOR_PREFIX);
        suffixColor = parseColor(colors.suffix, DEFAULT_COLOR_SUFFIX);
        textColor = parseColor(colors.text, DEFAULT_COLOR_TEXT);
        levelAllColor = parseColor(colors.levelAll, DEFAULT_COLOR_LEVEL_ALL);
        levelSayColor = parseColor(colors.levelSay, DEFAULT_COLOR_LEVEL_SAY);
        levelAdminColor = parseColor(colors.levelAdmin, DEFAULT_COLOR_LEVEL_ADMIN);
        levelSafehouseColor = parseColor(colors.levelSafehouse, DEFAULT_COLOR_LEVEL_SAFEHOUSE);
        levelFactionColor = parseColor(colors.levelFaction, DEFAULT_COLOR_LEVEL_FACTION);
        levelWhisperColor = parseColor(colors.levelWhisper, DEFAULT_COLOR_LEVEL_WHISPER);
        levelYellColor = parseColor(colors.levelYell, DEFAULT_COLOR_LEVEL_YELL);
    }

    /**
     * Registers a callback invoked after any preference changes.
     *
     * @param listener callback to invoke
     */
    public void addListener(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Removes a preference-change callback.
     *
     * @param listener callback to remove
     */
    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /**
     * Reports whether message timestamps are visible.
     *
     * @return true when timestamps are shown
     */
    public boolean showTime() {
        return showTime;
    }

    /**
     * Updates timestamp visibility.
     *
     * @param showTime true to show timestamps
     */
    public void setShowTime(boolean showTime) {
        if (this.showTime != showTime) {
            this.showTime = showTime;
            persist(value -> value.showTime = showTime);
        }
    }

    /**
     * Reports whether role icons are visible.
     *
     * @return true when role icons are shown
     */
    public boolean showIcons() {
        return showIcons;
    }

    /**
     * Updates role icon visibility.
     *
     * @param showIcons true to show role icons
     */
    public void setShowIcons(boolean showIcons) {
        if (this.showIcons != showIcons) {
            this.showIcons = showIcons;
            persist(value -> value.showIcons = showIcons);
        }
    }

    /**
     * Reports whether chat levels are visible.
     *
     * @return true when levels are shown
     */
    public boolean showLevel() {
        return showLevel;
    }

    /**
     * Updates chat level visibility.
     *
     * @param showLevel true to show chat levels
     */
    public void setShowLevel(boolean showLevel) {
        if (this.showLevel != showLevel) {
            this.showLevel = showLevel;
            persist(value -> value.showLevel = showLevel);
        }
    }

    /**
     * Reports whether the server author name is visible.
     *
     * @return true when server messages show an author
     */
    public boolean showServerAuthor() {
        return showServerAuthor;
    }

    /**
     * Updates server author visibility.
     *
     * @param showServerAuthor true to show the server author
     */
    public void setShowServerAuthor(boolean showServerAuthor) {
        if (this.showServerAuthor != showServerAuthor) {
            this.showServerAuthor = showServerAuthor;
            persist(value -> value.showServerAuthor = showServerAuthor);
        }
    }

    /**
     * Reports whether message prefixes are visible.
     *
     * @return true when prefixes are shown
     */
    public boolean showPrefixes() {
        return showPrefixes;
    }

    /**
     * Updates prefix visibility.
     *
     * @param showPrefixes true to show prefixes
     */
    public void setShowPrefixes(boolean showPrefixes) {
        if (this.showPrefixes != showPrefixes) {
            this.showPrefixes = showPrefixes;
            persist(value -> value.showPrefixes = showPrefixes);
        }
    }

    /**
     * Reports whether message suffixes are visible.
     *
     * @return true when suffixes are shown
     */
    public boolean showSuffixes() {
        return showSuffixes;
    }

    /**
     * Updates suffix visibility.
     *
     * @param showSuffixes true to show suffixes
     */
    public void setShowSuffixes(boolean showSuffixes) {
        if (this.showSuffixes != showSuffixes) {
            this.showSuffixes = showSuffixes;
            persist(value -> value.showSuffixes = showSuffixes);
        }
    }

    /**
     * Reports whether radio messages are displayed in the history.
     *
     * @return true when radio messages are shown
     */
    public boolean showRadio() {
        return showRadio;
    }

    /**
     * Updates radio message visibility.
     *
     * @param showRadio true to show radio messages
     */
    public void setShowRadio(boolean showRadio) {
        if (this.showRadio != showRadio) {
            this.showRadio = showRadio;
            persist(value -> value.showRadio = showRadio);
        }
    }

    /**
     * Reports whether the chat window title bar is visible.
     *
     * @return true when the title bar is shown
     */
    public boolean showTitleBar() {
        return showTitleBar;
    }

    /**
     * Updates title bar visibility.
     *
     * @param showTitleBar true to show the title bar
     */
    public void setShowTitleBar(boolean showTitleBar) {
        if (this.showTitleBar != showTitleBar) {
            this.showTitleBar = showTitleBar;
            persist(value -> value.showTitleBar = showTitleBar);
        }
    }

    /**
     * Reports whether consecutive messages from the same author are grouped.
     *
     * @return true when messages are grouped
     */
    public boolean groupMessages() {
        return groupMessages;
    }

    /**
     * Updates message grouping.
     *
     * @param groupMessages true to group consecutive messages
     */
    public void setGroupMessages(boolean groupMessages) {
        if (this.groupMessages != groupMessages) {
            this.groupMessages = groupMessages;
            persist(value -> value.groupMessages = groupMessages);
        }
    }

    /**
     * Reports whether a sound is played for mentions.
     *
     * @return true when mention sounds are enabled
     */
    public boolean mentionSound() {
        return mentionSound;
    }

    /**
     * Updates mention sound playback.
     *
     * @param mentionSound true to play a sound for mentions
     */
    public void setMentionSound(boolean mentionSound) {
        if (this.mentionSound != mentionSound) {
            this.mentionSound = mentionSound;
            persist(value -> value.mentionSound = mentionSound);
        }
    }

    /**
     * Returns the selected chat font size.
     *
     * @return font size preset
     */
    public ChatFontSize fontSize() {
        return fontSize;
    }

    /**
     * Updates the chat font size.
     *
     * @param fontSize font size preset
     */
    public void setFontSize(ChatFontSize fontSize) {
        if (this.fontSize != fontSize) {
            this.fontSize = Objects.requireNonNull(fontSize, "fontSize");
            persist(value -> value.fontSize = fontSize.name());
        }
    }

    /**
     * Returns the window surface opacity.
     *
     * @return opacity in the {@code 0.1..1} range
     */
    public float opacity() {
        return opacity;
    }

    /**
     * Updates the window surface opacity.
     *
     * @param opacity opacity in the {@code 0.1..1} range
     */
    public void setOpacity(float opacity) {
        float next = Math.clamp(opacity, MIN_OPACITY_PERCENT / 100f, 1);
        if (this.opacity != next) {
            this.opacity = next;
            persist(value -> value.opacity = Math.round(next * 100));
        }
    }

    /**
     * Returns the text shadow opacity.
     *
     * @return shadow opacity in the {@code 0..1} range
     */
    public float shadowOpacity() {
        return shadowOpacity;
    }

    /**
     * Updates the text shadow opacity.
     *
     * @param shadowOpacity shadow opacity in the {@code 0..1} range
     */
    public void setShadowOpacity(float shadowOpacity) {
        float next = Math.clamp(shadowOpacity, 0, 1);
        if (this.shadowOpacity != next) {
            this.shadowOpacity = next;
            persist(value -> value.shadowOpacity = Math.round(next * 100));
        }
    }

    /**
     * Returns the text opacity of the closed-window history.
     *
     * @return opacity in the {@code 0.1..1} range
     */
    public float historyOpacity() {
        return historyOpacity;
    }

    /**
     * Updates the text opacity of the closed-window history.
     *
     * @param historyOpacity opacity in the {@code 0.1..1} range
     */
    public void setHistoryOpacity(float historyOpacity) {
        float next = Math.clamp(historyOpacity, MIN_HISTORY_OPACITY_PERCENT / 100f, 1);
        if (this.historyOpacity != next) {
            this.historyOpacity = next;
            persist(value -> value.historyOpacity = Math.round(next * 100));
        }
    }

    /**
     * Returns the maximum number of history rows.
     *
     * @return message limit
     */
    public int historyLimit() {
        return historyLimit;
    }

    /**
     * Updates the maximum number of history rows.
     *
     * @param historyLimit message limit in the {@code 1..2000} range
     */
    public void setHistoryLimit(int historyLimit) {
        int next = Math.clamp(historyLimit, 1, MAX_HISTORY_LIMIT);
        if (this.historyLimit != next) {
            this.historyLimit = next;
            persist(value -> value.historyLimit = next);
        }
    }

    /**
     * Returns how long closed-window history remains visible.
     *
     * @return fade duration in seconds
     */
    public float fadeSeconds() {
        return fadeSeconds;
    }

    /**
     * Updates the closed-window history duration.
     *
     * @param fadeSeconds duration in seconds
     */
    public void setFadeSeconds(float fadeSeconds) {
        float next = Math.max(0.1f, fadeSeconds);
        if (this.fadeSeconds != next) {
            this.fadeSeconds = next;
            persist(value -> value.fadeSeconds = Math.round(next));
        }
    }

    /**
     * Returns the vertical spacing between messages.
     *
     * @return spacing in logical pixels
     */
    public int messageSpacing() {
        return messageSpacing;
    }

    /**
     * Updates the vertical spacing between messages.
     *
     * @param messageSpacing spacing in logical pixels, clamped to the supported range
     */
    public void setMessageSpacing(int messageSpacing) {
        int next = Math.clamp(messageSpacing, 0, MAX_MESSAGE_SPACING);
        if (this.messageSpacing != next) {
            this.messageSpacing = next;
            persist(value -> value.messageSpacing = next);
        }
    }

    /**
     * Returns the preferred chat window bounds.
     *
     * @return stored bounds in logical units, or {@link Rect#EMPTY} when no usable size is stored
     */
    public synchronized Rect windowBounds() {
        if (windowWidth <= 0 || windowHeight <= 0) {
            return Rect.EMPTY;
        }
        return new Rect(windowX, windowY, windowWidth, windowHeight);
    }

    /**
     * Stores the preferred chat window bounds without notifying display listeners or saving immediately.
     * Empty bounds and bounds that round to the current value are ignored.
     *
     * @param bounds preferred bounds in logical units
     * @throws NullPointerException if bounds is null
     */
    public synchronized void setWindowBounds(Rect bounds) {
        Objects.requireNonNull(bounds, "bounds");
        if (bounds.isEmpty()) {
            return;
        }
        int x = Math.round(bounds.x());
        int y = Math.round(bounds.y());
        int width = Math.round(bounds.width());
        int height = Math.round(bounds.height());
        if (width <= 0 || height <= 0) {
            return;
        }
        if (windowX == x && windowY == y && windowWidth == width && windowHeight == height) {
            return;
        }
        windowX = x;
        windowY = y;
        windowWidth = width;
        windowHeight = height;
        try {
            ChatXConfig value = config.get();
            value.windowX = x;
            value.windowY = y;
            value.windowWidth = width;
            value.windowHeight = height;
            dirty = true;
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to update ChatX settings", exception);
        }
    }

    /**
     * Returns the author color for a role.
     *
     * @param role author role
     * @return accent color
     */
    public Color roleColor(ChatEntry.Role role) {
        return switch (role) {
            case PLAYER -> playerColor;
            case ADMIN -> adminColor;
            case SERVER -> serverColor;
            case RADIO -> serverColor;
        };
    }

    /**
     * Returns the timestamp color.
     *
     * @return timestamp color
     */
    public Color timeColor() {
        return timeColor;
    }

    /**
     * Returns the configured color for a chat level.
     *
     * @param level chat level
     * @return level color
     */
    public Color levelColor(ChatEntry.Level level) {
        return switch (level) {
            case ALL -> levelAllColor;
            case SAY -> levelSayColor;
            case ADMIN -> levelAdminColor;
            case SAFEHOUSE -> levelSafehouseColor;
            case FACTION -> levelFactionColor;
            case WHISPER -> levelWhisperColor;
            case YELL -> levelYellColor;
        };
    }

    /**
     * Returns the prefix color.
     *
     * @return prefix color
     */
    public Color prefixColor() {
        return prefixColor;
    }

    /**
     * Returns the suffix color.
     *
     * @return suffix color
     */
    public Color suffixColor() {
        return suffixColor;
    }

    /**
     * Returns the default message text color.
     *
     * @return text color
     */
    public Color textColor() {
        return textColor;
    }

    /**
     * Updates the player accent color.
     *
     * @param color player color
     */
    public void setPlayerColor(Color color) {
        updateColor(playerColor, color, value -> playerColor = value,
                value -> colors(value).player = color.toHex());
    }

    /**
     * Updates the admin accent color.
     *
     * @param color admin color
     */
    public void setAdminColor(Color color) {
        updateColor(adminColor, color, value -> adminColor = value,
                value -> colors(value).admin = color.toHex());
    }

    /**
     * Updates the server accent color.
     *
     * @param color server color
     */
    public void setServerColor(Color color) {
        updateColor(serverColor, color, value -> serverColor = value,
                value -> colors(value).server = color.toHex());
    }

    /**
     * Updates the timestamp color.
     *
     * @param color timestamp color
     */
    public void setTimeColor(Color color) {
        updateColor(timeColor, color, value -> timeColor = value,
                value -> colors(value).time = color.toHex());
    }

    /**
     * Updates the prefix color.
     *
     * @param color prefix color
     */
    public void setPrefixColor(Color color) {
        updateColor(prefixColor, color, value -> prefixColor = value,
                value -> colors(value).prefix = color.toHex());
    }

    /**
     * Updates the suffix color.
     *
     * @param color suffix color
     */
    public void setSuffixColor(Color color) {
        updateColor(suffixColor, color, value -> suffixColor = value,
                value -> colors(value).suffix = color.toHex());
    }

    /**
     * Updates the default text color.
     *
     * @param color text color
     */
    public void setTextColor(Color color) {
        updateColor(textColor, color, value -> textColor = value,
                value -> colors(value).text = color.toHex());
    }

    /**
     * Updates the color of a chat level.
     *
     * @param level chat level
     * @param color level color
     * @throws IllegalArgumentException when the level is unknown
     */
    public void setLevelColor(ChatEntry.Level level, Color color) {
        switch (level) {
            case ALL -> updateColor(levelAllColor, color, value -> levelAllColor = value,
                    value -> colors(value).levelAll = color.toHex());
            case SAY -> updateColor(levelSayColor, color, value -> levelSayColor = value,
                    value -> colors(value).levelSay = color.toHex());
            case ADMIN -> updateColor(levelAdminColor, color, value -> levelAdminColor = value,
                    value -> colors(value).levelAdmin = color.toHex());
            case SAFEHOUSE -> updateColor(levelSafehouseColor, color, value -> levelSafehouseColor = value,
                    value -> colors(value).levelSafehouse = color.toHex());
            case FACTION -> updateColor(levelFactionColor, color, value -> levelFactionColor = value,
                    value -> colors(value).levelFaction = color.toHex());
            case WHISPER -> updateColor(levelWhisperColor, color, value -> levelWhisperColor = value,
                    value -> colors(value).levelWhisper = color.toHex());
            case YELL -> updateColor(levelYellColor, color, value -> levelYellColor = value,
                    value -> colors(value).levelYell = color.toHex());
            default -> throw new IllegalArgumentException("Unknown chat level: " + level);
        }
    }

    private static ChatXConfig.Colors colors(ChatXConfig value) {
        if (value.colors == null) {
            value.colors = new ChatXConfig.Colors();
        }
        return value.colors;
    }

    private void updateColor(Color current, Color next, Consumer<Color> setter, Consumer<ChatXConfig> action) {
        if (next == null || current.toRgba() == next.toRgba()) {
            return;
        }
        setter.accept(next);
        persist(action);
    }

    private void persist(Consumer<ChatXConfig> action) {
        try {
            action.accept(config.get());
            dirty = true;
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to update ChatX settings", exception);
        }
        notifyListeners();
    }

    /**
     * Writes pending preference changes to disk once, if any changed since the last save.
     */
    public synchronized void save() {
        if (!dirty) {
            return;
        }
        try {
            config.save();
            dirty = false;
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to save ChatX settings", exception);
        }
    }

    boolean isDirty() {
        return dirty;
    }

    private void notifyListeners() {
        for (Runnable listener : List.copyOf(listeners)) {
            listener.run();
        }
    }

    private static ChatFontSize parseFontSize(String value) {
        if (value == null) {
            return ChatFontSize.MEDIUM;
        }
        try {
            return ChatFontSize.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return ChatFontSize.MEDIUM;
        }
    }

    private static Color parseColor(String value, String fallback) {
        try {
            return Color.hex(value == null ? fallback : value);
        } catch (RuntimeException exception) {
            return Color.hex(fallback);
        }
    }
}
