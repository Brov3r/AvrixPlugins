package com.avrix.api.mixins.server;

import com.avrix.api.events.SafehouseChanges;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.iso.areas.SafeHouse;

import java.util.ArrayList;
import java.util.Iterator;

/**
 * Observes native {@link SafeHouse} registry and member mutations, including timed expiry.
 */
@Mixin(value = SafeHouse.class, remap = false)
public class SafehouseMutationMixin {

    private SafehouseMutationMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "addSafeHouse(IIIILjava/lang/String;)Lzombie/iso/areas/SafeHouse;",
            at = @At(value = "INVOKE", target = "Ljava/util/ArrayList;add(Ljava/lang/Object;)Z"),
            require = 1,
            allow = 1
    )
    private static boolean avrix$observeAddition(ArrayList<SafeHouse> list, Object house, Operation<Boolean> original) {
        boolean added = original.call(list, house);
        if (added) {
            SafehouseChanges.added((SafeHouse) house);
        }
        return added;
    }

    @WrapOperation(
            method = "removeSafeHouse(Lzombie/iso/areas/SafeHouse;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/ArrayList;remove(Ljava/lang/Object;)Z"),
            require = 1,
            allow = 1
    )
    private static boolean avrix$observeRemoval(ArrayList<SafeHouse> list, Object house, Operation<Boolean> original) {
        boolean removed = original.call(list, house);
        if (removed) {
            SafehouseChanges.removed((SafeHouse) house, false);
        }
        return removed;
    }

    @WrapMethod(
            method = {"addPlayer(Ljava/lang/String;)V", "removePlayer(Ljava/lang/String;)V"},
            require = 2,
            allow = 2
    )
    private void avrix$observeMembership(String username, Operation<Void> original) {
        try (SafehouseChanges.Operation change = SafehouseChanges.changing((SafeHouse) (Object) this, null)) {
            original.call(username);
        }
    }

    @WrapOperation(
            method = "update()V",
            at = @At(value = "INVOKE", target = "Ljava/util/Iterator;remove()V"),
            require = 1,
            allow = 1
    )
    private static void avrix$observeExpiry(
            Iterator<SafeHouse> iterator, Operation<Void> original, @Local(index = 5) SafeHouse house
    ) {
        original.call(iterator);
        SafehouseChanges.removed(house, true);
    }
}
