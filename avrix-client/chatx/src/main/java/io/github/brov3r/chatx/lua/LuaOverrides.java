package io.github.brov3r.chatx.lua;

import com.avrix.api.lua.script.LuaScriptLoader;
import com.avrix.plugins.PluginData;

import java.io.File;
import java.util.Optional;

/**
 * Installs Lua overrides that disable the vanilla chat interface.
 */
public final class LuaOverrides {
    private static final String DISABLE_VANILLA_CHAT_SCRIPT = "lua/chatx/disable_vanilla_chat.lua";

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private LuaOverrides() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Loads the vanilla chat override script from the plugin JAR.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    public static void install(PluginData data) {
        Optional<File> pluginFile = data.getPluginFile();
        if (pluginFile.isEmpty()) {
            return;
        }

        LuaScriptLoader.loadFromJar(pluginFile.get().toPath(), DISABLE_VANILLA_CHAT_SCRIPT);
    }
}
