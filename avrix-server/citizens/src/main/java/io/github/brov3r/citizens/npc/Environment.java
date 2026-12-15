package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.SafehouseUtils;
import io.github.brov3r.citizens.api.ActivityTarget;
import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.movement.WorldInteraction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Food;
import zombie.inventory.types.HandWeapon;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.network.fields.ContainerID;
import zombie.scripting.objects.ItemType;
import zombie.vehicles.BaseVehicle;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Applies opt-in real world effects for citizen activities.
 * <p>
 * Door activities delegate to {@link WorldInteraction#door}; drink and wash delegate to
 * {@link WaterActions}. Container looting and world-container eating accept only static,
 * already explored, unlocked object containers on a loaded, same-floor, reachable, non-safehouse
 * tile and only item types in the narrow {@code activities.lootTypes} allow-list. Carried loot
 * lives in one detached per-citizen container for the service lifetime and is discarded on
 * citizen removal or service close; eating carried food is accepted on the citizen's own tile.
 * All validation happens before mutation, and post-commit notification failures are logged
 * without retrying the committed change.
 */
final class Environment {

    private static final Logger LOGGER = LoggerFactory.getLogger(Environment.class);
    private static final int UNSPECIFIED = -1;
    private static final Pattern FULL_TYPE_PATTERN = Pattern.compile("[^\\s.:]+\\.[^\\s.:]+");
    private static final Set<String> DEFAULT_LOOT_TYPES = Collections.unmodifiableSet(
            new LinkedHashSet<>(List.of("Base.Apple", "Base.Banana", "Base.Bandage",
                    "Base.Soap2")));

    private final Set<String> lootTypes;
    private final CarriedItems carried = new CarriedItems();

    /**
     * Parses activity environment settings from the given configuration root.
     * <p>
     * A null root or a root without {@code activities.lootTypes} uses the default allow-list
     * {@code Base.Apple}, {@code Base.Banana}, {@code Base.Bandage}, {@code Base.Soap2}.
     * Construction performs no game-world access, so legacy callers may pass null.
     *
     * @param root configuration root containing an optional {@code activities} section, may be null
     * @throws IllegalArgumentException if the activities section or loot type list is malformed
     */
    Environment(ConfigurationNode root) {
        this.lootTypes = loadLootTypes(root);
    }

    /**
     * Applies the real world effect of the requested activity when supported and valid.
     * <p>
     * Gesture, sitting and cosmetic activities have no world effect and succeed once the actor and
     * citizen are present. Container, water and door activities require an explicit target and
     * validate loaded squares, reachability, safehouse rejection and exact object identity before
     * any mutation.
     *
     * @param npc      citizen performing the activity
     * @param actor    live replicated actor attached to the world
     * @param activity requested activity
     * @param target   explicit activity target
     * @return true when the world effect was applied or no world effect is required, false when
     *         the request is invalid or refused
     */
    synchronized boolean perform(Citizen npc, IsoPlayer actor, CitizenActivity activity,
                                 ActivityTarget target) {
        if (npc == null || actor == null || activity == null) {
            return false;
        }
        return switch (activity) {
            case OPEN_DOOR -> door(npc, actor, target, true);
            case CLOSE_DOOR -> door(npc, actor, target, false);
            case DRINK, WASH -> water(npc, actor, activity, target);
            case LOOT -> loot(npc, target);
            case EAT -> eat(npc, actor, target);
            case WAVE, WAVE_BYE, NOD, CLAP, THANK, THUMBS_UP, SIT, BANDAGE, STOP_GESTURE, SHOUT -> true;
            default -> false;
        };
    }

    /**
     * Returns an immutable snapshot of item identifiers currently carried by a citizen.
     *
     * @param id citizen identifier, may be null
     * @return immutable list of carried item identifiers, or an empty list when absent
     */
    synchronized List<Integer> inventory(UUID id) {
        return carried.inventory(id);
    }

    /**
     * Discards and forgets the carried inventory of a citizen.
     *
     * @param id citizen identifier, may be null
     */
    synchronized void remove(UUID id) {
        carried.remove(id);
    }

    /**
     * Discards and forgets every carried inventory.
     */
    synchronized void clear() {
        carried.clear();
    }

    /**
     * Returns the immutable configured allow-list of lootable full item types.
     *
     * @return immutable insertion-ordered set of allowed full item type names
     */
    Set<String> lootTypes() {
        return lootTypes;
    }

    /**
     * Checks whether an item full type is in the configured allow-list.
     *
     * @param fullType item full type such as {@code Base.Apple}, may be null
     * @return true when the non-null type is explicitly allowed
     */
    boolean allowsLootType(String fullType) {
        return fullType != null && lootTypes.contains(fullType);
    }

    /**
     * Checks whether a target refers to the citizen's own tile with unspecified object and
     * container indexes.
     *
     * @param npc    citizen whose tile is compared
     * @param target target to inspect, may be null
     * @return true when both indexes are {@code -1} and the coordinates match the citizen tile
     */
    static boolean ownTile(Citizen npc, ActivityTarget target) {
        if (npc == null || target == null) {
            return false;
        }
        return target.objectIndex() == UNSPECIFIED
                && target.containerIndex() == UNSPECIFIED
                && target.x() == (int) Math.floor(npc.x())
                && target.y() == (int) Math.floor(npc.y())
                && target.z() == npc.z();
    }

    /**
     * Selects the single value matching a predicate.
     *
     * @param values    candidate values, may be null
     * @param predicate matching predicate, may be null
     * @param <T>       value type
     * @return the only matching value, or null when none or more than one value matches
     */
    static <T> T selectUnique(List<T> values, Predicate<T> predicate) {
        if (values == null || predicate == null) {
            return null;
        }
        T match = null;
        boolean found = false;
        for (T value : values) {
            if (!predicate.test(value)) {
                continue;
            }
            if (found) {
                return null;
            }
            match = value;
            found = true;
        }
        return found ? match : null;
    }

    private boolean door(Citizen npc, IsoPlayer actor, ActivityTarget target, boolean open) {
        if (target == null) {
            return false;
        }
        IsoGridSquare targetSquare = loadedSquare(target.x(), target.y(), target.z());
        if (targetSquare == null || inSafehouse(targetSquare)) {
            return false;
        }
        IsoGridSquare actorSquare = actor.getCurrentSquare();
        if (actorSquare != null && inSafehouse(actorSquare)) {
            return false;
        }
        return WorldInteraction.door(npc, actor, target.x(), target.y(), target.z(), open);
    }

    private boolean water(Citizen npc, IsoPlayer actor, CitizenActivity activity,
                          ActivityTarget target) {
        IsoObject object = resolveReachableObject(npc, target);
        if (object == null) {
            return false;
        }
        return WaterActions.perform(npc, actor, activity, target, object);
    }

    private boolean loot(Citizen npc, ActivityTarget target) {
        if (target == null || target.objectIndex() < 0 || target.containerIndex() < 0
                || target.itemId() == UNSPECIFIED) {
            return false;
        }
        WorldContainer world = resolveWorldContainer(npc, target);
        if (world == null) {
            return false;
        }
        ItemContainer source = world.container();
        InventoryItem item = selectUnique(source.getItems(),
                candidate -> candidate != null && candidate.getID() == target.itemId());
        if (item == null || item.getContainer() != source || !lootItemAllowed(item)) {
            return false;
        }
        ItemContainer bag = carried.container(npc.id());
        boolean created = bag == null;
        if (created) {
            bag = CarriedItems.newBag();
        }
        if (!CarriedItems.canStore(bag, item)) {
            return false;
        }
        ItemContainer targetBag = bag;
        InventoryItem added;
        try {
            added = targetBag.AddItem(item);
        } catch (RuntimeException e) {
            if (item.getContainer() == targetBag
                    && containsIdentity(targetBag.getItems(), item)) {
                if (created) {
                    carried.put(npc.id(), targetBag);
                }
                LOGGER.warn("Citizen {} looted item {} with a post-commit transfer error",
                        npc.name(), target.itemId(), e);
                afterWorldLoot(world, source, item);
                return true;
            }
            LOGGER.warn("Citizen {} failed to loot item {}", npc.name(), target.itemId(), e);
            return false;
        }
        if (added != item || item.getContainer() != targetBag
                || !containsIdentity(targetBag.getItems(), item)
                || containsIdentity(source.getItems(), item)) {
            LOGGER.warn("Citizen {} loot transfer of item {} was not committed",
                    npc.name(), target.itemId());
            return false;
        }
        if (created) {
            carried.put(npc.id(), targetBag);
        }
        afterWorldLoot(world, source, item);
        return true;
    }

    private boolean eat(Citizen npc, IsoPlayer actor, ActivityTarget target) {
        if (target == null || target.itemId() == UNSPECIFIED) {
            return false;
        }
        if (ownTile(npc, target)) {
            ItemContainer bag = carried.container(npc.id());
            if (bag == null) {
                return false;
            }
            InventoryItem item = selectUnique(bag.getItems(),
                    candidate -> candidate != null && candidate.getID() == target.itemId());
            if (item == null || item.getContainer() != bag || !eatFoodAllowed(item)) {
                return false;
            }
            return consume(npc, actor, item, bag, null);
        }
        if (target.objectIndex() < 0 || target.containerIndex() < 0) {
            return false;
        }
        WorldContainer world = resolveWorldContainer(npc, target);
        if (world == null) {
            return false;
        }
        ItemContainer source = world.container();
        InventoryItem item = selectUnique(source.getItems(),
                candidate -> candidate != null && candidate.getID() == target.itemId());
        if (item == null || item.getContainer() != source || !eatFoodAllowed(item)) {
            return false;
        }
        return consume(npc, actor, item, source, world.square());
    }

    private boolean consume(Citizen npc, IsoPlayer actor, InventoryItem item,
                            ItemContainer source, IsoGridSquare worldSquare) {
        boolean eaten;
        try {
            eaten = actor.Eat(item);
        } catch (RuntimeException e) {
            if (!containsIdentity(source.getItems(), item)) {
                LOGGER.warn("Citizen {} consumed item {} but post-commit eating failed",
                        npc.name(), item.getID(), e);
                if (worldSquare != null) {
                    hotSave(worldSquare);
                }
                return true;
            }
            LOGGER.warn("Citizen {} failed to eat item {}", npc.name(), item.getID(), e);
            return false;
        }
        if (!eaten) {
            return false;
        }
        if (containsIdentity(source.getItems(), item)) {
            LOGGER.warn("Citizen {} eating item {} did not consume it",
                    npc.name(), item.getID());
            return false;
        }
        if (worldSquare != null) {
            hotSave(worldSquare);
        }
        return true;
    }

    private boolean lootItemAllowed(InventoryItem item) {
        if (item == null) {
            return false;
        }
        if (item instanceof InventoryContainer || item instanceof HandWeapon) {
            return false;
        }
        if (item.isItemType(ItemType.CONTAINER) || item.isItemType(ItemType.WEAPON)
                || item.isItemType(ItemType.WEAPON_PART)) {
            return false;
        }
        if (item.isHumanCorpse() || item.isAnimalCorpse()) {
            return false;
        }
        if (item.isEquipped() || item.getEquipParent() != null) {
            return false;
        }
        return allowsLootType(item.getFullType());
    }

    private boolean eatFoodAllowed(InventoryItem item) {
        if (!(item instanceof Food food) || !lootItemAllowed(item)) {
            return false;
        }
        if (food.getScriptItem() == null || food.getScriptItem().cantEat) {
            return false;
        }
        return food.isDisappearOnUse() && food.getCurrentUses() == 1
                && food.getReplaceOnUse() == null;
    }

    private static WorldContainer resolveWorldContainer(Citizen npc, ActivityTarget target) {
        if (npc == null || target == null) {
            return null;
        }
        if (!WorldInteraction.reachable(npc, target.x(), target.y(), target.z())) {
            return null;
        }
        IsoGridSquare square = loadedSquare(target.x(), target.y(), target.z());
        if (square == null || inSafehouse(square)) {
            return null;
        }
        IsoObject object = resolveObject(square, target.objectIndex());
        if (object == null) {
            return null;
        }
        ItemContainer source = resolveContainer(object, target.containerIndex());
        if (source == null || !validWorldContainer(square, object, source)) {
            return null;
        }
        if (!addressable(source, object)) {
            return null;
        }
        return new WorldContainer(square, object, source);
    }

    private static IsoObject resolveReachableObject(Citizen npc, ActivityTarget target) {
        if (npc == null || target == null) {
            return null;
        }
        if (!WorldInteraction.reachable(npc, target.x(), target.y(), target.z())) {
            return null;
        }
        IsoGridSquare square = loadedSquare(target.x(), target.y(), target.z());
        if (square == null || inSafehouse(square)) {
            return null;
        }
        return resolveObject(square, target.objectIndex());
    }

    private static IsoGridSquare loadedSquare(int x, int y, int z) {
        IsoGridSquare square = null;
        ServerMap map = ServerMap.instance;
        if (map != null) {
            square = map.getGridSquare(x, y, z);
        }
        if (square == null) {
            IsoWorld world = IsoWorld.instance;
            if (world != null && world.currentCell != null) {
                square = world.currentCell.getGridSquare(x, y, z);
            }
        }
        if (square == null || square.getX() != x || square.getY() != y || square.getZ() != z) {
            return null;
        }
        return square;
    }

    private static IsoObject resolveObject(IsoGridSquare square, int objectIndex) {
        if (square == null || objectIndex < 0) {
            return null;
        }
        List<IsoObject> objects = square.getObjects();
        if (objects == null || objectIndex >= objects.size()) {
            return null;
        }
        IsoObject object = objects.get(objectIndex);
        if (object == null || object.getSquare() != square
                || object.getObjectIndex() != objectIndex) {
            return null;
        }
        return object;
    }

    private static ItemContainer resolveContainer(IsoObject object, int containerIndex) {
        if (object == null || containerIndex < 0 || containerIndex >= object.getContainerCount()) {
            return null;
        }
        ItemContainer container = object.getContainerByIndex(containerIndex);
        if (container == null || container.getParent() != object) {
            return null;
        }
        if (object.getContainerIndex(container) != containerIndex) {
            return null;
        }
        return container;
    }

    private static boolean validWorldContainer(IsoGridSquare square, IsoObject object,
                                               ItemContainer source) {
        if (source.getParent() != object || source.getSquare() != square) {
            return false;
        }
        if (source.getCharacter() != null || source.getContainingItem() != null
                || source.getOutermostContainer() != source || source.getWorldItem() != null) {
            return false;
        }
        if (source.getVehiclePart() != null || source.getVehicle() != null
                || source.isVehiclePart() || source.isVehicleSeat()) {
            return false;
        }
        String type = source.getType();
        if (type == null || "floor".equalsIgnoreCase(type)) {
            return false;
        }
        if (!source.isExplored()) {
            return false;
        }
        if (object instanceof IsoDeadBody || object instanceof IsoWorldInventoryObject
                || object instanceof IsoGameCharacter || object instanceof BaseVehicle) {
            return false;
        }
        if (object instanceof IsoDoor door && (door.isLocked() || door.isLockedByKey())) {
            return false;
        }
        if (object instanceof IsoThumpable thumpable
                && (thumpable.isLocked() || thumpable.isLockedByKey()
                || thumpable.isLockedByPadlock() || thumpable.getLockedByCode() != 0)) {
            return false;
        }
        return true;
    }

    private static boolean addressable(ItemContainer source, IsoObject object) {
        try {
            ContainerID identity = new ContainerID();
            identity.set(source);
            identity.findObject();
            return identity.getContainer() == source && identity.getObject() == object;
        } catch (RuntimeException e) {
            LOGGER.debug("Rejected world container that cannot be resolved by network identity", e);
            return false;
        }
    }

    private static boolean inSafehouse(IsoGridSquare square) {
        if (square == null) {
            return false;
        }
        try {
            return SafehouseUtils.getAt(square) != null;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect safehouse state for target square", e);
            return true;
        }
    }

    private static void afterWorldLoot(WorldContainer world, ItemContainer source,
                                       InventoryItem item) {
        try {
            if (world.square() != null) {
                world.square().flagForHotSave();
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Loot of item {} committed but world hot save failed",
                    item.getID(), e);
        }
        try {
            if (GameServer.server) {
                GameServer.sendRemoveItemFromContainer(source, item);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Loot of item {} committed but removal sync failed",
                    item.getID(), e);
        }
    }

    private static void hotSave(IsoGridSquare square) {
        try {
            square.flagForHotSave();
        } catch (RuntimeException e) {
            LOGGER.warn("Eating activity committed but world hot save failed", e);
        }
    }

    private static boolean containsIdentity(List<InventoryItem> items, InventoryItem item) {
        if (items == null || item == null) {
            return false;
        }
        for (InventoryItem current : items) {
            if (current == item) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> loadLootTypes(ConfigurationNode root) {
        if (root == null) {
            return DEFAULT_LOOT_TYPES;
        }
        ConfigurationNode section;
        if (root.hasChild("activities")) {
            section = root.node("activities");
            if (section == null || section.virtual()) {
                return DEFAULT_LOOT_TYPES;
            }
        } else if (root.isMap() && root.hasChild("lootTypes")) {
            section = root;
        } else {
            return DEFAULT_LOOT_TYPES;
        }
        Map<String, ConfigurationNode> fields = Routines.mapping(section, "activities");
        if (!fields.containsKey("lootTypes")) {
            return DEFAULT_LOOT_TYPES;
        }
        ConfigurationNode list = fields.get("lootTypes");
        if (list == null || !list.isList()) {
            throw new IllegalArgumentException(
                    "activities.lootTypes must be a list of item type names");
        }
        Set<String> parsed = new LinkedHashSet<>();
        List<? extends ConfigurationNode> entries = list.childrenList();
        for (int index = 0; index < entries.size(); index++) {
            String path = "activities.lootTypes[" + index + "]";
            String value = Routines.requireString(entries.get(index), path);
            if (!FULL_TYPE_PATTERN.matcher(value).matches()) {
                throw new IllegalArgumentException(
                        path + " must be a full item type: " + value);
            }
            parsed.add(value);
        }
        return Collections.unmodifiableSet(parsed);
    }

    private record WorldContainer(IsoGridSquare square, IsoObject object,
                                  ItemContainer container) {
    }
}
