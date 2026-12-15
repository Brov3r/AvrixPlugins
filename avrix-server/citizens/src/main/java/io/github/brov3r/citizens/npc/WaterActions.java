package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.ActivityTarget;
import io.github.brov3r.citizens.api.CitizenActivity;
import zombie.Lua.LuaEventManager;
import zombie.characterTextures.BloodBodyPartType;
import zombie.characterTextures.BloodClothingType;
import zombie.characters.IsoPlayer;
import zombie.characters.WornItems.WornItems;
import zombie.entity.components.fluids.FluidContainer;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.Clothing;
import zombie.iso.IsoObject;

import java.util.ArrayList;

/**
 * Applies real water effects for opt-in citizen drink and wash activities.
 * <p>
 * The caller owns all lifecycle, reachability, safehouse, permission and object matching checks.
 * This helper only verifies its own inputs, rejects unavailable or non-water sources, consumes
 * water through vanilla fluid APIs and keeps the effects idempotent for repeated wash calls.
 * The helper is stateless and must be invoked at most once per committed drink activity; a wash
 * activity becomes a no-op after its worn garment has been cleaned.
 */
final class WaterActions {

    private static final float DRINK_AMOUNT = 0.1f;

    private static final float REQUIRED_WATER_BASE = 4f;
    private static final float REQUIRED_WATER_BLOOD_FACTOR = 3f;
    private static final float MAX_CLOTHING_WETNESS = 100f;
    private static final float NO_SOIL = 0f;

    /**
     * Prevents instantiation of this stateless helper.
     *
     * @throws UnsupportedOperationException always
     */
    private WaterActions() {
        throw new UnsupportedOperationException(
                "This is a static helper class and cannot be instantiated.");
    }

    /**
     * Performs the real water effect of the given activity when it is supported.
     * <p>
     * Only {@link CitizenActivity#DRINK} and {@link CitizenActivity#WASH} are handled; every
     * other activity or a null argument is refused without side effects. The caller must already
     * have validated the live actor, target object, reachability, safehouse and opt-in state.
     *
     * @param npc citizen performing the activity, used only as a validated non-null context
     * @param actor live actor receiving the drink effect or wearing the washed garment
     * @param activity requested activity
     * @param target explicit target; washing uses {@code itemId} as the zero-based worn index
     * @param object explicit water source object
     * @return true when the effect was applied, false when refused or when water was unavailable
     */
    static boolean perform(Citizen npc, IsoPlayer actor, CitizenActivity activity,
                           ActivityTarget target, IsoObject object) {
        if (npc == null || actor == null || activity == null || target == null || object == null) {
            return false;
        }
        if (activity == CitizenActivity.DRINK) {
            return drink(actor, object);
        }
        if (activity == CitizenActivity.WASH) {
            return wash(actor, target, object);
        }
        return false;
    }

    /**
     * Checks whether the activity has a real water implementation in this helper.
     *
     * @param activity activity to check, may be null
     * @return true only for {@link CitizenActivity#DRINK} and {@link CitizenActivity#WASH}
     */
    static boolean supports(CitizenActivity activity) {
        return activity == CitizenActivity.DRINK || activity == CitizenActivity.WASH;
    }

    /**
     * Checks whether a worn garment index is a valid zero-based index into the worn list.
     *
     * @param index zero-based worn garment index
     * @param wornCount current number of worn items
     * @return true when wornCount is positive and index is within {@code [0, wornCount)}
     */
    static boolean validWornIndex(int index, int wornCount) {
        return index >= 0 && wornCount > 0 && index < wornCount;
    }

    /**
     * Checks whether a garment with the supplied soil values needs washing.
     *
     * @param blood total blood amount over covered garment parts
     * @param dirt total dirt amount over covered garment parts
     * @param dirtiness overall garment dirtiness value
     * @return true when any soil value is positive
     */
    static boolean soiled(float blood, float dirt, float dirtiness) {
        return blood > NO_SOIL || dirt > NO_SOIL || dirtiness > NO_SOIL;
    }

