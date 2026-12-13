package io.github.brov3r.survivex.vehicle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.iso.IsoGridSquare;
import zombie.network.GameServer;
import zombie.scripting.objects.ItemTag;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehiclesDB2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Plans and performs the transfer of vehicle cargo to nearby ground squares.
 * <p>
 * Installed vehicle parts are not cargo. Every item is moved as the same object instance, so item
 * state and the contents of bags are preserved.
 */
final class VehicleCargo {

    private static final Logger LOGGER = LoggerFactory.getLogger(VehicleCargo.class);
    private static final int OFFSET_GRID = 3;
    private static final float OFFSET_STEP = 0.3f;
    private static final float OFFSET_START = 0.15f;

    private final BaseVehicle vehicle;
    private final List<Cargo> cargo;
    private final List<IsoGridSquare> squares;

    /**
     * Prepares a cargo transfer without changing the vehicle.
     * <p>
     * The key held in the ignition is cargo as well. When the key is on the door, its private
     * reference cannot be moved safely, so the plan is refused. An empty vehicle produces a ready
     * plan with empty lists and still has to pass the emptiness check during the drop.
     *
     * @param vehicle vehicle whose cargo is planned, may be {@code null}
     * @return prepared transfer, or {@code null} when the vehicle must be kept
     */
    static VehicleCargo prepare(BaseVehicle vehicle) {
        if (vehicle == null) {
            LOGGER.error("Cannot prepare vehicle cargo: vehicle is null");
            return null;
        }
        if (vehicle.isKeyIsOnDoor()) {
            LOGGER.warn("Cannot prepare vehicle cargo: the vehicle key is on the door");
            return null;
        }
        try {
            List<ItemContainer> containers = containers(vehicle);
            if (!hasItems(containers)) {
                return new VehicleCargo(vehicle, List.of(), List.of());
            }
            List<Cargo> cargo = snapshot(containers);
            if (cargo == null) {
                return null;
            }
            List<IsoGridSquare> squares = VehicleLanding.nearby(vehicle);
            if (squares.isEmpty()) {
                LOGGER.warn("Cannot prepare vehicle cargo: no landing squares near the vehicle");
                return null;
            }
            return new VehicleCargo(vehicle, cargo, squares);
        } catch (RuntimeException exception) {
            LOGGER.error("Cannot prepare vehicle cargo for the transfer", exception);
            return null;
        }
    }

    /**
     * Creates a prepared transfer plan.
     *
     * @param vehicle vehicle whose cargo is transferred
     * @param cargo   planned top-level items
     * @param squares ordered landing squares
     */
    private VehicleCargo(BaseVehicle vehicle, List<Cargo> cargo, List<IsoGridSquare> squares) {
        this.vehicle = vehicle;
        this.cargo = cargo;
        this.squares = squares;
    }

