package io.github.brov3r.survivex;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.config.Config;
import com.avrix.api.config.ConfigManager;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import io.github.brov3r.survivex.access.PermissionCommands;
import io.github.brov3r.survivex.access.RoleCommands;
import io.github.brov3r.survivex.backup.BackupCommands;
import io.github.brov3r.survivex.backup.ChunkCommands;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.KitCommands;
import io.github.brov3r.survivex.moderation.ModerationCommands;
import io.github.brov3r.survivex.moderation.Restrictions;
import io.github.brov3r.survivex.player.HealthCommands;
import io.github.brov3r.survivex.player.InfoCommands;
import io.github.brov3r.survivex.player.InventoryCommands;
import io.github.brov3r.survivex.player.KillCounters;
import io.github.brov3r.survivex.player.PlayerHistory;
import io.github.brov3r.survivex.player.StatsCommands;
import io.github.brov3r.survivex.reward.DailyCommands;
import io.github.brov3r.survivex.reward.PromoCommands;
import io.github.brov3r.survivex.reward.ReferralCommands;
import io.github.brov3r.survivex.social.MailCommands;
import io.github.brov3r.survivex.social.SocialCommands;
import io.github.brov3r.survivex.travel.Places;
import io.github.brov3r.survivex.travel.TravelCommands;
import io.github.brov3r.survivex.vehicle.VehicleCommands;
import io.github.brov3r.survivex.world.CleanupCommands;
import io.github.brov3r.survivex.world.SeasonReset;
import io.github.brov3r.survivex.world.WipeCommands;
import io.github.brov3r.survivex.world.WorldCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.ZomboidFileSystem;
import zombie.core.Core;
import zombie.network.GameServer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Server-side entrypoint of the SurviveX plugin.
 * <p>
 * The plugin loads its configuration and registers itself as a game event listener during
 * initialization, and starts all world-scoped services on {@code OnServerStarted}, because
 * commands, kits and travel points depend on a fully loaded world. The world database is opened
 * through the shared Avrix database registry and is closed through that registry by this
 * plugin instance only. Stopping is idempotent, so a failed start and a later shutdown release
 * the same resources exactly once.
 */
public final class SurviveXPlugin implements Plugin {

    private static final Logger LOGGER = LoggerFactory.getLogger(SurviveXPlugin.class);

    private PluginData data;
    private Config<CommentedConfigurationNode> config;
    private UUID worldId;
    /**
     * Handle of the world database opened through the shared Avrix database registry.
     * <p>
     * A non-null value means this plugin instance opened the database, so it also closes it on release.
     */
    private SqliteDatabase database;
    private Places places;
    private Restrictions restrictions;
    private PlayerHistory history;
    private KillCounters counters;
    private boolean started;
    private boolean released;

    /**
     * Creates the plugin entrypoint instance.
     */
    public SurviveXPlugin() {
    }

    /**
     * Stores the plugin data, loads the default configuration and registers the plugin as an event listener.
     * <p>
     * The configuration is loaded once per plugin instance during initialization, before the first game
     * event is handled, and is released together with the plugin.
     *
     * @param pluginData plugin metadata and archive access provided by Avrix
     * @throws RuntimeException if the default configuration cannot be loaded, or if the event listener
     *                          cannot be registered; a configuration loaded before the failure is unloaded
     *                          before the exception is rethrown
     */
    @Override
    public void onInitialize(PluginData pluginData) {
        this.data = pluginData;
        this.config = ConfigManager.loadDefaultConfig(data);
        try {
            EventManager.register(this, this);
        } catch (RuntimeException ex) {
            ConfigManager.unload(data);
            throw ex;
        }
    }

    /**
     * Releases all plugin resources, including those left by a partially failed start.
     */
    @Override
    public void onShutdown() {
        release();
    }

