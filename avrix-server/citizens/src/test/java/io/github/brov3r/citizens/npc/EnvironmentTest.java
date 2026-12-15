package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.ActivityTarget;
import io.github.brov3r.citizens.api.CitizenActivity;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnvironmentTest {

    private static final List<String> DEFAULT_LOOT_TYPES =
            List.of("Base.Apple", "Base.Banana", "Base.Bandage", "Base.Soap2");

    @Test
    void nullRootUsesDefaultsWithoutWorldAccess() {
        Environment environment = new Environment(null);

        assertEquals(DEFAULT_LOOT_TYPES, List.copyOf(environment.lootTypes()));
        assertTrue(environment.allowsLootType("Base.Apple"));
        assertTrue(environment.allowsLootType("Base.Soap2"));
        assertFalse(environment.allowsLootType("Base.Axe"));
        assertFalse(environment.allowsLootType(null));
        assertTrue(environment.inventory(null).isEmpty());
        assertTrue(environment.inventory(UUID.randomUUID()).isEmpty());
        environment.remove(null);
        environment.remove(UUID.randomUUID());
        environment.clear();

        Citizen alice = citizen(1);
        assertFalse(environment.perform(null, null, null, null));
        assertFalse(environment.perform(alice, null, CitizenActivity.WAVE, null));
        assertFalse(environment.perform(alice, null, CitizenActivity.LOOT,
                new ActivityTarget(1, 2, 0, 3, 0, -42)));
    }

    @Test
    void lootTypesConfigureAllowListOrderAndDeduplication() throws Exception {
        Environment custom = new Environment(yaml("""
                activities:
                  allowConsumption: true
                  allowLoot: true
                  lootTypes:
                    - "Base.Apple"
                    - "Custom.Item"
                    - "Base.Apple"
                """));
        assertEquals(List.of("Base.Apple", "Custom.Item"),
                List.copyOf(custom.lootTypes()));
        assertTrue(custom.allowsLootType("Custom.Item"));
        assertFalse(custom.allowsLootType("Base.Banana"));

        Environment empty = new Environment(yaml("""
                activities:
                  lootTypes: []
                """));
        assertTrue(empty.lootTypes().isEmpty());
        assertFalse(empty.allowsLootType("Base.Apple"));

        Environment direct = new Environment(yaml("""
                lootTypes:
                  - "Base.Soap2"
                """));
        assertEquals(List.of("Base.Soap2"), List.copyOf(direct.lootTypes()));

        Environment legacy = new Environment(yaml("""
                dialogue: {}
                autonomy:
                  enabled: false
                population:
                  enabled: false
                """));
        assertEquals(DEFAULT_LOOT_TYPES, List.copyOf(legacy.lootTypes()));
    }

    @Test
    void invalidLootTypeConfigurationIsRejected() throws Exception {
        List<String> invalid = List.of(
                "activities: broken",
                "activities:\n  lootTypes: Base.Apple",
                "activities:\n  lootTypes:\n    - 5",
                "activities:\n  lootTypes:\n    - \"\"",
                "activities:\n  lootTypes:\n    - Apple",
                "activities:\n  lootTypes:\n    - Base.Bad.Type",
                "activities:\n  lootTypes:\n    - \"Base. Apple\"");
        for (String text : invalid) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Environment(yaml(text)), text);
        }
    }

    @Test
    void ownTileRequiresMatchingTileAndUnspecifiedIndexes() {
        Citizen alice = citizen(1);
        assertTrue(Environment.ownTile(alice,
                new ActivityTarget(5, 6, 2, -1, -1, -42)));
        assertFalse(Environment.ownTile(alice,
                new ActivityTarget(5, 6, 2, 0, -1, -42)));
        assertFalse(Environment.ownTile(alice,
                new ActivityTarget(5, 6, 2, -1, 0, -42)));
        assertFalse(Environment.ownTile(alice,
                new ActivityTarget(4, 6, 2, -1, -1, -42)));
        assertFalse(Environment.ownTile(alice,
                new ActivityTarget(5, 6, 1, -1, -1, -42)));
        assertFalse(Environment.ownTile(alice, null));
        assertFalse(Environment.ownTile(null,
                new ActivityTarget(5, 6, 2, -1, -1, -42)));
    }

    @Test
    void selectUniqueRejectsMissingAndDuplicateMatches() {
        assertEquals(Integer.valueOf(-42), Environment.selectUnique(List.of(-7, -42, 9),
                value -> value == -42));
        assertEquals(Integer.valueOf(-1), Environment.selectUnique(List.of(-1, -2),
                value -> value == -1));
        assertNull(Environment.selectUnique(List.of(5, 5), value -> value == 5));
        assertNull(Environment.selectUnique(List.of(1, 2), value -> value == 3));
        assertNull(Environment.selectUnique(List.of(), value -> true));
        assertNull(Environment.selectUnique(null, value -> true));
        assertNull(Environment.selectUnique(List.of(1), null));
    }

    @Test
    void carriedInventoryBoundsEnforceCountDuplicatesAndWeight() {
        assertTrue(CarriedItems.fits(0, false, 0f, 1f, 50f));
        assertTrue(CarriedItems.fits(Citizen.MAX_LOOT - 1, false, 49f, 1f, 50f));
        assertFalse(CarriedItems.fits(Citizen.MAX_LOOT, false, 0f, 0.1f, 50f));
        assertFalse(CarriedItems.fits(-1, false, 0f, 1f, 50f));
        assertFalse(CarriedItems.fits(0, true, 0f, 1f, 50f));
        assertFalse(CarriedItems.fits(0, false, 49.5f, 1f, 50f));
        assertFalse(CarriedItems.fits(0, false, 0f, Float.NaN, 50f));
        assertFalse(CarriedItems.fits(0, false, 0f, Float.POSITIVE_INFINITY, 50f));
        assertFalse(CarriedItems.fits(0, false, -1f, 1f, 50f));
        assertFalse(CarriedItems.fits(0, false, 0f, -1f, 50f));
        assertFalse(CarriedItems.fits(0, false, 0f, 1f, 0f));
        assertFalse(CarriedItems.fits(0, false, 0f, 1f, Float.NaN));
    }

    @Test
    void carriedRegistryTracksBagsPerCitizenAndDiscardsEmptyOnRemoveAndClear() {
        CarriedItems items = new CarriedItems();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertNull(items.container(first));
        assertTrue(items.inventory(first).isEmpty());
        assertFalse(CarriedItems.canStore(null, null));
        assertFalse(CarriedItems.canStore(CarriedItems.newBag(), null));

        items.put(first, CarriedItems.newBag());
        items.put(second, CarriedItems.newBag());
        assertTrue(items.inventory(first).isEmpty());
        assertTrue(items.container(second).getItems().isEmpty());
        items.put(null, CarriedItems.newBag());
        items.put(first, null);

        items.remove(first);
        assertNull(items.container(first));
        assertNotNull(items.container(second));
        items.clear();
        assertNull(items.container(second));
        assertTrue(items.inventory(second).isEmpty());
    }

    private static Citizen citizen(int id) {
        return new Citizen(new UUID(0L, id), "Alice", true, List.of(), "",
                5.75f, 6.25f, 2, 0f);
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }
}
