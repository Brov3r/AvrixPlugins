package com.avrix.api.mixins.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.Lua.LuaEventManager;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.network.packets.RemoveInventoryItemFromContainerPacket;

/**
 * Updates local player attachments after {@link RemoveInventoryItemFromContainerPacket} removes an item.
 * The ordinary attachment packet skips the local player.
 */
@Mixin(value = RemoveInventoryItemFromContainerPacket.class, remap = false)
public class ContainerItemRemovalMixin {

    private ContainerItemRemovalMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "processClient(Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE", target = "Lzombie/inventory/ItemContainer;removeItemWithID(I)Z"),
            require = 1,
            allow = 1
    )
    private boolean avrix$removeLocalAttachment(ItemContainer container, int id, Operation<Boolean> original) {
        if (!(container.getCharacter() instanceof IsoPlayer player) || !player.isLocalPlayer()) {
            return original.call(container, id);
        }
        InventoryItem item = container.getItemWithID(id);
        boolean removed = original.call(container, id);
        if (removed && item != null && player.isAttachedItem(item)) {
            // Apply the server's removal without echoing a new attachment request.
            player.getAttachedItems().remove(item);
            IsoCell cell = IsoWorld.instance.currentCell;
            if (cell != null) {
                cell.addToProcessItemsRemove(item);
            }
            player.resetEquippedHandsModels();
            LuaEventManager.triggerEvent("OnClothingUpdated", player);
        }
        return removed;
    }
}
