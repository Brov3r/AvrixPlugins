package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Capability;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.entity.ComponentType;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Food;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;
import zombie.network.PacketTypes.PacketType;
import zombie.network.packets.INetworkPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Helpers for creating items and moving them in or out of player inventories and containers.
 * <p>
 * Change inventories on the game thread, in single-player or on the multiplayer
 * server. Changes to live server containers use vanilla packets and are saved
 * by the game. Results describe the local changes, without confirming client
 * receipt. Containers that the server cannot address and virtual floor
 * containers cannot be changed through these helpers.
 * Item spawning uses the game's administrative insertion rules.
 * Actor-aware overloads require the {@link Capability#AddItem} capability.
 */
public final class ItemUtils {

    // The vanilla add-item command limits the number of items spawned in one call.
    private static final int MAX_ADD_COUNT = 100;
    private static final int REMOVE_PACKET_SIZE = 100;

    private ItemUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Creates a new item by its full type name.
     *
     * @param itemType item type, for example {@code Base.Axe}
     * @return created item, or {@code null} when the type is unknown
     */
    public static InventoryItem create(String itemType) {
        if (itemType == null || itemType.isBlank()) {
            return null;
        }
        return InventoryItemFactory.CreateItem(itemType.strip());
    }

    /**
     * Adds a single item to a player's inventory.
     *
     * @param player   target player
     * @param itemType item type
     * @return added item, or {@code null} when it could not be created or added
     */
    public static InventoryItem addItem(IsoPlayer player, String itemType) {
        return addItem(player == null ? null : player.getInventory(), itemType);
    }

    /**
     * Adds items to a player's inventory.
     *
     * @param player   target player
     * @param itemType item type
     * @param count    number of items, limited to 100 per call
     * @return added items, or an empty list
     */
    public static List<InventoryItem> addItem(IsoPlayer player, String itemType, int count) {
        return addItem(player == null ? null : player.getInventory(), itemType, count);
    }

    /**
     * Adds items to a player's inventory and configures every item before it is inserted.
     * <p>
     * Each created item is fully initialised, then passed to the callback exactly once before
     * the insertion and the client notification. The callback may change any item state, such
     * as condition, color or custom name. An exception thrown by the callback propagates to
     * the caller, while items accepted before that point stay in the inventory and are marked
     * as changed.
     *
     * @param player    target player
     * @param itemType  item type
     * @param count     number of items, limited to 100 per call
     * @param configure callback applied to every item before insertion
     * @return added items, or an empty list
     * @throws NullPointerException when {@code configure} is {@code null}
     */
    public static List<InventoryItem> addItem(
            IsoPlayer player, String itemType, int count, Consumer<InventoryItem> configure
    ) {
        Objects.requireNonNull(configure, "configure");
        return addItem(player == null ? null : player.getInventory(), itemType, count, configure);
    }

    /**
     * Adds a single item to a player's inventory after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param player   target player
     * @param itemType item type
     * @return added item, or {@code null} when the actor is not allowed
     */
    public static InventoryItem addItem(IsoPlayer actor, IsoPlayer player, String itemType) {
        return PermissionsManager.hasCapability(actor, Capability.AddItem) ? addItem(player, itemType) : null;
    }

    /**
     * Adds items to a player's inventory after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param player   target player
     * @param itemType item type
     * @param count    number of items, limited to 100 per call
     * @return added items, or an empty list when the actor is not allowed
     */
    public static List<InventoryItem> addItem(IsoPlayer actor, IsoPlayer player, String itemType, int count) {
        return PermissionsManager.hasCapability(actor, Capability.AddItem)
                ? addItem(player, itemType, count)
                : List.of();
    }

    /**
     * Adds items to a player's inventory after checking the actor's capability and configures
     * every item before it is inserted.
     * <p>
     * The callback contract is the same as in {@link #addItem(IsoPlayer, String, int, Consumer)}.
     *
     * @param actor     player performing the action
     * @param player    target player
     * @param itemType  item type
     * @param count     number of items, limited to 100 per call
     * @param configure callback applied to every item before insertion
     * @return added items, or an empty list when the actor is not allowed
     * @throws NullPointerException when {@code configure} is {@code null}
     */
    public static List<InventoryItem> addItem(
            IsoPlayer actor, IsoPlayer player, String itemType, int count, Consumer<InventoryItem> configure
    ) {
        Objects.requireNonNull(configure, "configure");
        return PermissionsManager.hasCapability(actor, Capability.AddItem)
                ? addItem(player, itemType, count, configure)
                : List.of();
    }

    /**
     * Adds a single item to a container.
     *
     * @param container target container
     * @param itemType  item type
     * @return added item, or {@code null} when it could not be added
     */
    public static InventoryItem addItem(ItemContainer container, String itemType) {
        List<InventoryItem> added = addItem(container, itemType, 1);
        return added.isEmpty() ? null : added.getFirst();
    }

    /**
     * Adds items to a container.
     *
     * @param container target container
     * @param itemType  item type
     * @param count     number of items, limited to 100 per call
     * @return added items, or an empty list
     */
    public static List<InventoryItem> addItem(ItemContainer container, String itemType, int count) {
        return addItems(container, itemType, count, null);
    }

    /**
     * Adds items to a container and configures every item before it is inserted.
     * <p>
     * Each created item is fully initialised, then passed to the callback exactly once before
     * the insertion and the client notification. The callback may change any item state, such
     * as condition, color or custom name. An exception thrown by the callback propagates to
     * the caller, while items accepted before that point stay in the container and are marked
     * as changed.
     *
     * @param container target container
     * @param itemType  item type
     * @param count     number of items, limited to 100 per call
     * @param configure callback applied to every item before insertion
     * @return added items, or an empty list
     * @throws NullPointerException when {@code configure} is {@code null}
     */
    public static List<InventoryItem> addItem(
            ItemContainer container, String itemType, int count, Consumer<InventoryItem> configure
    ) {
        Objects.requireNonNull(configure, "configure");
        return addItems(container, itemType, count, configure);
    }

    /**
     * Creates and inserts items, optionally configuring each item before insertion.
     *
     * @param container target container, or {@code null} when nothing can be added
     * @param itemType  item type, or {@code null} when nothing can be added
     * @param count     number of items, limited to 100 per call
     * @param configure callback applied to every item before insertion, or {@code null}
     * @return added items, or an empty list
     */
    private static List<InventoryItem> addItems(
            ItemContainer container, String itemType, int count, Consumer<InventoryItem> configure
    ) {
        if (container == null || itemType == null || itemType.isBlank() || count <= 0) {
            return List.of();
        }
        ItemContainerTarget target = ItemContainerTarget.resolve(container);
        if (target == null) {
            return List.of();
        }

        String type = itemType.strip();
        int limit = Math.min(count, MAX_ADD_COUNT);
        List<InventoryItem> added = new ArrayList<>(limit);
        try {
            for (int index = 0; index < limit; index++) {
                InventoryItem item = InventoryItemFactory.CreateItem(type);
                if (item == null || (item.getScriptItem() != null && item.getScriptItem().obsolete)
                        || (GameServer.server && item.getRegistry_id() < 0)) {
                    break;
                }
                if ((item.isHumanCorpse() || item.isAnimalCorpse()) && item.getByteData() == null
                        && (IsoWorld.instance.currentCell == null
                        || item.createAndStoreDefaultDeadBody(null) == null)) {
                    break;
                }
                if (item instanceof Food food) {
                    food.setHeat(container.getTemperature());
                }
                if (item.hasComponent(ComponentType.FluidContainer) && item.isCookable()) {
                    item.setItemHeat(container.getTemperature());
                }
                if (configure != null) {
                    configure.accept(item);
                }
                if (container.AddItem(item) != item) {
                    break;
                }
                added.add(item);
                target.send(PacketType.AddInventoryItemToContainer, container, item);
            }
        } finally {
            // Earlier insertions must still be saved when a later callback aborts the loop.
            if (!added.isEmpty()) {
                target.markChanged(container);
            }
        }
        return List.copyOf(added);
    }

    /**
     * Removes item instances of a type from the top level of a player's inventory.
     *
     * @param player   target player
     * @param itemType item type
     * @param count    number of items, or a non-positive value to remove all matching items
     * @return number of removed items
     */
    public static int removeItem(IsoPlayer player, String itemType, int count) {
        return removeItem(player == null ? null : player.getInventory(), itemType, count);
    }

    /**
     * Removes items of a type from a player's inventory after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param player   target player
     * @param itemType item type
     * @param count    number of items, or a non-positive value to remove all matching items
     * @return number of removed items, or {@code 0} when the actor is not allowed
     */
    public static int removeItem(IsoPlayer actor, IsoPlayer player, String itemType, int count) {
        return PermissionsManager.hasCapability(actor, Capability.AddItem)
                ? removeItem(player, itemType, count)
                : 0;
    }

    /**
     * Removes item instances of a type directly in a container.
     *
     * @param container target container
     * @param itemType  item type
     * @param count     number of items, or a non-positive value to remove all matching items
     * @return number of removed items
     */
    public static int removeItem(ItemContainer container, String itemType, int count) {
        if (container == null || itemType == null || itemType.isBlank()) {
            return 0;
        }

        ItemContainerTarget target = ItemContainerTarget.resolve(container);
        if (target == null) {
            return 0;
        }

        String type = itemType.strip();
        int limit = count > 0 ? count : Integer.MAX_VALUE;
        List<InventoryItem> matches = new ArrayList<>();
        for (InventoryItem item : container.getItems()) {
            if (type.equals(item.getType()) || type.equals(item.getFullType())) {
                matches.add(item);
            }
        }

        int removed = 0;
        ArrayList<InventoryItem> pending = new ArrayList<>();
        for (InventoryItem item : matches) {
            if (item.getContainer() != container) {
                continue;
            }
            removeEquipment(target.character(), item);
            container.Remove(item);
            if (item.getContainer() == container) {
                continue;
            }
            IsoCell cell = IsoWorld.instance.currentCell;
            if (cell != null) {
                cell.addToProcessItemsRemove(item);
            }
            pending.add(item);
            removed++;
            if (pending.size() == REMOVE_PACKET_SIZE) {
                target.send(PacketType.RemoveInventoryItemFromContainer, container, pending);
                pending.clear();
            }
            if (removed == limit) {
                break;
            }
        }
        if (!pending.isEmpty()) {
            target.send(PacketType.RemoveInventoryItemFromContainer, container, pending);
        }
        if (removed > 0) {
            target.markChanged(container);
        }
        return removed;
    }

    /**
     * Counts items of a type in a player's inventory.
     *
     * @param player   target player
     * @param itemType item type
     * @return item count
     */
    public static int countItem(IsoPlayer player, String itemType) {
        return countItem(player == null ? null : player.getInventory(), itemType);
    }

    /**
     * Counts items of a type in a container.
     *
     * @param container target container
     * @param itemType  item type
     * @return item count
     */
    public static int countItem(ItemContainer container, String itemType) {
        return container == null || itemType == null || itemType.isBlank()
                ? 0
                : container.getItemCount(itemType.strip());
    }

    /**
     * Checks whether a player has at least the given number of items.
     *
     * @param player   target player
     * @param itemType item type
     * @param count    required amount
     * @return {@code true} if the player has enough items
     */
    public static boolean hasItem(IsoPlayer player, String itemType, int count) {
        return count > 0 && countItem(player, itemType) >= count;
    }

    /**
     * Finds the first item of a type in a player's inventory.
     *
     * @param player   target player
     * @param itemType item type
     * @return matching item, or {@code null}
     */
    public static InventoryItem getItem(IsoPlayer player, String itemType) {
        ItemContainer inventory = player == null ? null : player.getInventory();
        return inventory == null || itemType == null || itemType.isBlank()
                ? null
                : inventory.getItemFromType(itemType.strip());
    }

    private static void removeEquipment(IsoGameCharacter character, InventoryItem item) {
        if (character == null) {
            return;
        }
        if (character.isEquippedClothing(item)) {
            // Removing an item must not first drop it into the world when the inventory is full.
            character.removeWornItem(item, false);
        }
        String location = character.getAttachedItems().getLocation(item);
        if (location != null) {
            character.setAttachedItem(location, null);
            if (GameServer.server) {
                INetworkPacket.sendToRelative(PacketType.GameCharacterAttachedItem, character.getX(),
                        character.getY(), character, location, null);
            }
        }
    }
}
