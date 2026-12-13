package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.backup.BackupCoordinator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.network.ServerMap;

/**
 * Mixin for {@link ServerMap} that signals a completed non-quit world save.
 * <p>
 * The hook runs at the return of {@code QueuedSaveAll(boolean)}. Only a non-quit save is reported,
 * because a quit save is not followed by the backup worker. The signal captures a
 * {@code SaveFence} for a pending requested backup; unrelated saves are ignored by the coordinator.
 */
@Mixin(ServerMap.class)
public class ServerMapSaveMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ServerMapSaveMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Reports the successful return of a normal world save.
     *
     * @param quit     whether the save belongs to a server quit
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "QueuedSaveAll(Z)V",
            at = @At("RETURN"),
            require = 1,
            allow = 1
    )
    private void survivex$signalSaveFinished(boolean quit, CallbackInfo callback) {
        if (!quit) {
            BackupCoordinator.saveFinished();
        }
    }
}
