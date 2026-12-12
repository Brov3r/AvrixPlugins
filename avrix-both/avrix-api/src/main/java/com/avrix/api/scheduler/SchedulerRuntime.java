package com.avrix.api.scheduler;

import com.avrix.api.GameProvider;
import com.avrix.core.Environment;
import com.avrix.core.ServiceManager;

/**
 * Connects the scheduler to the Avrix API entrypoint and game mixins.
 * Plugins submit work through {@link Scheduler} instead of calling these hooks.
 */
public final class SchedulerRuntime {

    static final Scheduler INSTANCE = new Scheduler(
            System::nanoTime,
            ServiceManager.find(GameProvider.class)
                    .map(GameProvider::getEnvironment)
                    .filter(Environment.CLIENT::equals)
                    .isPresent()
    );

    private SchedulerRuntime() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Runs the game queue from the game thread once per client or dedicated server tick.
     */
    public static void gameTick() {
        INSTANCE.runTick();
    }

    /**
     * Runs the render queue from the client display hook before the buffer swap.
     */
    public static void renderFrame() {
        INSTANCE.runRenderFrame();
    }

    /**
     * Permanently stops the shared scheduler and cancels outstanding tasks during Avrix API shutdown.
     */
    public static void shutdown() {
        INSTANCE.shutdown();
    }
}
