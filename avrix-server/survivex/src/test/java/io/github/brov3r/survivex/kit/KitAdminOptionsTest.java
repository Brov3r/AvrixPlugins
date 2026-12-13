package io.github.brov3r.survivex.kit;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests {@code /createkit} argument validation without a game runtime.
 */
class KitAdminOptionsTest {

    @Test
    void defaultsToPublicKitWithNoLimits() {
        KitAdminCommands.Options options = KitAdminCommands.parseOptions(new String[]{"medic"});

        assertTrue(options.valid());
        assertEquals(0, options.cooldownSeconds());
        assertEquals(0, options.maxUses());
        assertEquals("", options.permission());
    }

    @Test
    void parsesEverySupportedOption() {
        KitAdminCommands.Options options = KitAdminCommands.parseOptions(new String[]{
                "medic", "cooldown=60", "uses=5", "permission=survivex.kit.medic"});

        assertTrue(options.valid());
        assertEquals(60, options.cooldownSeconds());
        assertEquals(5, options.maxUses());
        assertEquals("survivex.kit.medic", options.permission());
    }

    @Test
    void acceptsExplicitlyEmptyPermissionAsPublic() {
        KitAdminCommands.Options options = KitAdminCommands.parseOptions(
                new String[]{"medic", "permission="});

        assertTrue(options.valid());
        assertEquals("", options.permission());
    }

    @Test
    void rejectsUnknownRepeatedAndMalformedOptions() {
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "unknown=1"}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "cooldown=10", "cooldown=20"}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "cooldown=-1"}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "cooldown=1.5"}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "uses="}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "uses=2147483648"}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "permission=survivex kit"}).valid());
        assertFalse(KitAdminCommands.parseOptions(
                new String[]{"medic", "flag"}).valid());
    }

    @Test
    void acceptsOnlySimpleCanonicalNames() {
        assertTrue(KitAdminCommands.isValidName("medic"));
        assertTrue(KitAdminCommands.isValidName("field-kit_2"));
        assertTrue(KitAdminCommands.isValidName("a".repeat(32)));

        assertFalse(KitAdminCommands.isValidName(""));
        assertFalse(KitAdminCommands.isValidName("a".repeat(33)));
        assertFalse(KitAdminCommands.isValidName("Medic"));
        assertFalse(KitAdminCommands.isValidName("medic.kit"));
        assertFalse(KitAdminCommands.isValidName("medic kit"));
    }

    @Test
    void rejectsCreationThatWouldRequireTruncation() {
        assertThrows(IllegalArgumentException.class,
                () -> Kit.create("empty", "", 0, 0, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> Kit.create("single", "", 0, 0, Map.of("Base.Apple", 101)));
        assertThrows(IllegalArgumentException.class,
                () -> Kit.create("total", "", 0, 0,
                        Map.of("Base.Apple", 60, "Base.Bandage", 41)));
        assertThrows(IllegalArgumentException.class,
                () -> Kit.create("negative", "", -1, 0, Map.of("Base.Apple", 1)));
        assertThrows(IllegalArgumentException.class,
                () -> Kit.create("uses", "", 0, -1, Map.of("Base.Apple", 1)));
    }
}
