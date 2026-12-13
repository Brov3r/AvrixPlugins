package io.github.brov3r.survivex.kit;

import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the effective kit catalog used by claims, rewards and promo validation.
 */
class KitCatalogTest {

    @Test
    void mergesWorldKitsAndHidesDisabledYamlKits() {
        CommandBook book = new CommandBook(new Object(), configuredRoot());
        Kit worldKit = Kit.create("field", "", 0, 0, Map.of("Base.Axe", 1));
        WorldKits.Snapshot world = new WorldKits.Snapshot(Map.of("field", worldKit), Set.of("vip"));

        Map<String, Kit> effective = KitCommands.effectiveKits(book, world);

        assertEquals(Set.of("field", "starter"), effective.keySet());
        assertSame(worldKit, effective.get("field"));

        KitCatalog catalog = KitCatalog.install(book, effective);
        assertSame(catalog, KitCatalog.existing(book));
        assertTrue(KitCommands.kitExists(book, " Field "));
        assertTrue(KitCommands.kitExists(book, "starter"));
        assertFalse(KitCommands.kitExists(book, "vip"));
        assertNotNull(KitCommands.lookupRewardKit(book, "field"));

        catalog.remove("starter");

        assertFalse(KitCommands.kitExists(book, "starter"));
        assertFalse(catalog.snapshot().containsKey("starter"));
    }

    @Test
    void installedCatalogIsAuthoritativeInsteadOfFallingBackToYaml() {
        CommandBook book = new CommandBook(new Object(), configuredRoot());
        KitCatalog.install(book, Map.of());

        assertFalse(KitCommands.kitExists(book, "starter"));
        assertTrue(KitCatalog.existing(book).snapshot().isEmpty());
    }

    private static CommentedConfigurationNode configuredRoot() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("kits", "starter", "items", "Base.Apple").raw(1);
        root.node("kits", "vip", "items", "Base.Bandage").raw(1);
        return root;
    }
}
