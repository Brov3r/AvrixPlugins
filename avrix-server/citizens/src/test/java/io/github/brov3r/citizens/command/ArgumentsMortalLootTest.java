package io.github.brov3r.citizens.command;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.StringJoiner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArgumentsMortalLootTest {

    @Test
    void createDefaultsToNonMortalWithEmptyLoot() {
        Arguments.Create parsed = Arguments.parseCreate(new String[]{"create", "Alice", "female"});
        assertFalse(parsed.mortal());
        assertEquals(List.of(), parsed.loot());
    }

    @Test
    void parsesMortalAndLootOptionsCaseInsensitivelyWithRepeatedLoot() {
        Arguments.Create parsed = Arguments.parseCreate(new String[]{
                "create", "Alice", "female", "MORTAL=True",
                "loot=Base.WaterBottle,Base.Axe,Base.WaterBottle"
        });
        assertTrue(parsed.mortal());
        assertEquals(List.of("Base.WaterBottle", "Base.Axe", "Base.WaterBottle"), parsed.loot());

        Arguments.Create nonMortal = Arguments.parseCreate(new String[]{
                "create", "Bob", "male", "mortal=FALSE", "loot=Base.Item-1_X"
        });
        assertFalse(nonMortal.mortal());
        assertEquals(List.of("Base.Item-1_X"), nonMortal.loot());
    }

    @Test
    void acceptsThirtyTwoLootItemsAndRejectsMore() {
        StringJoiner thirtyTwo = new StringJoiner(",", "loot=", "");
        StringJoiner thirtyThree = new StringJoiner(",", "loot=", "");
        for (int index = 0; index < 33; index++) {
            if (index < 32) {
                thirtyTwo.add("Base.Item");
            }
            thirtyThree.add("Base.Item");
        }

        Arguments.Create parsed = Arguments.parseCreate(new String[]{
                "create", "Alice", "female", thirtyTwo.toString()
        });
        assertEquals(32, parsed.loot().size());
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseCreate(new String[]{
                        "create", "Alice", "female", thirtyThree.toString()
                }));
    }

    @Test
    void rejectsInvalidAndDuplicateMortalAndLootOptions() {
        assertInvalidCreate("create", "Alice", "female", "mortal=yes");
        assertInvalidCreate("create", "Alice", "female", "mortal=1");
        assertInvalidCreate("create", "Alice", "female", "mortal=on");
        assertInvalidCreate("create", "Alice", "female", "mortal=");
        assertInvalidCreate("create", "Alice", "female", "mortal=true", "mortal=false");
        assertInvalidCreate("create", "Alice", "female", "loot=");
        assertInvalidCreate("create", "Alice", "female", "loot=Base.A", "loot=Base.B");
        assertInvalidCreate("create", "Alice", "female", "loot=Base.");
        assertInvalidCreate("create", "Alice", "female", "loot=base.Item");
        assertInvalidCreate("create", "Alice", "female", "loot=Mod.Item");
        assertInvalidCreate("create", "Alice", "female", "loot=Base.Item.Extra");
        assertInvalidCreate("create", "Alice", "female", "loot=Base.Item!");
        assertInvalidCreate("create", "Alice", "female", "loot=Base.Item,");
        assertInvalidCreate("create", "Alice", "female", "loot=Base.A,,Base.B");
    }

    @Test
    void parsesMortalToggleCaseInsensitively() {
        assertToggle("Alice", "on", true);
        assertToggle("Alice", "ON", true);
        assertToggle("Имя-Ёж_42", "Off", false);
        assertToggle("Bob", "off", false);
    }

    @Test
    void rejectsInvalidMortalToggleArguments() {
        assertInvalidMortal("mortal", "Alice");
        assertInvalidMortal("mortal", "Alice", "on", "extra");
        assertInvalidMortal("zombies", "Alice", "on");
        assertInvalidMortal("mortal", "bad!", "on");
        assertInvalidMortal("mortal", "Alice", "true");
        assertInvalidMortal("mortal", "Alice", "yes");
        assertInvalidMortal("mortal", "Alice", "");
    }

    private static void assertToggle(String name, String token, boolean expected) {
        Arguments.Toggle parsed = Arguments.parseMortal(new String[]{"mortal", name, token});
        assertEquals(name, parsed.name());
        assertEquals(expected, parsed.enabled());
    }

    private static void assertInvalidMortal(String... args) {
        assertThrows(IllegalArgumentException.class, () -> Arguments.parseMortal(args));
    }

    private static void assertInvalidCreate(String... args) {
        assertThrows(IllegalArgumentException.class, () -> Arguments.parseCreate(args));
    }
}
