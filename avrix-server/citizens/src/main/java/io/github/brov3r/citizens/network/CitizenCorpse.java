package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.npc.Citizen;
import java.util.Objects;
import zombie.characters.SurvivorDesc;
import zombie.characters.WornItems.WornItem;
import zombie.characters.WornItems.WornItems;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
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
 * <p>Spawn must be called once on the game thread after the citizen store has committed the
 * removal and the live player view is gone. Errors are propagated without retrying.</p>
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
        Objects.requireNonNull(citizen, "citizen");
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