    /**
     * Returns the fluid amount consumed by one small drink.
     *
     * @return small drink amount in fluid units
     */
    static float drinkAmount() {
        return DRINK_AMOUNT;
    }

    /**
     * Computes the vanilla water cost of washing a garment with the supplied soil totals.
     * <p>
     * This mirrors {@code ISWashClothing.GetRequiredWater}: the ceiling of four base units plus
     * three units per unit of blood plus one unit per unit of dirt.
     *
     * @param blood total blood amount over covered garment parts
     * @param dirt total dirt amount over covered garment parts
     * @return required water amount in fluid units
     */
    static float requiredWater(float blood, float dirt) {
        return (float) Math.ceil(REQUIRED_WATER_BASE
                + blood * REQUIRED_WATER_BLOOD_FACTOR + dirt);
    }

    /**
     * Checks that a water source has enough usable water for the requested amount.
     *
     * @param hasWater whether the source contains water
     * @param available available fluid amount of the source
     * @param required positive fluid amount required by the effect
     * @return true when the source is water and its finite available amount covers the cost
     */
    static boolean usableWater(boolean hasWater, float available, float required) {
        return hasWater && Float.isFinite(available) && Float.isFinite(required)
                && required > 0f && available >= required;
    }

    private static boolean drink(IsoPlayer actor, IsoObject object) {
        if (!usableWater(object.hasWater(), object.getFluidAmount(), DRINK_AMOUNT)) {
            return false;
        }
        FluidContainer sip = FluidContainer.CreateContainer();
        try {
            sip.setCapacity(DRINK_AMOUNT);
            float drawn = object.transferFluidTo(sip, DRINK_AMOUNT);
            if (!usableWater(true, drawn, DRINK_AMOUNT) || sip.getAmount() <= 0f
                    || sip.getPrimaryFluid() == null) {
                return false;
            }
            return actor.DrinkFluid(sip, 1.0f);
        } finally {
            FluidContainer.DisposeContainer(sip);
        }
    }

    private static boolean wash(IsoPlayer actor, ActivityTarget target, IsoObject object) {
        WornItems worn = actor.getWornItems();
        if (worn == null) {
            return false;
        }
        int index = target.itemId();
        if (!validWornIndex(index, worn.size())) {
            return false;
        }
        InventoryItem item = worn.getItemByIndex(index);
        if (!(item instanceof Clothing clothing)) {
            return false;
        }
        ArrayList<BloodBodyPartType> parts =
                BloodClothingType.getCoveredParts(clothing.getBloodClothingType());
        float blood = 0f;
        float dirt = 0f;
        if (parts != null) {
            for (BloodBodyPartType part : parts) {
                blood += clothing.getBlood(part);
                dirt += clothing.getDirt(part);
            }
        }
        if (!soiled(blood, dirt, clothing.getDirtiness())) {
            return false;
        }
        float required = requiredWater(blood, dirt);
        if (!usableWater(object.hasWater(), object.getFluidAmount(), required)) {
            return false;
        }
        float used = object.useFluid(required);
        if (!usableWater(true, used, required)) {
            return false;
        }
        if (parts != null) {
            for (BloodBodyPartType part : parts) {
                clothing.setBlood(part, NO_SOIL);
                clothing.setDirt(part, NO_SOIL);
            }
        }
        clothing.setWetness(MAX_CLOTHING_WETNESS);
        clothing.setDirtiness(NO_SOIL);
        clothing.setBloodLevel(NO_SOIL);
        clothing.syncItemFields();
        actor.syncVisuals();
        actor.updateHandEquips();
        if (actor.isPrimaryHandItem(clothing)) {
            actor.setPrimaryHandItem(clothing);
        }
        if (actor.isSecondaryHandItem(clothing)) {
            actor.setSecondaryHandItem(clothing);
        }
        LuaEventManager.triggerEvent("OnClothingUpdated", actor);
        return true;
    }
}
