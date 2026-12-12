package com.avrix.api.events;

import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.network.fields.ContainerID;
import zombie.network.fields.ContainerID.ContainerType;

/**
 * Tracks the source, insertion and final placement of one item for the transaction mixin.
 */
public final class ItemTransferObservation {
    private final ItemTransferEvent event;
    private final InventoryItem item;
    private final ItemContainer destination;
    private final IsoWorldInventoryObject sourceWorldItem;
    private boolean inserted;

    private ItemTransferObservation(
            ItemTransferEvent event, InventoryItem item, ItemContainer destination,
            IsoWorldInventoryObject sourceWorldItem
    ) {
        this.event = event;
        this.item = item;
        this.destination = destination;
        this.sourceWorldItem = sourceWorldItem;
    }

    /**
     * Captures resolved endpoints before the native transaction moves the item.
     *
     * @param player        actor resolved by the transaction
     * @param entryItemId   native entry identifier, including world-item sentinels
     * @param sourceId      source descriptor resolved by the transaction
     * @param destinationId destination descriptor resolved by the transaction
     * @param item          exact instance selected by the native transfer
     * @return observation of a verifiable source, or {@code null} when the move cannot be tracked
     */
    public static ItemTransferObservation capture(
            IsoPlayer player, int entryItemId, ContainerID sourceId, ContainerID destinationId, InventoryItem item
    ) {
        ContainerType sourceType = sourceId.getContainerType();
        if (entryItemId == -1 && sourceType == ContainerType.DeadBody) {
            return null;
        }

        ItemContainer from = sourceId.getContainer();
        ItemContainer to = destinationId.getContainer();
        if (from == null || to == null || from == to) {
            return null;
        }

        int itemId = item.getID();
        boolean fromGround = sourceType == ContainerType.Floor
                || (sourceType == ContainerType.WorldObject && (entryItemId == -1 || !hasWorldContainer(sourceId)));
        IsoWorldInventoryObject worldItem = fromGround ? item.getWorldItem() : null;
        IsoGridSquare sourceSquare = worldItem == null ? null : worldItem.getSquare();
        if (fromGround ? !isOnSquare(worldItem, item, sourceSquare) : from.getItemWithID(itemId) != item) {
            return null;
        }

        ContainerType destinationType = destinationId.getContainerType();
        if (destinationType == ContainerType.WorldObject && !hasWorldContainer(destinationId)) {
            return null;
        }
        boolean toGround = destinationType == ContainerType.Floor;
        IsoGridSquare destinationSquare = resolvedSquare(destinationId, to);
        if (toGround && (destinationSquare == null || destinationSquare == sourceSquare)) {
            return null;
        }

        ItemTransferEvent.Endpoint source = new ItemTransferEvent.Endpoint(
                sourceType, fromGround ? null : from, fromGround ? sourceSquare : resolvedSquare(sourceId, from)
        );
        ItemTransferEvent.Endpoint target = new ItemTransferEvent.Endpoint(
                destinationType, toGround ? null : to, destinationSquare
        );
        return new ItemTransferObservation(
                new ItemTransferEvent(player, itemId, item.getFullType(), source, target), item, to, worldItem
        );
    }

    /**
     * Checks whether this call can insert the observed item for the first time.
     *
     * @param container container about to receive the item
     * @param candidate instance passed to the insert call
     * @return whether the call targets the observed destination and its item slot is free
     */
    public boolean isNewInsertion(ItemContainer container, InventoryItem candidate) {
        return container == destination && candidate == item && container.getItemWithID(event.itemId()) == null;
    }

    /**
     * Records the result of the eligible native insert call.
     *
     * @param result instance returned by the insert, or {@code null} if it did not insert an item
     */
    public void recordInsertion(InventoryItem result) {
        inserted = result == item && destination.getItemWithID(event.itemId()) == item;
    }

    /**
     * Publishes the event if the successful native branch left the item at its new location.
     */
    public void publishCompleted() {
        if (!inserted || isStillAtSource()) {
            return;
        }

        IsoWorldInventoryObject worldItem = item.getWorldItem();
        IsoGridSquare worldSquare = worldItem == null ? null : worldItem.getSquare();
        if (event.destination().type() == ContainerType.Floor) {
            if (worldSquare != event.destination().square() || !isOnSquare(worldItem, item, worldSquare)) {
                return;
            }
        } else if (item.getContainer() != destination || destination.getItemWithID(event.itemId()) != item
                || isOnSquare(worldItem, item, worldSquare)) {
            return;
        }

        EventManager.publish(AvrixEvents.ITEM_TRANSFERRED, event);
    }

    private boolean isStillAtSource() {
        if (sourceWorldItem != null) {
            return event.source().square().getWorldObjects().contains(sourceWorldItem);
        }
        return event.source().container().getItems().contains(item);
    }

    private static boolean isOnSquare(IsoWorldInventoryObject worldItem, InventoryItem item, IsoGridSquare square) {
        return worldItem != null && square != null
                && worldItem.getItem() == item && square.getWorldObjects().contains(worldItem);
    }

    private static boolean hasWorldContainer(ContainerID endpoint) {
        return endpoint.getObject() instanceof IsoWorldInventoryObject worldItem
                && worldItem.getItem() instanceof InventoryContainer;
    }

    private static IsoGridSquare resolvedSquare(ContainerID endpoint, ItemContainer container) {
        IsoObject object = endpoint.getObject();
        return object == null ? container.getSourceGrid() : object.getSquare();
    }
}
