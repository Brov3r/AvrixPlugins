package com.avrix.api.mixins.client;

import com.avrix.api.scheduler.SchedulerRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.GameWindow;

/**
 * Mixin for {@link GameWindow} that runs scheduled game work once per client logic tick.
 */
@Mixin(GameWindow.class)
public class GameWindowMixin {

    private GameWindowMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Inject(method = "frameStep()V", at = @At("HEAD"), require = 1, allow = 1)
    private static void runScheduledGameTasks(CallbackInfo callback) {
        SchedulerRuntime.gameTick();
    }
}
