package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.backup.SaveFence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin for {@code zombie.network.ServerPlayersVehicles$SPVThread} that counts finished save
 * iterations.
 * <p>
 * The hook runs after {@code runInner()} has processed the player database and the vehicle database,
 * so one completed iteration means both stores were polled once. The backup worker needs two
 * iterations after a capture to commit records that were still pending while an earlier iteration was
 * already running. Only a counter is updated, the thread itself is not modified.
 */
@Mixin(targets = "zombie.network.ServerPlayersVehicles$SPVThread", remap = false)
public class PlayerSaveCycleMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private PlayerSaveCycleMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Signals a finished player and vehicle save iteration.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "runInner()V", at = @At("RETURN"), require = 1, allow = 1)
    private void survivex$signalCompletedCycle(CallbackInfo callback) {
        SaveFence.onSaveCycleCompleted();
    }
}
