package io.github.brov3r.richmessages;

import com.avrix.api.config.Config;
import com.avrix.api.config.ConfigManager;
import com.avrix.api.events.EventManager;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MotdSettings;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.message.AdvertisementScheduler;
import io.github.brov3r.richmessages.message.MessageService;
import io.github.brov3r.richmessages.message.PlayerActivityListener;
import io.github.brov3r.richmessages.message.VanillaDeathAnnouncement;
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
    private VanillaDeathAnnouncement vanillaDeathAnnouncement;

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

        MixinState.setVanillaMotdDisabled(shouldDisableVanillaMotd(values.motd()));
        this.vanillaDeathAnnouncement = new VanillaDeathAnnouncement(shouldSuppressVanillaDeath(values.death()));

        EventManager.register(data, new PlayerActivityListener(messages));
        EventManager.register(data, advertisements);
        EventManager.register(data, vanillaDeathAnnouncement);
        LOGGER.info("RichMessages initialized: join={}, leave={}, death={}, kill={}, motd={}, advertisements={}",
                values.join().enabled(), values.leave().enabled(), values.death().enabled(), values.kill().enabled(),
                values.motd().enabled(), values.advertisements().enabled());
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
        if (vanillaDeathAnnouncement != null) {
            vanillaDeathAnnouncement.restore();
            vanillaDeathAnnouncement = null;
        }

        MixinState.setVanillaMotdDisabled(false);
        if (current != null) {
            EventManager.unregisterAll(current);
            ConfigManager.unload(current);
        }
        LOGGER.info("RichMessages shut down");
    }

    static boolean shouldDisableVanillaMotd(MotdSettings motd) {
        if (!motd.enabled() || !motd.disableVanilla()) {
            return false;
        }
        if (!motd.messages().isEmpty()) {
            return true;
        }
        for (MessageOverride override : motd.overrides()) {
            if (!override.messages().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static boolean shouldSuppressVanillaDeath(DeathSettings death) {
        if (!death.enabled()) {
            return false;
        }
        if (!death.pvp().isEmpty() || !death.zombie().isEmpty()
                || !death.environment().isEmpty() || !death.fallback().isEmpty()) {
            return true;
        }
        for (DeathOverride override : death.overrides()) {
            if (!override.pvp().isEmpty() || !override.zombie().isEmpty()
                    || !override.environment().isEmpty() || !override.fallback().isEmpty()) {
                return true;
            }
        }
        return false;
    }

}
