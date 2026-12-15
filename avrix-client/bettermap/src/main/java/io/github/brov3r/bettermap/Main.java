package io.github.brov3r.bettermap;

import com.avrix.api.database.Databases;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.lua.LuaExposer;
import com.avrix.api.lua.LuaRegistration;
import com.avrix.api.lua.script.LuaScriptLoader;
import com.avrix.api.lua.script.LuaScriptSource;
import com.avrix.api.ui.AvrixUi;
import com.avrix.api.ui.OverlayAvailabilityReason;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import com.lixui.widget.Widget;
import io.github.brov3r.bettermap.map.MapPreview;
import io.github.brov3r.bettermap.map.WorldMaps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameWindow;
import zombie.Lua.LuaManager;
import zombie.gameStates.MainScreenState;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * BetterMap plugin entrypoint.
 */
public final class Main implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);
    private static final String GLOBAL_READY = "BetterMapReady";
    private static final String GLOBAL_SHOW = "BetterMapShow";
    private static final String GLOBAL_HIDE = "BetterMapHide";
    private static final String GLOBAL_MINI = "BetterMapMini";
    private static final String GLOBAL_FOCUS_MINI = "BetterMapFocusMini";
    private static final String GLOBAL_RESTORE = "BetterMapRestoreVanillaMaps";
    private static final String[] LUA_GLOBALS = {
            GLOBAL_READY, GLOBAL_SHOW, GLOBAL_HIDE, GLOBAL_MINI, GLOBAL_FOCUS_MINI
    };

    private PluginData owner;
    private volatile boolean stopped;
    private volatile boolean menu;
    private Widget preview;
    private boolean autoOpen;
    private boolean reportBridgeReady;
    private WorldMaps worldMaps;
    private final List<LuaRegistration> registrations = new ArrayList<>();
    private LuaScriptSource luaSource;

    /**
     * Initializes the BetterMap plugin, registers its event listeners and installs the Lua bridge.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    @Override
    public void onInitialize(PluginData data) {
        owner = data;
        stopped = false;
        menu = false;
        autoOpen = Boolean.getBoolean("bettermap.preview");
        reportBridgeReady = autoOpen;
        EventManager.register(data, this);
        worldMaps = new WorldMaps(data);
        EventManager.register(data, worldMaps);
        installLuaReplacement(data);
        LOGGER.info("BetterMap initialized.");
    }

    /**
     * Exposes the world map Lua globals and loads the vanilla map override script.
     * A failure rolls back partial Lua registrations and the script source so the vanilla map interface stays active.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    private void installLuaReplacement(PluginData data) {
        uninstallLuaReplacement();
        try {
            Optional<File> pluginFile = data.getPluginFile();
            if (pluginFile.isEmpty() || !pluginFile.get().isFile()) {
                throw new IllegalStateException("BetterMap plugin JAR is unavailable");
            }
            registrations.add(LuaExposer.exposeGlobal(GLOBAL_READY, worldMaps, "ready"));
            registrations.add(LuaExposer.exposeGlobal(GLOBAL_SHOW, worldMaps, "show",
                    int.class, Double.class, Double.class, Double.class));
            registrations.add(LuaExposer.exposeGlobal(GLOBAL_HIDE, worldMaps, "hide"));
            registrations.add(LuaExposer.exposeGlobal(GLOBAL_MINI, worldMaps, "toggleMini", int.class));
            registrations.add(LuaExposer.exposeGlobal(GLOBAL_FOCUS_MINI, worldMaps, "focusMini", int.class));

            LuaScriptSource source = LuaScriptSource.jar(pluginFile.get().toPath(), "lua/bettermap");
            luaSource = LuaScriptLoader.addSource(source);
            if (!luaSource.contains("disable_vanilla_maps.lua")) {
                throw new IllegalStateException("Lua script 'disable_vanilla_maps.lua' is unavailable");
            }
            LuaScriptLoader.load(luaSource, "disable_vanilla_maps.lua");
        } catch (RuntimeException | LinkageError exception) {
            LOGGER.error("Failed to install the BetterMap Lua replacement; vanilla maps remain active", exception);
            uninstallLuaReplacement();
        }
    }

    /**
     * Removes the exposed Lua globals and the registered BetterMap script source.
     */
    private void uninstallLuaReplacement() {
        LuaScriptSource source = luaSource;
        luaSource = null;
        registrations.forEach(LuaExposer::unregister);
        registrations.clear();
        if (source != null) {
            LuaScriptLoader.removeSource(source);
        }
    }

    /**
     * Publishes the main-menu state on the game thread and schedules a render-thread reconciliation when it changes.
     */
    @SubscribeEvent("OnPreUIDraw")
    private void onPreUiDraw() {
        updateMenu(GameWindow.states.current instanceof MainScreenState && GameWindow.states.forceNext == null);
        if (menu && reportBridgeReady) {
            reportLuaBridgeReady();
        }
    }

    /**
     * Logs once that the Lua wrapper and all exposed globals are available while the menu is active.
     */
    private void reportLuaBridgeReady() {
        KahluaTable env = LuaManager.env;
        if (env == null || env.rawget(GLOBAL_RESTORE) == null) {
            return;
        }
        for (String global : LUA_GLOBALS) {
            if (env.rawget(global) == null) {
                return;
            }
        }
        reportBridgeReady = false;
        LOGGER.info("BetterMap Lua bridge ready: Lua wrapper and {} globals registered", LUA_GLOBALS.length);
    }

    /**
     * Hides the preview while the world map is loading.
     */
    @SubscribeEvent("OnPreMapLoad")
    private void onPreMapLoad() {
        updateMenu(false);
    }

    /**
     * Hides the preview after the game session starts.
     */
    @SubscribeEvent("OnGameStart")
    private void onGameStart() {
        updateMenu(false);
    }

    /**
     * Retires the preview reference when the overlay becomes unavailable and schedules a reconciliation
     * when a new overlay generation is ready to accept widgets.
     *
     * @param available whether the overlay can accept widget operations
     * @param reason why the overlay availability changed
     * @param generation overlay generation that produced the change
     */
    @SubscribeEvent(AvrixEvents.OVERLAY_AVAILABILITY_CHANGED)
    private void onOverlayAvailabilityChanged(boolean available, OverlayAvailabilityReason reason, long generation) {
        if (!available) {
            preview = null;
            return;
        }
        if (stopped) {
            return;
        }
        LOGGER.debug("Overlay became available ({}); reconciling BetterMap preview for generation {}",
                reason, generation);
        AvrixUi.run(this::reconcile);
    }

    /**
     * Stores a new menu visibility value and queues a preview reconciliation only when the value changes.
     *
     * @param visible whether the main menu is currently active
     */
    private void updateMenu(boolean visible) {
        if (menu == visible) {
            return;
        }
        menu = visible;
        if (stopped) {
            return;
        }
        AvrixUi.run(this::reconcile);
    }

    /**
     * Adds or removes the map preview on the render thread to match the latest menu state.
     */
    private void reconcile() {
        boolean shouldShow = menu && !stopped;
        if (preview == null) {
            if (shouldShow) {
                attachPreview();
            }
            return;
        }
        if (!shouldShow) {
            detachPreview();
        }
    }

    /**
     * Creates and attaches a new map preview widget, focusing it on the first attach when auto-open was requested.
     */
    private void attachPreview() {
        try {
            var manager = AvrixUi.manager();
            MapPreview widget = new MapPreview(autoOpen);
            manager.add(widget);
            preview = widget;
            if (autoOpen) {
                manager.context().requestFocus(widget);
                autoOpen = false;
            }
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to attach the BetterMap preview widget", exception);
        }
    }

    /**
     * Detaches the current map preview widget and releases its reference.
     */
    private void detachPreview() {
        Widget widget = preview;
        preview = null;
        try {
            AvrixUi.manager().remove(widget);
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to detach the BetterMap preview widget", exception);
        }
    }

    /**
     * Stops the preview lifecycle, unregisters event listeners and Lua registrations, shuts down the world map
     * service, closes plugin databases and schedules removal of the attached preview.
     */
    @Override
    public void onShutdown() {
        stopped = true;
        EventManager.unregisterAll(owner);
        uninstallLuaReplacement();
        WorldMaps currentWorldMaps = worldMaps;
        worldMaps = null;
        if (currentWorldMaps != null) {
            try {
                currentWorldMaps.shutdown();
            } catch (RuntimeException exception) {
                LOGGER.error("Failed to shut down the BetterMap world map service", exception);
            }
        }
        if (owner != null) {
            try {
                Databases.closeAll(owner);
            } catch (RuntimeException exception) {
                LOGGER.error("Failed to close BetterMap databases", exception);
            }
        }
        if (AvrixUi.isReady()) {
            try {
                AvrixUi.run(this::reconcile);
            } catch (RuntimeException exception) {
                LOGGER.error("Failed to schedule BetterMap preview removal", exception);
            }
        }
        LOGGER.info("BetterMap shut down.");
    }
}
