package com.avrix.api;

import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.scheduler.SchedulerRuntime;
import com.avrix.api.utils.TemporaryModerationUtils;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;

/**
 * Owns the lifecycle of shared Avrix API services.
 */
public final class AvrixApiPlugin implements Plugin {

    /**
     * Creates the Avrix API entrypoint for the loader.
     */
    public AvrixApiPlugin() {
    }

    /**
     * Initializes the shared scheduler for the active game environment.
     *
     * @param pluginData Avrix API metadata and archive access
     */
    @Override
    public void onInitialize(PluginData pluginData) {
        Scheduler.get();
    }

    /**
     * Stops temporary moderation and closes the shared scheduler.
     */
    @Override
    public void onShutdown() {
        TemporaryModerationUtils.shutdown();
        SchedulerRuntime.shutdown();
    }
}
