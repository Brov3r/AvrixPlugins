package com.avrix.api.utils;

import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.fields.ContainerID;
import zombie.network.packets.INetworkPacket;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleManager;
import zombie.vehicles.VehiclePart;

record ItemContainerTarget(IsoGameCharacter character, UdpConnection connection, IsoGridSquare square,
                           VehiclePart vehiclePart) {

    static ItemContainerTarget resolve(ItemContainer container) {
        if (container == null || GameClient.client || IsoWorld.instance == null
                || "floor".equals(container.getType())) {
            return null;
        }
        InventoryItem bag = container.getContainingItem();
        ItemContainer outer = bag == null ? container : bag.getOutermostContainer();
        IsoGameCharacter character = container.getCharacter();
        if (character instanceof IsoPlayer player) {
            return playerTarget(container, bag, outer, player);
        }

        IsoObject parent = outer == null ? container.getWorldItem() : outer.getParent();
        IsoGridSquare square = parent == null ? null : parent.square;
        VehiclePart part = outer == null ? null : outer.getVehiclePart();
        if (!GameServer.server) {
            return new ItemContainerTarget(character, null, square, part);
        }
        if (character != null || GameServer.udpEngine == null || square == null || IsoWorld.instance.currentCell == null
                || (parent instanceof BaseVehicle && (part == null || VehicleManager.instance == null))
                || (outer != null && outer != container && !(parent instanceof BaseVehicle))) {
            return null;
        }
        // Verify the exact container the vanilla packet locator resolves, not just its square.
        if (IsoWorld.instance.currentCell.getGridSquare(square.getX(), square.getY(), square.getZ()) != square) {
            return null;
        }
        ContainerID identity = new ContainerID();
        identity.set(container);
        identity.findObject();
        return identity.getContainer() == container ? new ItemContainerTarget(null, null, square, part) : null;
    }

    private static ItemContainerTarget playerTarget(
            ItemContainer container, InventoryItem bag, ItemContainer outer, IsoPlayer player
    ) {
        if (!GameServer.server) {
            return GameplayPlayer.canChange(player) ? new ItemContainerTarget(player, null, null, null) : null;
        }
        UdpConnection owner = GameplayPlayer.readyConnection(player);
        if (owner == null || outer != player.getInventory()) {
            return null;
        }
        // A bag whose internal container points directly to a player would be encoded as their main inventory.
        if (container != outer && (!(bag instanceof InventoryContainer nested) || nested.getInventory() != container
                || container.getParent() instanceof IsoPlayer || player.square == null
                || outer.getItemWithIDRecursiv(bag.getID()) != bag)) {
            return null;
        }
        return new ItemContainerTarget(player, owner, null, null);
    }

    void send(PacketType packet, ItemContainer container, Object items) {
        if (connection != null) {
            INetworkPacket.send(connection, packet, container, items);
        } else if (GameServer.server && square != null) {
            INetworkPacket.sendToRelative(packet, square.getX(), square.getY(), container, items);
        }
    }

    void markChanged(ItemContainer container) {
        if (vehiclePart != null) {
            vehiclePart.setContainerContentAmount(vehiclePart.getItemContainer().getCapacityWeight());
        }
        if (square != null) {
            container.setExplored(true);
            square.flagForHotSave();
        }
    }
}