    /**
     * Starts world-scoped command services after the dedicated server has finished starting.
     * <p>
     * Duplicate game events are ignored so the services are created only once per process.
     */
    @SubscribeEvent("OnServerStarted")
    private void onServerStarted() {
        if (started) {
            LOGGER.debug("SurviveX world services are already started; ignoring duplicate event");
            return;
        }
        started = true;

        try {
            CommandBook book = new CommandBook(this, config.node());
            worldId = UUID.nameUUIDFromBytes(
                    (GameServer.serverName + '\0' + Core.gameSaveWorld()).getBytes(StandardCharsets.UTF_8));
            database = Databases.open(data, "survivex-" + worldId);
            SeasonReset.apply(database, data.getDataDirectory().orElseThrow(),
                    Path.of(ZomboidFileSystem.instance.getSaveDir()), GameServer.serverName, Core.gameSaveWorld());

            places = new Places(database);
            places.start(this);
            TravelCommands.register(book, places);

            restrictions = new Restrictions(database);
            restrictions.start(this);
            ModerationCommands.register(book, restrictions);

            KitCommands.register(book, database);
            InventoryCommands.register(book);
            HealthCommands.register(book);
            InfoCommands.register(book, database);

            history = new PlayerHistory(database);
            history.start(book);

            RoleCommands.register(book);
            PermissionCommands.register(book);
            PromoCommands.register(book, database);
            ReferralCommands.register(book, database, history);
            counters = new KillCounters(database);
            counters.start(book.owner());
            StatsCommands.register(book, database, history, counters);

            WorldCommands.register(book);
            VehicleCommands.register(book);
            CleanupCommands.register(book);
            BackupCommands.register(book, database, () -> history.checkpointForBackup(counters));
            ChunkCommands.register(book);
            DailyCommands.register(book, database);
            SocialCommands.register(book);
            MailCommands.register(book, database);
            WipeCommands wipe = new WipeCommands(book);
            wipe.register();
            book.registerManagement(config);
            book.registerTextCommands();

            config.save();
            wipe.resume();
            LOGGER.info("SurviveX started for world '{}' on server '{}'",
                    Core.gameSaveWorld(), GameServer.serverName);
        } catch (RuntimeException ex) {
            LOGGER.error("Failed to start SurviveX for world '{}'", Core.gameSaveWorld(), ex);
            release();
        }
    }

    /**
     * Stops world services, closes the databases of this plugin and unregisters all plugin-owned registrations.
     * <p>
     * The world database is opened through the shared Avrix database registry, which owns the opened
     * handles. This method closes only the databases of this plugin instance through that registry,
     * after the services that use them have stopped, and never shuts the registry down globally.
     * The method is idempotent: later calls do nothing, so a failed start followed by a shutdown
     * never releases the same resources twice.
     */
    private void release() {
        if (released) {
            return;
        }
        released = true;

        try {
            CommandManager.unregisterAll(this);
            EventManager.unregisterAll(this);
            Scheduler.get().cancelAll(this);
            stopService("backup", BackupCommands::shutdown);
            stopService("chunks", ChunkCommands::shutdown);

            if (places != null) {
                stopService("places", places::stop);
                places = null;
            }
            if (restrictions != null) {
                stopService("restrictions", restrictions::stop);
                restrictions = null;
            }
            if (history != null) {
                stopService("history", history::stop);
                history = null;
            }
            if (counters != null) {
                stopService("counters", counters::stop);
                counters = null;
            }
        } finally {
            try {
                if (database != null) {
                    Databases.closeAll(data);
                    database = null;
                }
            } finally {
                if (data != null) {
                    ConfigManager.unload(data);
                }
            }
        }
    }

    /**
     * Stops one world service, logging its failure so the remaining services still shut down.
     *
     * @param name service name used in the log message
     * @param stop stop action of the service
     */
    private void stopService(String name, Runnable stop) {
        try {
            stop.run();
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to stop SurviveX service '{}'", name, ex);
        }
    }
}
