package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.npc.Citizen;
import java.util.Objects;
import zombie.characters.SurvivorDesc;
import zombie.characters.WornItems.WornItem;
import zombie.characters.WornItems.WornItems;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.randomizedWorld.randomizedBuilding.RandomizedBuildingBase;

/**
 * Creates persistent vanilla human corpses for citizens removed from the world.
 *
 * <p>Spawn is called once on the game thread after the live player view is gone and any
 * persisted removal has committed. Errors are propagated without retrying.</p>
 */
public final class CitizenCorpse {
    private static final String BODY_LOCATION_GROUP = "Human";

    /**
     * Prevents instantiation of the static corpse spawner.
     */
    private CitizenCorpse() {
    }

    /**
     * Spawns one vanilla human corpse on the loaded square of the given citizen.
     *
     * @param citizen citizen profile whose position, appearance, and items are preserved
     * @throws NullPointerException if citizen is null
     * @throws IllegalStateException if the citizen square or world cell is not loaded
     * @throws IllegalArgumentException if a clothing, hand, or loot item is invalid
     */
    public static void spawn(Citizen citizen) {
        spawn(citizen, 0);
    }

    /**
     * Publishes a corpse with a durability cap applied to its newly created weapons.
     *
     * @param citizen deceased citizen with the items to drop
     * @param weaponPercent maximum condition as a percentage, or zero to keep original condition
     * @throws NullPointerException if citizen is null
     * @throws IllegalStateException if the square or world cell is not loaded
     * @throws IllegalArgumentException if the percentage is outside 0..100 or an item is invalid
     */
    public static void spawn(Citizen citizen, int weaponPercent) {
        Objects.requireNonNull(citizen, "citizen");
        if (weaponPercent < 0 || weaponPercent > 100) {
            throw new IllegalArgumentException("Invalid weapon condition percentage: " + weaponPercent);
        }
        IsoGridSquare square = loadedSquare(citizen);
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            throw new IllegalStateException("World is not available for citizen corpse: " + citizen.id());
        }
        IsoCell cell = world.getCell();
        if (cell == null) {
            throw new IllegalStateException("World cell is not available for citizen corpse: " + citizen.id());
        }
        PlayerView.PreparedItems items = PlayerView.prepareItems(citizen, true);
        wearWeapon(items.hand(), weaponPercent);
        for (InventoryItem item : items.loot()) {
            wearWeapon(item, weaponPercent);
        }
        SurvivorDesc descriptor = PlayerView.createDescriptor(citizen);
        RandomizedBuildingBase.HumanCorpse source =
                new RandomizedBuildingBase.HumanCorpse(cell, square.x, square.y, square.z);
        source.setDescriptor(descriptor);
        source.setFemale(citizen.female());
        source.getHumanVisual().copyFrom(descriptor.getHumanVisual());
        source.setPosition(citizen.x(), citizen.y(), citizen.z());
        source.setCurrent(square);
        double angle = citizen.angle();
        source.setForwardDirection((float) Math.cos(angle), (float) Math.sin(angle));
        source.initWornItems(BODY_LOCATION_GROUP);
        source.initAttachedItems(BODY_LOCATION_GROUP);
        source.initSpritePartsEmpty();
        applyItems(source, items);
        IsoDeadBody body = new IsoDeadBody(source, true, false);
        body.setCharacterOnlineID((short) -1);
        square.addCorpse(body, true);
        GameServer.sendCorpse(body);
    }

    private static void wearWeapon(InventoryItem item, int percent) {
        if (item instanceof HandWeapon weapon && percent > 0) {
            int current = weapon.getCondition();
            int capped = cappedCondition(current, weapon.getConditionMax(), percent);
            if (capped < current) {
                weapon.setCondition(capped, false);
            }
        }
    }

    static int cappedCondition(int current, int maximum, int percent) {
        if (current <= 0 || maximum <= 0 || percent == 0) {
            return current;
        }
        return Math.min(current, Math.max(1, (int) ((long) maximum * percent / 100)));
    }

    private static IsoGridSquare loadedSquare(Citizen citizen) {
        ServerMap map = ServerMap.instance;
        IsoGridSquare square = null;
        if (map != null) {
            int floorX = (int) Math.floor((double) citizen.x());
            int floorY = (int) Math.floor((double) citizen.y());
            square = map.getGridSquare(floorX, floorY, citizen.z());
        }
        if (square == null) {
            throw new IllegalStateException("Citizen corpse square is not loaded: " + citizen.id());
        }
        return square;
    }

    private static void applyItems(RandomizedBuildingBase.HumanCorpse source,
                                   PlayerView.PreparedItems items) {
        ItemContainer inventory = source.getInventory();
        inventory.clear();
        inventory.setExplored(true);
        WornItems wornItems = source.getWornItems();
        for (WornItem wornItem : items.clothing()) {
            wornItems.setItem(wornItem.getLocation(), wornItem.getItem());
            addOnce(inventory, wornItem.getItem());
        }
        addOnce(inventory, items.hand());
        for (InventoryItem lootItem : items.loot()) {
            addOnce(inventory, lootItem);
        }
    }

    private static void addOnce(ItemContainer inventory, InventoryItem item) {
        if (item != null && !inventory.getItems().contains(item)) {
            inventory.AddItem(item);
        }
    }
}
