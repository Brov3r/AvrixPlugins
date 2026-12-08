package io.github.brov3r.richmessages;

import com.avrix.api.config.Config;
import com.avrix.api.config.ConfigManager;
import com.avrix.api.events.EventManager;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.message.AdvertisementScheduler;
import io.github.brov3r.richmessages.message.MessageService;
import io.github.brov3r.richmessages.message.PlayerActivityListener;
import io.github.brov3r.richmessages.mixins.MixinState;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RichMessages plugin entrypoint.
 */
public final class Main implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);

    private PluginData data;
    private Config<RichMessagesConfig> config;
    private MessageService messages;
    private AdvertisementScheduler advertisements;

    /**
     * Loads the configuration and registers chat event listeners.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    @Override
    public void onInitialize(PluginData data) {
        this.data = data;
        this.config = ConfigManager.loadDefaultConfig(data, RichMessagesConfig.class);

        RichMessagesConfig values = config.get();
        VariantSelector variants = new VariantSelector();
        this.messages = new MessageService(values, variants);
        this.advertisements = new AdvertisementScheduler(values.advertisements(), messages);

        MixinState.setVanillaMotdDisabled(values.motd().enabled()
                && values.motd().disableVanilla()
                && !values.motd().messages().isEmpty());

        EventManager.register(data, new PlayerActivityListener(messages));
        EventManager.register(data, advertisements);
    }

    /**
     * Removes listeners, resets mixin state, and releases the configuration cache.
     */
    @Override
    public void onShutdown() {
        PluginData current = data;
        data = null;
        config = null;
        messages = null;
        advertisements = null;

        MixinState.setVanillaMotdDisabled(false);
        if (current != null) {
            EventManager.unregisterAll(current);
            ConfigManager.unload(current);
        }
    }
}
