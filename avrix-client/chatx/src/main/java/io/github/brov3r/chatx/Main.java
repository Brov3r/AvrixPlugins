package io.github.brov3r.chatx;

import com.avrix.api.config.Config;
import com.avrix.api.config.ConfigManager;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.localization.PluginTranslations;
import com.avrix.api.lua.LuaExposer;
import com.avrix.api.lua.LuaRegistration;
import com.avrix.api.ui.AvrixUi;
import com.avrix.api.ui.OverlayAvailabilityReason;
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
    private volatile ChatXWindow window;
    private volatile ChatHistoryOverlay history;
    private volatile boolean attached;
    private volatile boolean shutdown;
    private LuaRegistration readinessRegistration;
    private ChatHotkeyListener hotkeys;
    private volatile ChatEventHandler chatEvents;
    private Config<ChatXConfig> config;
    private ChatDisplaySettings displaySettings;

    /**
     * Registers the configuration, the event listeners and the Lua readiness bridge.
     * The chat widgets themselves are created later, when the game boots.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    @Override
    public void onInitialize(PluginData data) {
        this.data = data;
        this.shutdown = false;
        this.attached = false;
        PluginTranslations.load(data);
        config = ConfigManager.loadDefaultConfig(data, ChatXConfig.class);
        EventManager.register(data, this);
        readinessRegistration = LuaExposer.exposeGlobal("ChatXIsReady", this, "isChatReady");
        LuaOverrides.install(data);
    }

    /**
     * Reports whether the ChatX widgets are attached to a live overlay, the window has an active room
     * and the current game session has not ended yet.
     * The Lua bridge uses this predicate to decide when the vanilla chat may be hidden.
     *
     * @return {@code true} when the ChatX window can replace the vanilla chat
     */
    public boolean isChatReady() {
        ChatXWindow currentWindow = window;
        ChatEventHandler currentEvents = chatEvents;
        return attached
                && AvrixUi.isReady()
                && currentWindow != null
                && currentWindow.hasActiveRoom()
                && currentEvents != null
                && currentEvents.isSessionReady();
    }

    /**
     * Creates the translated widgets once the game has loaded its language tables and schedules
     * their attachment for the next available overlay frame.
     */
    @SubscribeEvent("OnGameBoot")
    public void onGameBoot() {
        if (window != null || data == null) {
            return;
        }
        shutdown = false;
        ChatDisplaySettings settings = new ChatDisplaySettings(config);
        ChatSettingsPanel chatSettingsPanel = new ChatSettingsPanel(settings);
        ChatHistoryOverlay historyOverlay = new ChatHistoryOverlay(settings);
        ChatXWindow chatWindow = new ChatXWindow(settings, chatSettingsPanel, historyOverlay);
        ChatHotkeyListener hotkeyListener = new ChatHotkeyListener(chatWindow, this::isChatReady);
        ChatEventHandler eventHandler = new ChatEventHandler(chatWindow,
                () -> isChatReady() && settings.mentionSound());
        this.displaySettings = settings;
        this.history = historyOverlay;
        this.window = chatWindow;
        this.hotkeys = hotkeyListener;
        this.chatEvents = eventHandler;

        AvrixUi.run(this::attachWidgets);
        EventManager.register(data, hotkeyListener);
        EventManager.register(data, eventHandler);
        LOGGER.info("ChatX initialized");
    }

    /**
     * Attaches the chat widgets to the current overlay without duplicating already attached ones.
     * Restores buffered session actions before reporting readiness. Runs on the render thread
     * through {@link AvrixUi#run(Runnable)}.
     */
    private void attachWidgets() {
        ChatXWindow currentWindow = window;
        ChatHistoryOverlay currentHistory = history;
        ChatEventHandler currentEvents = chatEvents;
        if (shutdown || currentWindow == null || currentHistory == null || currentEvents == null) {
            return;
        }

        try {
            var manager = AvrixUi.manager();
            var context = manager.context();
            if (currentWindow.context() == null) {
                manager.add(currentWindow);
            }
            if (currentHistory.context() == null) {
                manager.add(currentHistory);
            }
            if (shutdown) {
                attached = false;
                return;
            }
            if (currentWindow.context() == context && currentHistory.context() == context) {
                currentEvents.restoreSession();
                attached = true;
            } else {
                attached = false;
                LOGGER.warn("ChatX widgets could not be attached to the active overlay");
            }
        } catch (RuntimeException exception) {
            attached = false;
            LOGGER.error("Failed to attach ChatX widgets to the overlay", exception);
        }
    }

    /**
     * Retires the readiness flag when the overlay becomes unavailable and schedules a reattachment
     * when a new overlay generation is ready to accept widgets.
     *
     * @param available  whether the overlay can accept widget operations
     * @param reason     why the overlay availability changed
     * @param generation overlay generation that produced the change
     */
    @SubscribeEvent(AvrixEvents.OVERLAY_AVAILABILITY_CHANGED)
    private void onOverlayAvailabilityChanged(boolean available, OverlayAvailabilityReason reason, long generation) {
        if (!available) {
            attached = false;
            return;
        }
        if (shutdown) {
            return;
        }
        LOGGER.debug("Overlay became available ({}); reattaching ChatX widgets for generation {}",
                reason, generation);
        AvrixUi.run(this::attachWidgets);
    }

    /**
     * Detaches the chat widgets, releases the Lua readiness bridge and unregisters the Lua overrides.
     */
    @Override
    public void onShutdown() {
        shutdown = true;
        attached = false;
        LuaRegistration currentRegistration = readinessRegistration;
        readinessRegistration = null;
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
            if (currentRegistration != null) {
                LuaExposer.unregister(currentRegistration);
            }
            LuaOverrides.uninstall();
            if (currentHistory != null) {
                AvrixUi.run(currentHistory::dispose);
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
