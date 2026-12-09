package io.github.brov3r.chatx;

import com.avrix.api.config.Config;
import com.avrix.api.config.ConfigManager;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.localization.PluginTranslations;
import com.avrix.api.ui.AvrixUi;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.event.ChatEventHandler;
import io.github.brov3r.chatx.event.ChatHotkeyListener;
import io.github.brov3r.chatx.lua.LuaOverrides;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.message.ChatHistoryOverlay;
import io.github.brov3r.chatx.ui.ChatSettingsPanel;
import io.github.brov3r.chatx.ui.ChatXWindow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ChatX plugin entrypoint.
 */
public final class Main implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);

    private PluginData data;
    private ChatXWindow window;
    private ChatHistoryOverlay history;
    private ChatHotkeyListener hotkeys;
    private ChatEventHandler chatEvents;
    private Config<ChatXConfig> config;
    private ChatDisplaySettings displaySettings;

    /**
     * Creates the chat interface and places it in the main menu.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    @Override
    public void onInitialize(PluginData data) {
        this.data = data;
        PluginTranslations.load(data);
        config = ConfigManager.loadDefaultConfig(data, ChatXConfig.class);
        EventManager.register(data, this);
        LuaOverrides.install(data);
    }

    /** Creates the translated widgets once the game has loaded its language tables. */
    @SubscribeEvent(DefaultEvents.ON_GAME_BOOT)
    public void onGameBoot() {
        if (window != null || data == null) {
            return;
        }
        ChatDisplaySettings settings = new ChatDisplaySettings(config);
        ChatSettingsPanel chatSettingsPanel = new ChatSettingsPanel(settings);
        ChatHistoryOverlay historyOverlay = new ChatHistoryOverlay(settings);
        ChatXWindow chatWindow = new ChatXWindow(settings, chatSettingsPanel, historyOverlay);
        ChatHotkeyListener hotkeyListener = new ChatHotkeyListener(chatWindow);
        ChatEventHandler eventHandler = new ChatEventHandler(chatWindow);
        this.displaySettings = settings;
        this.history = historyOverlay;
        this.window = chatWindow;
        this.hotkeys = hotkeyListener;
        this.chatEvents = eventHandler;

        AvrixUi.add(chatWindow);
        AvrixUi.add(historyOverlay);
        EventManager.register(data, hotkeyListener);
        EventManager.register(data, eventHandler);
        LOGGER.info("ChatX initialized");
    }

    /**
     * Removes the chat widgets and releases the plugin metadata.
     */
    @Override
    public void onShutdown() {
        ChatXWindow currentWindow = window;
        ChatHistoryOverlay currentHistory = history;
        Config<ChatXConfig> currentConfig = config;
        ChatDisplaySettings currentSettings = displaySettings;
        PluginData currentData = data;
        window = null;
        history = null;
        hotkeys = null;
        chatEvents = null;
        config = null;
        displaySettings = null;
        data = null;

        try {
            if (currentSettings != null) {
                currentSettings.save();
            } else if (currentConfig != null) {
                currentConfig.save();
            }
        } finally {
            if (currentHistory != null) {
                currentHistory.dispose();
            }
            if (currentData != null) {
                EventManager.unregisterAll(currentData);
                ConfigManager.unload(currentData);
            }
            if (currentWindow != null) {
                AvrixUi.remove(currentWindow);
            }
            if (currentHistory != null) {
                AvrixUi.remove(currentHistory);
            }
        }
        LOGGER.info("ChatX shut down");
    }
}
