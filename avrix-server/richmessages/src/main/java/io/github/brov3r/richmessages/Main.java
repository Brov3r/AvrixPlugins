package io.github.brov3r.richmessages;

import com.avrix.api.config.ConfigManager;
import com.avrix.api.events.EventManager;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageTemplate;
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

import java.time.Duration;
import java.util.List;

/**
 * RichMessages plugin entrypoint.
 */
public final class Main implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);

    private PluginData data;
    private VanillaDeathAnnouncement vanillaDeathAnnouncement;

    /**
     * Loads the configuration and registers chat event listeners.
     *
     * @param data plugin metadata and data directory supplied by the loader
     */
    @Override
    public void onInitialize(PluginData data) {
        this.data = data;
        RichMessagesConfig values = ConfigManager.loadDefaultConfig(data, RichMessagesConfig.class).get();

        VariantSelector variants = new VariantSelector();
        MessageService messages = new MessageService(values, variants);
        AdvertisementScheduler advertisementScheduler =
                new AdvertisementScheduler(values.advertisements(), messages);

        MixinState.setVanillaMotdDisabled(shouldDisableVanillaMotd(values.motd()));
        this.vanillaDeathAnnouncement = new VanillaDeathAnnouncement(shouldSuppressVanillaDeath(values.death()));

        EventManager.register(data, new PlayerActivityListener(messages));
        EventManager.register(data, advertisementScheduler);
        EventManager.register(data, vanillaDeathAnnouncement);
        if (values.advertisements().enabled() && hasAnyText(values.advertisements().messages())) {
            Scheduler scheduler = Scheduler.get();
            scheduler.runRepeatingOnTick(data, Duration.ofSeconds(1), Duration.ofSeconds(1),
                    () -> advertisementScheduler.onTick(0L));
        }
        LOGGER.info("RichMessages initialized: join={}, leave={}, death={}, kill={}, motd={}, advertisements={}, "
                        + "kick={}, ban={}",
                values.join().enabled(), values.leave().enabled(), values.death().enabled(), values.kill().enabled(),
                values.motd().enabled(), values.advertisements().enabled(), values.kick().enabled(),
                values.ban().enabled());
    }

    /**
     * Removes listeners, cancels scheduled advertisements, resets mixin state, and releases the configuration cache.
     *
     * @throws RuntimeException when listener removal, config unloading, or advertisement cancellation fails
     */
    @Override
    public void onShutdown() {
        PluginData current = data;
        data = null;
        if (vanillaDeathAnnouncement != null) {
            vanillaDeathAnnouncement.restore();
            vanillaDeathAnnouncement = null;
        }

        MixinState.setVanillaMotdDisabled(false);
        if (current != null) {
            runCleanup(
                    () -> Scheduler.get().cancelAll(current),
                    () -> EventManager.unregisterAll(current),
                    () -> ConfigManager.unload(current)
            );
        }
        LOGGER.info("RichMessages shut down");
    }

    /**
     * Checks whether the custom MOTD should replace the vanilla welcome for every player.
     * <p>
     * An override participates only when it addresses at least one nonblank role or player.
     *
     * @param motd MOTD settings to inspect
     * @return {@code true} when enabled vanilla suppression has at least one nonblank variant
     */
    static boolean shouldDisableVanillaMotd(MotdSettings motd) {
        if (!motd.enabled() || !motd.disableVanilla()) {
            return false;
        }
        if (hasAnyText(motd.messages())) {
            return true;
        }
        for (MessageOverride override : motd.overrides()) {
            if (hasSelector(override.roles(), override.players()) && hasAnyText(override.messages())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether vanilla death announcements should be suppressed for every player.
     * <p>
     * An override participates only when it addresses at least one nonblank role or player.
     *
     * @param death death settings to inspect
     * @return {@code true} when death messages are enabled and at least one nonblank variant exists
     */
    static boolean shouldSuppressVanillaDeath(DeathSettings death) {
        if (!death.enabled()) {
            return false;
        }
        if (hasDeathText(death)) {
            return true;
        }
        for (DeathOverride override : death.overrides()) {
            if (hasSelector(override.roles(), override.players()) && hasDeathText(override)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Runs every shutdown task and rethrows the first failure after all tasks have been attempted.
     * <p>
     * Later distinct failures are attached to the first one as suppressed exceptions.
     *
     * @param tasks shutdown actions in execution order
     * @throws RuntimeException the first failure, after every remaining task has run
     */
    static void runCleanup(Runnable... tasks) {
        RuntimeException firstFailure = null;
        for (Runnable task : tasks) {
            try {
                task.run();
            } catch (RuntimeException exception) {
                if (firstFailure == null) {
                    firstFailure = exception;
                } else if (firstFailure != exception) {
                    firstFailure.addSuppressed(exception);
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    private static boolean hasDeathText(DeathSettings death) {
        return hasAnyText(death.pvp(), death.zombie(), death.environment(), death.fallback(),
                death.fire(), death.fall());
    }

    private static boolean hasDeathText(DeathOverride override) {
        return hasAnyText(override.pvp(), override.zombie(), override.environment(), override.fallback(),
                override.fire(), override.fall());
    }

    private static boolean hasSelector(List<String> roles, List<String> players) {
        return hasNonBlank(roles) || hasNonBlank(players);
    }

    private static boolean hasNonBlank(List<String> values) {
        return values.stream().anyMatch(value -> value != null && !value.isBlank());
    }

    @SafeVarargs
    private static boolean hasAnyText(List<MessageTemplate>... lists) {
        for (List<MessageTemplate> templates : lists) {
            for (MessageTemplate template : templates) {
                if (template != null && !template.text().isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

}
