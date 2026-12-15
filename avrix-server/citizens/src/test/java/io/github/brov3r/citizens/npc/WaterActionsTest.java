package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for water action guards and vanilla water cost decisions.
 */
class WaterActionsTest {

    /**
     * Verifies that only drink and wash activities are supported, including null safety.
     */
    @Test
    void supportsOnlyDrinkAndWash() {
        assertTrue(WaterActions.supports(CitizenActivity.DRINK));
        assertTrue(WaterActions.supports(CitizenActivity.WASH));
        for (CitizenActivity activity : CitizenActivity.values()) {
            if (activity != CitizenActivity.DRINK && activity != CitizenActivity.WASH) {
                assertFalse(WaterActions.supports(activity));
            }
        }
        assertFalse(WaterActions.supports(null));
    }

    /**
     * Verifies that only zero-based indices inside the current worn list are accepted.
     */
    @Test
    void wornIndexRequiresExistingInRangeGarment() {
        assertTrue(WaterActions.validWornIndex(0, 1));
        assertTrue(WaterActions.validWornIndex(2, 3));
        assertFalse(WaterActions.validWornIndex(-1, 3));
        assertFalse(WaterActions.validWornIndex(3, 3));
        assertFalse(WaterActions.validWornIndex(0, 0));
        assertFalse(WaterActions.validWornIndex(0, -1));
    }

    /**
     * Verifies that clean garments are refused and any positive soil value is washable.
     */
    @Test
    void soilRequiresPositiveBloodDirtOrDirtiness() {
        assertFalse(WaterActions.soiled(0f, 0f, 0f));
        assertTrue(WaterActions.soiled(0.01f, 0f, 0f));
        assertTrue(WaterActions.soiled(0f, 0.01f, 0f));
        assertTrue(WaterActions.soiled(0f, 0f, 0.01f));
    }

    /**
     * Verifies the vanilla washing water cost formula and its ceiling rounding.
     */
    @Test
    void requiredWaterMatchesVanillaFormula() {
        assertEquals(4f, WaterActions.requiredWater(0f, 0f));
        assertEquals(5f, WaterActions.requiredWater(0.1f, 0.2f));
        assertEquals(10f, WaterActions.requiredWater(2f, 0f));
        assertEquals(10f, WaterActions.requiredWater(1f, 3f));
        assertEquals(67f, WaterActions.requiredWater(18f, 9f));
    }

    /**
     * Verifies that non-water, unavailable, non-finite and insufficient sources are refused.
     */
    @Test
    void waterRequiresWaterTypeFiniteAmountAndSufficientVolume() {
        assertTrue(WaterActions.usableWater(true, 4f, 4f));
        assertTrue(WaterActions.usableWater(true, 10f, 4f));
        assertFalse(WaterActions.usableWater(false, 100f, 4f));
        assertFalse(WaterActions.usableWater(true, 3.99f, 4f));
        assertFalse(WaterActions.usableWater(true, Float.NaN, 4f));
        assertFalse(WaterActions.usableWater(true, Float.POSITIVE_INFINITY, 4f));
        assertFalse(WaterActions.usableWater(true, 10f, Float.NaN));
        assertFalse(WaterActions.usableWater(true, 10f, 0f));
        assertFalse(WaterActions.usableWater(true, 10f, -1f));
    }

    /**
     * Verifies that one small drink consumes a positive fraction of a fluid container.
     */
    @Test
    void drinkAmountIsSmallPositiveVolume() {
        assertEquals(0.1f, WaterActions.drinkAmount());
        assertTrue(WaterActions.drinkAmount() > 0f);
        assertTrue(WaterActions.drinkAmount() < 1f);
    }
}
