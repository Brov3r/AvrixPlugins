package com.avrix.api.mixins.server;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.core.Transaction;
import zombie.network.fields.ContainerID;

/**
 * Exposes the resolved endpoints of the protected entry type used by {@link Transaction}.
 */
@Mixin(targets = "zombie.core.Transaction$TransactionEntry", remap = false)
public interface TransactionEntryAccessor {

    /**
     * Gets the identifier supplied with the transaction entry.
     *
     * @return the entry identifier, which may be a world-item sentinel
     */
    @Accessor("itemId")
    Integer avrix$getItemId();

    /**
     * Gets the source resolved by the transaction.
     *
     * @return the source descriptor
     */
    @Accessor("sourceId")
    ContainerID avrix$getSourceId();

    /**
     * Gets the destination resolved by the transaction.
     *
     * @return the destination descriptor
     */
    @Accessor("destinationId")
    ContainerID avrix$getDestinationId();
}
