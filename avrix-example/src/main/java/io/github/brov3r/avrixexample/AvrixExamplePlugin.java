package io.github.brov3r.avrixexample;

import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minimal example plugin for the Avrix loader.
 * <p>
 * The class demonstrates the plugin entrypoint contract: implement {@link Plugin}
 * and acquire resources in {@link #onInitialize(PluginData)}.
 */
public final class AvrixExamplePlugin implements Plugin {

    private static final Logger LOGGER = LoggerFactory.getLogger(AvrixExamplePlugin.class);

    /**
     * Initializes the plugin and logs its identifier and version.
     *
     * @param pluginData plugin metadata and archive access
     */
    @Override
    public void onInitialize(PluginData pluginData) {
        LOGGER.info("Avrix example plugin [{}] v{} initialized",
                pluginData.id(),
                pluginData.metadata().version());
    }

    /**
     * Releases resources owned by the plugin.
     * <p>
     * Avrix calls this method during loader shutdown and also when initialization fails,
     * so the implementation must tolerate partially initialized state.
     */
    @Override
    public void onShutdown() {
        LOGGER.debug("Avrix example plugin shut down");
    }
}
