package io.github.brov3r.survivex.kit;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests persistent world kit definitions without a game runtime.
 */
class WorldKitsTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void savesAndReloadsCompleteKitDefinition() {
        Path file = directory.resolve("world-kits.db");
        SqliteDatabase first = open(file);
        WorldKits store = new WorldKits(first);
        Kit kit = Kit.create("medic", "survivex.kit.medic", 120, 3,
                Map.of("Base.Bandage", 5, "Base.Apple", 2));

        store.save(kit);
        first.close();

        WorldKits reloaded = new WorldKits(open(file));
        WorldKits.Snapshot snapshot = reloaded.load();
        Kit loaded = snapshot.enabled().get("medic");

        assertNotNull(loaded);
        assertEquals("survivex.kit.medic", loaded.permission());
        assertEquals(120, loaded.cooldownSeconds());
        assertEquals(3, loaded.maxUses());
        assertEquals(Map.of("Base.Apple", 2, "Base.Bandage", 5), loaded.items());
        assertTrue(snapshot.disabled().isEmpty());
    }

    @Test
    void saveReplacesDefinitionAndStaleItemRows() {
        SqliteDatabase database = open(directory.resolve("replace.db"));
        WorldKits store = new WorldKits(database);
        store.save(Kit.create("supply", "", 10, 0, Map.of("Base.Apple", 2)));

        store.save(Kit.create("supply", "survivex.kit.supply", 30, 4,
                Map.of("Base.Bandage", 7)));

        Kit loaded = store.load().enabled().get("supply");
        assertNotNull(loaded);
        assertEquals("survivex.kit.supply", loaded.permission());
        assertEquals(30, loaded.cooldownSeconds());
        assertEquals(4, loaded.maxUses());
        assertEquals(Map.of("Base.Bandage", 7), loaded.items());
        assertEquals(1, database.query("SELECT COUNT(*) FROM world_kit_items WHERE kit = ?",
                row -> row.getInt(1), "supply").get(0));
    }

    @Test
    void disableHidesKitAndDeleteRemovesTombstone() {
        SqliteDatabase database = open(directory.resolve("disable.db"));
        WorldKits store = new WorldKits(database);
        store.save(Kit.create("field", "", 0, 0, Map.of("Base.Axe", 1)));

        store.disable("FIELD");

        WorldKits.Snapshot hidden = store.load();
        assertTrue(hidden.disabled().contains("field"));
        assertFalse(hidden.enabled().containsKey("field"));

        store.delete("field");

        WorldKits.Snapshot removed = store.load();
        assertTrue(removed.disabled().isEmpty());
        assertTrue(removed.enabled().isEmpty());
    }

    @Test
    void invalidEnabledRowIsTreatedAsDisabled() {
        SqliteDatabase database = open(directory.resolve("invalid.db"));
        new WorldKits(database);
        database.execute("INSERT INTO world_kits(kit, disabled, permission, cooldown_seconds, max_uses)"
                + " VALUES(?, ?, ?, ?, ?)", "broken", 0, "", 0, 0);

        WorldKits.Snapshot snapshot = new WorldKits(database).load();

        assertTrue(snapshot.disabled().contains("broken"));
        assertFalse(snapshot.enabled().containsKey("broken"));
    }

    @Test
    void storedRowsMergeIntoEffectiveCatalog() {
        SqliteDatabase database = open(directory.resolve("catalog.db"));
        WorldKits store = new WorldKits(database);
        store.save(Kit.create("field", "", 0, 0, Map.of("Base.Axe", 1)));
        store.disable("vip");
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("kits", "starter", "items", "Base.Apple").raw(1);
        root.node("kits", "vip", "items", "Base.Bandage").raw(1);
        CommandBook book = new CommandBook(new Object(), root);

        Map<String, Kit> effective = KitCommands.effectiveKits(book, store.load());

        assertEquals(Set.of("field", "starter"), effective.keySet());
        assertEquals(Map.of("Base.Axe", 1), effective.get("field").items());
        assertFalse(effective.containsKey("vip"));
    }
}
