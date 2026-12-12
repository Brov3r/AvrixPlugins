package com.avrix.api.mixins.common;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import zombie.iso.IsoMetaGrid;
import zombie.network.GameClient;
import zombie.popman.ZombiePopulationManager;

/**
 * Mixin for {@link ZombiePopulationManager} that guards API requests against native startup and shutdown.
 */
@Mixin(ZombiePopulationManager.class)
public abstract class ZombiePopulationLifecycleMixin implements ZombiePopulationAccess {
    @Shadow
    private float zombiesMinPerChunk;

    @Shadow
    private float zombiesMaxPerChunk;

    @Unique
    private boolean avrixPopulationReady;

    @WrapMethod(method = "init(Lzombie/iso/IsoMetaGrid;)V", require = 1, allow = 1)
    private void avrixInitializePopulation(IsoMetaGrid grid, Operation<Void> original) {
        synchronized (this) {
            avrixPopulationReady = false;
            boolean authoritative = !GameClient.client;
            original.call(grid);
            avrixPopulationReady = authoritative && !GameClient.client;
        }
    }

    @WrapMethod(method = "stop()V", require = 1, allow = 1)
    private void avrixStopPopulation(Operation<Void> original) {
        synchronized (this) {
            avrixPopulationReady = false;
            original.call();
        }
    }

    /**
     * Checks whether the authoritative population manager completed native initialization.
     *
     * @return whether native requests can be submitted while holding this manager's monitor
     */
    @Override
    public boolean avrixIsPopulationReady() {
        return avrixPopulationReady;
    }

    /**
     * Returns the current game-side minimum.
     *
     * @return minimum zombies per chunk
     */
    @Override
    public float avrixGetMinPerChunk() {
        return zombiesMinPerChunk;
    }

    /**
     * Returns the current game-side maximum.
     *
     * @return maximum zombies per chunk
     */
    @Override
    public float avrixGetMaxPerChunk() {
        return zombiesMaxPerChunk;
    }
}
