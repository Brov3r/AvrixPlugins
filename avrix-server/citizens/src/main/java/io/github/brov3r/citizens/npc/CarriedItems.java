package io.github.brov3r.citizens.npc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoWorld;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Session-scoped inventory bags carried by citizens.
 * <p>
 * Each citizen owns at most one detached {@link ItemContainer}, independent of the transient
 * replicated player avatar and of world projection changes. Bags allow at most
 * {@link Citizen#MAX_LOOT} distinct item identifiers and enforce the container weight capacity.
 * Removing a citizen or clearing the registry detaches and discards all carried items without
 * requiring a loaded game world.
 */
final class CarriedItems {

    private static final Logger LOGGER = LoggerFactory.getLogger(CarriedItems.class);
    private static final String BAG_TYPE = "citizen";

    private final Map<UUID, ItemContainer> bags = new HashMap<>();

    /**
     * Creates an empty per-citizen carried item registry.
     */
    CarriedItems() {
    }

    /**
     * Creates a new detached container for one citizen without registering it.
     *
     * @return detached container with the vanilla default capacity
     */
    static ItemContainer newBag() {
        return new ItemContainer(BAG_TYPE, null, null);
    }

    /**
     * Checks whether a container can accept one more carried item.
     * <p>
     * The check rejects a missing container or item, a full item-count bound, duplicate item
     * identifiers, non-finite or negative weights, and weights exceeding the container capacity.
     * It also requires vanilla {@link ItemContainer#hasRoomFor} approval.
     *
     * @param bag  detached citizen container
     * @param item original item that would be moved into the bag
     * @return true when both the policy bounds and vanilla room check allow the item
     */
    static boolean canStore(ItemContainer bag, InventoryItem item) {
        if (bag == null || item == null) {
            return false;
        }
        if (!fits(bag.getItemCount(), bag.containsID(item.getID()),
                bag.getCapacityWeight(), item.getUnequippedWeight(),
                bag.getEffectiveCapacity(null))) {
            return false;
        }
        return bag.hasRoomFor(null, item);
    }

    /**
     * Pure policy check for carried item count, duplicate identifiers and weight capacity.
     *
     * @param itemCount    current number of carried items
     * @param duplicateId  whether the bag already contains the item identifier
     * @param currentWeight current weight already carried
     * @param itemWeight   weight of the item to add
     * @param capacity     positive weight capacity of the bag
     * @return true when item count is below {@link Citizen#MAX_LOOT}, the identifier is unique,
     *         all weights are finite and nonnegative, and capacity is not exceeded
     */
    static boolean fits(int itemCount, boolean duplicateId, float currentWeight,
                        float itemWeight, float capacity) {
        if (itemCount < 0 || itemCount >= Citizen.MAX_LOOT || duplicateId) {
            return false;
        }
        if (!Float.isFinite(currentWeight) || !Float.isFinite(itemWeight)
                || !Float.isFinite(capacity)) {
            return false;
        }
        if (currentWeight < 0f || itemWeight < 0f || capacity <= 0f) {
            return false;
        }
        float correctedCurrent = ItemContainer.floatingPointCorrection(currentWeight);
        return correctedCurrent + itemWeight <= capacity;
    }

    /**
     * Returns the registered bag for a citizen without creating one.
     *
     * @param id citizen identifier, may be null
     * @return existing detached bag, or null when absent or id is null
     */
    synchronized ItemContainer container(UUID id) {
        return id == null ? null : bags.get(id);
    }

    /**
     * Registers a bag for a citizen, replacing any previous registration.
     *
     * @param id  citizen identifier, ignored when null
     * @param bag detached bag to register, ignored when null
     */
    synchronized void put(UUID id, ItemContainer bag) {
        if (id != null && bag != null) {
            bags.put(id, bag);
        }
    }

    /**
     * Returns an immutable snapshot of carried item identifiers for a citizen.
     *
     * @param id citizen identifier, may be null
     * @return immutable list of carried item identifiers, or an empty list when absent
     */
    synchronized List<Integer> inventory(UUID id) {
        ItemContainer bag = container(id);
        if (bag == null || bag.getItems() == null || bag.getItems().isEmpty()) {
            return List.of();
        }
        List<Integer> ids = new ArrayList<>(bag.getItems().size());
        for (InventoryItem item : bag.getItems()) {
            if (item != null) {
                ids.add(item.getID());
            }
        }
        return List.copyOf(ids);
    }

    /**
     * Removes and safely discards the bag of a citizen.
     *
     * @param id citizen identifier, may be null
     */
    synchronized void remove(UUID id) {
        if (id == null) {
            return;
        }
        discard(bags.remove(id));
    }

    /**
     * Removes and safely discards every carried bag.
     */
    synchronized void clear() {
        List<ItemContainer> values = new ArrayList<>(bags.values());
        bags.clear();
        for (ItemContainer bag : values) {
            discard(bag);
        }
    }

    private static void discard(ItemContainer bag) {
        if (bag == null) {
            return;
        }
        List<InventoryItem> items = bag.getItems() == null
                ? List.of() : new ArrayList<>(bag.getItems());
        for (InventoryItem item : items) {
            if (item == null) {
                continue;
            }
            try {
                if (item.getContainer() == bag) {
                    bag.Remove(item);
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to detach discarded citizen item {}", item.getID(), e);
            }
            if (item.getContainer() == bag) {
                item.setContainer(null);
            }
            removeFromProcess(item);
        }
        try {
            bag.clear();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear discarded citizen inventory", e);
        }
    }

    private static void removeFromProcess(InventoryItem item) {
        try {
            if (IsoWorld.instance != null && IsoWorld.instance.currentCell != null) {
                item.removeFromProcessItems();
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to unregister discarded citizen item {}", item.getID(), e);
        }
    }
}
