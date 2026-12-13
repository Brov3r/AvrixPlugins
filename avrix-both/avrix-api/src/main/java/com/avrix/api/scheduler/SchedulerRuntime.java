package com.avrix.api.scheduler;

import com.avrix.api.GameProvider;
import com.avrix.core.Environment;
import com.avrix.core.ServiceManager;
import com.avrix.plugins.PluginData;

import java.util.Objects;

/**
 * Connects the scheduler to the Avrix API entrypoint and game mixins.
 * Plugins submit work through {@link Scheduler} instead of calling these hooks.
 */
public final class SchedulerRuntime {

    private static volatile Scheduler shared;

    private SchedulerRuntime() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static Scheduler instance() {
        Scheduler current = shared;
        if (current == null) {
            synchronized (SchedulerRuntime.class) {
                current = shared;
                if (current == null) {
                    current = new Scheduler(System::nanoTime, isClient());
                    shared = current;
                }
            }
        }
        return current;
    }

    private static boolean isClient() {
        return ServiceManager.find(GameProvider.class)
                .map(GameProvider::getEnvironment)
                .filter(Environment.CLIENT::equals)
                .isPresent();
    }

    /**
     * Runs the game queue from the game thread once per client or dedicated server tick.
     */
    public static void gameTick() {
        instance().runTick();
    }

    /**
     * Runs the render queue from the client display hook before the buffer swap.
     */
    public static void renderFrame() {
        instance().runRenderFrame();
    }

    /**
     * Detaches and closes the persistent scheduler of one plugin without stopping the shared scheduler.
     *
     * @param plugin plugin whose persistent scheduler is closed
     * @throws NullPointerException if the plugin is null
     */
    public static void closePersistent(PluginData plugin) {
        Objects.requireNonNull(plugin, "plugin");
        Scheduler current = shared;
        if (current != null) {
            current.closePersistent(plugin);
        }
    }

    /**
     * Detaches and closes every persistent scheduler without stopping the shared scheduler.
     * Used before shared databases close and safe to repeat.
     */
    public static void closeAllPersistent() {
        Scheduler current = shared;
        if (current != null) {
            current.closeAllPersistent();
        }
    }

    /**
     * Permanently stops the shared scheduler, its persistent tasks and outstanding tasks during shutdown.
     */
    public static void shutdown() {
        instance().shutdown();
    }
}