    /**
     * Drops the prepared cargo to the prepared landing squares.
     *
     * @return number of dropped top-level items, {@code 0} when the vehicle is empty, or {@code -1}
     *         when the transfer failed and the vehicle must be kept
     */
    int drop() {
        if (vehicle.isKeyIsOnDoor()) {
            LOGGER.warn("Cannot drop vehicle cargo: the vehicle key is on the door");
            return -1;
        }
        boolean attempted = false;
        int dropped = 0;
        try {
            for (Cargo entry : cargo) {
                InventoryItem item = entry.item();
                ItemContainer source = entry.container();
                boolean placed = false;
                boolean removed = false;
                boolean syncStarted = false;
                IsoGridSquare square = null;
                List<?> placement = null;
                int placementSize = 0;
                try {
                    if (item.getContainer() != source || item.getWorldItem() != null) {
                        LOGGER.error("Cannot drop cargo item {}: it changed before the transfer", item);
                        return fail(dropped);
                    }
                    boolean transforms = changesForm(item);
                    removed = true;
                    attempted = true;
                    source.Remove(item);
                    if (item.getContainer() != null) {
                        LOGGER.error("Cannot drop cargo item {}: it was not removed", item);
                        return fail(dropped);
                    }

                    square = squares.get(dropped % squares.size());
                    placement = placementObjects(square, item);
                    placementSize = placement.size();
                    int position = dropped % (OFFSET_GRID * OFFSET_GRID);
                    float offsetX = OFFSET_START + (position % OFFSET_GRID) * OFFSET_STEP;
                    float offsetY = OFFSET_START + (position / OFFSET_GRID) * OFFSET_STEP;
                    InventoryItem result = square.AddWorldInventoryItem(item, offsetX, offsetY, 0.0f, true);
                    placed = result == item && (transforms || item.getWorldItem() != null);
                    if (!placed) {
                        placed = reachedGround(square, placement, placementSize, item);
                    }
                    if (!placed) {
                        LOGGER.error("Cannot drop cargo item {}: it did not reach the ground", item);
                        if (item.getWorldItem() == null) {
                            restore(source, item);
                        }
                        return fail(dropped);
                    }

                    dropped++;
                    syncStarted = true;
                    sync(source, item);
                } catch (RuntimeException exception) {
                    LOGGER.error("Cannot drop cargo item {} from the vehicle", item, exception);
                    if (!placed) {
                        placed = reachedGround(square, placement, placementSize, item);
                        if (placed) {
                            dropped++;
                        } else if (removed) {
                            restore(source, item);
                        }
                    }
                    if (placed && !syncStarted) {
                        safeSync(source, item);
                    }
                    return fail(dropped);
                }
            }

            if (hasItems(containers(vehicle))) {
                LOGGER.error("Cannot finish dropping vehicle cargo: the vehicle still contains items");
                return fail(dropped);
            }
            return dropped;
        } catch (RuntimeException exception) {
            LOGGER.error("Cannot finish dropping vehicle cargo", exception);
            return fail(dropped);
        } finally {
            if (attempted) {
                vehicle.flagForHotSave();
            }
        }
    }

    /**
     * Builds the unique list of cargo containers of the vehicle.
     *
     * @param vehicle vehicle to inspect
     * @return unique part, object and ignition containers in discovery order
     */
    private static List<ItemContainer> containers(BaseVehicle vehicle) {
        Set<ItemContainer> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ItemContainer> result = new ArrayList<>();
        for (int i = 0; i < vehicle.getPartCount(); i++) {
            VehiclePart part = vehicle.getPartByIndex(i);
            if (part != null) {
                addContainer(seen, result, part.getItemContainer());
            }
        }
        for (int i = 0; i < vehicle.getContainerCount(); i++) {
            addContainer(seen, result, vehicle.getContainerByIndex(i));
        }
        addContainer(seen, result, vehicle.ignitionSwitch);
        return result;
    }

    /**
     * Adds a container once, keyed by object identity.
     *
     * @param seen      containers already collected
     * @param result    collected containers in discovery order
     * @param container candidate container, may be {@code null}
     */
    private static void addContainer(Set<ItemContainer> seen, List<ItemContainer> result,
                                     ItemContainer container) {
        if (container != null && seen.add(container)) {
            result.add(container);
        }
    }

    /**
     * Collects the top-level cargo items of every container.
     *
     * @param containers containers to inspect
     * @return cargo entries, or {@code null} when a damaged reference was found
     */
    private static List<Cargo> snapshot(List<ItemContainer> containers) {
        Set<InventoryItem> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Cargo> result = new ArrayList<>();
        for (ItemContainer container : containers) {
            for (InventoryItem item : container.getItems()) {
                if (item == null || item.getContainer() != container
                        || item.getWorldItem() != null || !seen.add(item)) {
                    LOGGER.error("Cannot drop vehicle cargo: damaged item reference in container {}", container);
                    return null;
                }
                result.add(new Cargo(container, item));
            }
        }
        return result;
    }

