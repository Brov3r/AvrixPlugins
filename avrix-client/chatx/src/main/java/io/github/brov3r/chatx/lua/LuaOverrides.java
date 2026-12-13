package io.github.brov3r.chatx.lua;

import com.avrix.api.lua.script.LuaScriptLoader;
import com.avrix.api.lua.script.LuaScriptSource;
import com.avrix.plugins.PluginData;

import java.io.File;
import java.util.Optional;

/**
 * Installs and removes the Lua overrides that keep the vanilla chat hidden while ChatX is ready.
 */
public final class LuaOverrides {
    private static final String SOURCE_PREFIX = "lua/chatx";
    private static final String DISABLE_VANILLA_CHAT_SCRIPT = "disable_vanilla_chat.lua";
    private static LuaScriptSource source;

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private LuaOverrides() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Loads the vanilla chat override script from the plugin JAR and keeps its source registered
     * so the script can be reloaded and released by the plugin lifecycle.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    public static void install(PluginData data) {
        uninstall();
        Optional<File> pluginFile = data.getPluginFile();
        if (pluginFile.isEmpty()) {
            return;
        }

        source = LuaScriptLoader.addSource(LuaScriptSource.jar(pluginFile.get().toPath(), SOURCE_PREFIX));
        LuaScriptLoader.load(source, DISABLE_VANILLA_CHAT_SCRIPT);
    }

    /**
     * Removes the registered Lua source and releases it.
     * <p>
     * The running script restores the vanilla chat by itself once the {@code ChatXIsReady} global is
     * unregistered during shutdown, so removing the source only stops future loads.
     */
    public static void uninstall() {
        LuaScriptSource current = source;
        source = null;
        if (current != null) {
            LuaScriptLoader.removeSource(current);
        }
    }
}
