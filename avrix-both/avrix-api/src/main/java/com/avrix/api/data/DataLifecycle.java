package com.avrix.api.data;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.ServerSavePhaseEvent;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.time.Duration;
import java.util.concurrent.RejectedExecutionException;

/**
 * Connects persistent data flushing to server lifecycle events and the shared scheduler.
 * <p>
 * The listener and the periodic flush are installed lazily when the first plugin store is created,
 * installed only once while active, and removed when the last plugin store closes or the last lazy
 * open fails. Player disconnects flush only stores that opted into player data.
 */
final class DataLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataLifecycle.class);
    private static final Duration FLUSH_INTERVAL = Duration.ofSeconds(30);
    private static final Object OWNER = new Object();

    private static final Object LISTENER = new Object() {

        /**
         * Flushes persistent data when a native server save is about to start.
         *
         * @param event save phase notification
         */
        @SubscribeEvent(AvrixEvents.SERVER_SAVE_PHASE)
        public void onServerSavePhase(ServerSavePhaseEvent event) {
            if (event != null && event.phase() == ServerSavePhaseEvent.Phase.STARTED) {
                Data.flushAllAsync();
            }
        }

        /**
         * Preloads player records for plugins that opted into player data.
         *
         * @param player player that finished connecting
         */
        @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
        public void onPlayerConnected(IsoPlayer player) {
            if (player != null) {
                Data.preloadPlayer(Core.gameSaveWorld(), player.getUsername());
            }
        }

        /**
         * Flushes only plugins that opted into player data when a player disconnects.
         */
        @SubscribeEvent(AvrixEvents.PLAYER_DISCONNECT)
        public void onPlayerDisconnect() {
            Data.flushPlayersAsync();
        }

        /**
         * Flushes all persistent data before the dedicated server stops.
         */
        @SubscribeEvent(AvrixEvents.SERVER_STOPPING)
        public void onServerStopping() {
            Data.flushAllAsync();
        }
    };

    private static boolean registered;
    private static boolean scheduled;

    /**
     * Prevents instantiation of the static lifecycle coordinator.
     *
     * @throws UnsupportedOperationException always
     */
    private DataLifecycle() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Registers the lifecycle listener and the periodic flush the first time a store becomes active.
     * Repeated activations while a store is active are ignored.
     */
    static synchronized void activate() {
        if (!registered) {
            EventManager.register(LISTENER);
            registered = true;
        }
        if (!scheduled) {
            try {
                Scheduler.get().runRepeatingOnTick(OWNER, FLUSH_INTERVAL, FLUSH_INTERVAL, Data::flushAllAsync);
                scheduled = true;
            } catch (RejectedExecutionException e) {
                LOGGER.warn("Failed to schedule the periodic persistent data flush", e);
            }
        }
    }

    /**
     * Removes the lifecycle listener and cancels the periodic flush when no store remains active,
     * including when the last lazy store open failed.
     */
    static synchronized void deactivate() {
        if (scheduled) {
            Scheduler.get().cancelAll(OWNER);
            scheduled = false;
        }
        if (registered) {
            EventManager.unregister(LISTENER);
            registered = false;
        }
    }
}
