package com.avrix.api.events;

import zombie.characters.IsoPlayer;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoGridSquare;
import zombie.network.fields.ContainerID.ContainerType;

/**
 * Describes one successfully transferred item in a server-side inventory transaction.
 *
 * @param player      player performing the transfer
 * @param itemId      game identifier of the transferred item
 * @param itemType    full script type of the transferred item, or {@code null} if unavailable
 * @param source      location from which the item was removed
 * @param destination location to which the item was moved
 */
public record ItemTransferEvent(IsoPlayer player, int itemId, String itemType, Endpoint source, Endpoint destination) {

    /**
     * Describes one side of the transfer at the time the transaction resolved it.
     * The container and square are live game objects intended for use during synchronous delivery.
     *
     * @param type      resolved game endpoint type
     * @param container actual item container, or {@code null} for a loose world item or ground destination
     * @param square    square associated with the endpoint, or {@code null} if unavailable
     */
    public record Endpoint(ContainerType type, ItemContainer container, IsoGridSquare square) {
    }
}