    /**
     * Checks whether a vehicle container still holds at least one item.
     *
     * @param containers containers to inspect
     * @return {@code true} when any container is not empty
     */
    private static boolean hasItems(List<ItemContainer> containers) {
        for (ItemContainer container : containers) {
            if (!container.getItems().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the square list that receives the item.
     *
     * @param square target square
     * @param item   item being placed
     * @return corpse, animal or ordinary object list of the square
     */
    private static List<?> placementObjects(IsoGridSquare square, InventoryItem item) {
        if (item.isHumanCorpse() || item.isAnimalCorpse()) {
            return square.getStaticMovingObjects();
        }
        if (item instanceof AnimalInventoryItem) {
            return square.getMovingObjects();
        }
        return square.getObjects();
    }

    /**
     * Checks whether an item is already present on the target square.
     * <p>
     * A world item reference that is not present in either square list is a phantom created before
     * the object was registered and is cleared before the item is restored.
     *
     * @param square        target square, may be {@code null}
     * @param placement     relevant square list, may be {@code null}
     * @param placementSize size of that list before the placement call
     * @param item          item whose placement is checked
     * @return {@code true} when the item was actually placed
     */
    private static boolean reachedGround(IsoGridSquare square, List<?> placement, int placementSize,
                                         InventoryItem item) {
        if (item.getWorldItem() != null) {
            if (square != null && (square.getWorldObjects().contains(item.getWorldItem())
                    || square.getObjects().contains(item.getWorldItem()))) {
                return true;
            }
            item.setWorldItem(null);
        }
        return placement != null && placement.size() > placementSize;
    }

    /**
     * Checks whether the ground placement converts the item into another world object.
     * <p>
     * Generators, corpses and animals are consumed by the placement and have no world item
     * afterwards, although they were placed successfully.
     *
     * @param item placed item
     * @return {@code true} when the item changes form instead of creating a world item
     */
    private static boolean changesForm(InventoryItem item) {
        if (item.isHumanCorpse() || item.isAnimalCorpse() || item instanceof AnimalInventoryItem) {
            return true;
        }
        return item.getFullType().contains(".Generator")
                || (item.hasTag(ItemTag.GENERATOR) && item.getWorldObjectSprite() != null);
    }

    /**
     * Notifies nearby clients that the item left the vehicle container.
     *
     * @param source container that lost the item
     * @param item   item that was placed on the ground
     */
    private static void sync(ItemContainer source, InventoryItem item) {
        if (GameServer.server) {
            GameServer.sendRemoveItemFromContainer(source, item);
        }
    }

    /**
     * Synchronizes a placed item without repeating a failed synchronization.
     *
     * @param source container that lost the item
     * @param item   item that was placed on the ground
     */
    private static void safeSync(ItemContainer source, InventoryItem item) {
        try {
            sync(source, item);
        } catch (RuntimeException exception) {
            LOGGER.error("Cannot synchronize the removal of cargo item {}", item, exception);
        }
    }

    /**
     * Puts an item back into its original container after a failed placement.
     *
     * @param source original container
     * @param item   item that did not reach the ground
     */
    private static void restore(ItemContainer source, InventoryItem item) {
        if (item.getContainer() != null || source.contains(item)) {
            return;
        }
        try {
            InventoryItem restored = source.addItem(item);
            if (restored != item || !source.contains(item)) {
                LOGGER.error("Cannot restore cargo item {} into its source container", item);
            }
        } catch (RuntimeException exception) {
            LOGGER.error("Cannot restore cargo item {} into its source container", item, exception);
        }
    }

    /**
     * Reports a failed transfer and persists a partial unload.
     *
     * @param dropped number of items already placed on the ground
     * @return always {@code -1}
     */
    private int fail(int dropped) {
        if (dropped > 0) {
            vehicle.updateFlags = (short) (vehicle.updateFlags | BaseVehicle.UpdateFlags.UpdateCarProperties);
            try {
                VehiclesDB2.instance.updateVehicle(vehicle);
            } catch (RuntimeException exception) {
                LOGGER.error("Cannot update the vehicle database after a partial cargo drop", exception);
            }
        }
        return -1;
    }

    /**
     * Cargo item together with the container it was taken from.
     *
     * @param container original source container
     * @param item      top-level item to move
     */
    private record Cargo(ItemContainer container, InventoryItem item) {
    }
}
