package io.github.brov3r.bettermap;

import com.avrix.api.database.Databases;
import com.avrix.api.events.EventManager;
import com.avrix.api.localization.PluginTranslations;
import com.avrix.api.lua.LuaExposer;
import com.avrix.api.lua.LuaRegistration;
import com.avrix.api.lua.script.LuaScriptLoader;
import com.avrix.api.lua.script.LuaScriptSource;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.bettermap.map.WorldMaps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
    private PluginData owner;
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
        PluginTranslations.load(data);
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
     * Unregisters the Lua bridge, shuts down the world maps and closes the plugin databases.
     */
    @Override
    public void onShutdown() {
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
        LOGGER.info("BetterMap shut down.");
    }
}
