package io.github.brov3r.citizens.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArgumentsZombiesTest {

    @Test
    void createDefaultsToHiddenFromZombies() {
        Arguments.Create parsed = Arguments.parseCreate(new String[]{"create", "Alice", "female"});
        assertFalse(parsed.zombieVisible());
    }

    @Test
    void parsesCreateZombieVisibilityCaseInsensitively() {
        Arguments.Create visible = Arguments.parseCreate(new String[]{
                "create", "Alice", "female", "zombies=TRUE", "hand=Base.WaterBottle"
        });
        assertTrue(visible.zombieVisible());
        assertEquals("Base.WaterBottle", visible.hand());

        Arguments.Create hidden = Arguments.parseCreate(new String[]{
                "create", "Bob", "male", "ZoMbIeS=False"
        });
        assertFalse(hidden.zombieVisible());
    }

    @Test
    void rejectsInvalidAndDuplicateZombieOptions() {
        assertInvalidCreate("create", "Alice", "female", "zombies=yes");
        assertInvalidCreate("create", "Alice", "female", "zombies=1");
        assertInvalidCreate("create", "Alice", "female", "zombies=on");
        assertInvalidCreate("create", "Alice", "female", "zombies=");
        assertInvalidCreate("create", "Alice", "female", "zombies=true", "zombies=true");
        assertInvalidCreate("create", "Alice", "female", "zombies=true", "zombies=false");
    }

    @Test
    void parsesZombiesToggleCaseInsensitively() {
        assertToggle("Alice", "on", true);
        assertToggle("Alice", "ON", true);
        assertToggle("Имя-Ёж_42", "Off", false);
        assertToggle("Bob", "off", false);

        Arguments.Toggle upperCommand = Arguments.parseToggle(
                new String[]{"ZOMBIES", "Alice", "on"}, "zombies");
        assertEquals("Alice", upperCommand.name());
        assertTrue(upperCommand.enabled());
    }

    @Test
    void rejectsInvalidZombiesToggleArguments() {
        assertInvalidZombies("zombies", "Alice");
        assertInvalidZombies("zombies", "Alice", "on", "extra");
        assertInvalidZombies("stop", "Alice", "on");
        assertInvalidZombies("zombies", "bad!", "on");
        assertInvalidZombies("zombies", "Alice", "true");
        assertInvalidZombies("zombies", "Alice", "yes");
        assertInvalidZombies("zombies", "Alice", "");
    }

    private static void assertToggle(String name, String token, boolean expected) {
        Arguments.Toggle parsed = Arguments.parseZombies(new String[]{"zombies", name, token});
        assertEquals(name, parsed.name());
        assertEquals(expected, parsed.enabled());
    }

    private static void assertInvalidZombies(String... args) {
        assertThrows(IllegalArgumentException.class, () -> Arguments.parseZombies(args));
    }

    private static void assertInvalidCreate(String... args) {
        assertThrows(IllegalArgumentException.class, () -> Arguments.parseCreate(args));
    }
}
