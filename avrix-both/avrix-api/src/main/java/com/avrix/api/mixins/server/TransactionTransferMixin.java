package com.avrix.api.mixins.server;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.ItemTransferObservation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.characters.IsoPlayer;
import zombie.core.Transaction;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.network.GameServer;

/**
 * Observes successful transfers in the ordinary Java branch of {@link Transaction}.
 */
@Mixin(value = Transaction.class, remap = false)
public class TransactionTransferMixin {
    private static final String UPDATE_ITEM = "updateItem(Lzombie/core/Transaction$TransactionEntry;)Z";

    private TransactionTransferMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Inject(
            method = UPDATE_ITEM,
            at = @At(value = "INVOKE", target = "Lzombie/inventory/ItemContainer;"
                    + "chainContainsContainingItem(Lzombie/inventory/ItemContainer;I)Z"),
            require = 1,
            allow = 1
    )
    private void avrix$captureTransfer(
            @Coerce Object entry, CallbackInfoReturnable<Boolean> info,
            @Local(index = 2) IsoPlayer player, @Local(index = 3) InventoryItem item,
            @Share("avrix$transfer") LocalRef<ItemTransferObservation> transfer
    ) {
        if (GameServer.server && EventManager.hasListeners(AvrixEvents.ITEM_TRANSFERRED)) {
            TransactionEntryAccessor resolved = (TransactionEntryAccessor) entry;
            transfer.set(ItemTransferObservation.capture(
                    player, resolved.avrix$getItemId(), resolved.avrix$getSourceId(), resolved.avrix$getDestinationId(),
                    item
            ));
        }
    }

    @WrapOperation(
            method = UPDATE_ITEM,
            at = @At(value = "INVOKE", target = "Lzombie/inventory/ItemContainer;"
                    + "addItem(Lzombie/inventory/InventoryItem;)Lzombie/inventory/InventoryItem;"),
            require = 1,
            allow = 1
    )
    private InventoryItem avrix$observeInsertion(
            ItemContainer container, InventoryItem item, Operation<InventoryItem> original,
            @Share("avrix$transfer") LocalRef<ItemTransferObservation> transfer
    ) {
        ItemTransferObservation observation = transfer.get();
        if (observation == null || !observation.isNewInsertion(container, item)) {
            return original.call(container, item);
        }

        InventoryItem result = original.call(container, item);
        observation.recordInsertion(result);
        return result;
    }

    @Inject(method = UPDATE_ITEM, at = @At("TAIL"), require = 1, allow = 1)
    private void avrix$publishCompletedTransfer(
            CallbackInfoReturnable<Boolean> info, @Share("avrix$transfer") LocalRef<ItemTransferObservation> transfer
    ) {
        ItemTransferObservation observation = transfer.get();
        if (observation != null && info.getReturnValueZ()) {
            observation.publishCompleted();
        }
    }
}
