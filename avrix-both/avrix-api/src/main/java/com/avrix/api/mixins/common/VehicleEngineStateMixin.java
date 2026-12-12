package com.avrix.api.mixins.common;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.network.GameClient;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.BaseVehicle.engineStateTypes;
import zombie.vehicles.VehicleEngine;
import zombie.vehicles.VehicleEngineStateChangeReason;
import zombie.vehicles.VehiclePart;

/**
 * Publishes runtime state transitions from {@link VehicleEngine} on the server and in single-player.
 */
@Mixin(value = VehicleEngine.class, remap = false)
public class VehicleEngineStateMixin {

    @Shadow
    @Final
    private VehiclePart part;

    @Shadow
    private engineStateTypes state;

    private VehicleEngineStateMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Inject(
            method = "notifyListeners(Lzombie/vehicles/BaseVehicle$engineStateTypes;"
                    + "Lzombie/vehicles/BaseVehicle$engineStateTypes;"
                    + "Lzombie/vehicles/VehicleEngineStateChangeReason;)V",
            at = @At("TAIL"),
            require = 1,
            allow = 1
    )
    private void avrix$afterNotifyingEngineListeners(
            engineStateTypes previous, engineStateTypes current, VehicleEngineStateChangeReason reason,
            CallbackInfo info
    ) {
        avrix$publishEngineTransition(part, previous, current, reason);
    }

    @WrapMethod(method = "doIdle()V", require = 1, allow = 1)
    private void avrix$observeEngineIdle(Operation<Void> original) {
        if (GameClient.client || !EventManager.hasListeners(AvrixEvents.VEHICLE_ENGINE_STATE_CHANGED)) {
            original.call();
            return;
        }

        engineStateTypes previous = state;
        original.call();
        avrix$publishEngineTransition(part, previous, state, null);
    }

    @Unique
    private static void avrix$publishEngineTransition(
            VehiclePart part, engineStateTypes previous, engineStateTypes current, VehicleEngineStateChangeReason reason
    ) {
        if (previous != current && !GameClient.client
                && EventManager.hasListeners(AvrixEvents.VEHICLE_ENGINE_STATE_CHANGED)
                && part.getOwner() instanceof BaseVehicle vehicle && !vehicle.isRemovedFromWorld()) {
            EventManager.publish(AvrixEvents.VEHICLE_ENGINE_STATE_CHANGED, vehicle, previous, current, reason);
        }
    }
}
