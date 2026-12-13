package io.github.brov3r.survivex.travel;

import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the multi-home store, its quota handling and the compatibility of legacy home rows.
 */
class HomesTest extends DatabaseTest {

    @Test
    void legacyHomeIsTheDefaultHomeAndConsumesTheQuota(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point legacy = new Point(10.5f, 20.5f, 0.0f);
        Places places = places(file);
        Homes homes = new Homes(places);
        places.setHome("Alice", legacy);

        assertFalse(homes.set("alice", "base", new Point(1.5f, 2.5f, 0.0f), 1),
                "A legacy home must count towards the default limit");
        assertEquals(1, homes.count("ALICE"));
        assertEquals(List.of("home"), homes.names("alice"));
        assertEquals(legacy, homes.find("alice", "home").orElseThrow());

        Places reloaded = places(file);
        assertEquals(legacy, reloaded.home("Alice"),
                "The legacy row must stay reachable for older plugin versions");
    }

    @Test
    void higherLimitStoresNamedHomesWithoutTouchingTheLegacyRow(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point legacy = new Point(10.5f, 20.5f, 0.0f);
        Point base = new Point(30.5f, 40.5f, 1.0f);
        Places places = places(file);
        Homes homes = new Homes(places);

        assertTrue(homes.set("Alice", "", legacy, 2));
        assertTrue(homes.set("Alice", "BASE", base, 2));
        assertFalse(homes.set("Alice", "farm", new Point(50.5f, 60.5f, 0.0f), 2),
                "The configured limit must reject a third home");
        assertEquals(2, homes.count("alice"));
        assertEquals(List.of("home", "base"), homes.names("Alice"));
        assertEquals(base, homes.find("alice", "base").orElseThrow());

        Homes reopened = new Homes(places(file));
        assertEquals(2, reopened.count("alice"));
        assertEquals(List.of("home", "base"), reopened.names("alice"));
        assertEquals(base, reopened.find("alice", "Base").orElseThrow());
        assertEquals(legacy, places(file).home("Alice"));
    }

    @Test
    void replacingAnExistingHomeIgnoresTheLimit(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point first = new Point(5.5f, 6.5f, 0.0f);
        Point moved = new Point(7.5f, 8.5f, 2.0f);
        Homes homes = new Homes(places(file));

        assertTrue(homes.set("Alice", "base", first, 1));
        assertTrue(homes.set("Alice", "base", moved, 1),
                "Updating a stored home must not be blocked by the limit");
        assertEquals(moved, homes.find("alice", "base").orElseThrow());
        assertEquals(1, homes.count("alice"));
    }

    @Test
    void deletingTheDefaultHomeRemovesTheLegacyRowOnly(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point legacy = new Point(10.5f, 20.5f, 0.0f);
        Point base = new Point(30.5f, 40.5f, 0.0f);
        Places places = places(file);
        Homes homes = new Homes(places);

        assertTrue(homes.set("Alice", "home", legacy, 2));
        assertTrue(homes.set("Alice", "base", base, 2));

        assertTrue(homes.delete("alice", "home"));
        assertNull(places.home("Alice"));
        assertEquals(List.of("base"), homes.names("alice"));
        assertFalse(homes.delete("alice", "home"));

        assertTrue(homes.delete("alice", "base"));
        assertFalse(homes.delete("alice", "base"));
        assertEquals(0, homes.count("alice"));
    }

    @Test
    void renameMovesNamedHomeAndSurvivesReload(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point base = new Point(10.5f, 20.5f, 0.0f);
        Homes homes = new Homes(places(file));

        assertTrue(homes.set("Alice", "base", base, 2));
        assertEquals(Homes.RenameResult.RENAMED, homes.rename("Alice", "base", "store"));
        assertEquals(base, homes.find("alice", "store").orElseThrow());
        assertTrue(homes.find("alice", "base").isEmpty());
        assertEquals(1, homes.count("alice"));

        Homes reopened = new Homes(places(file));
        assertEquals(base, reopened.find("Alice", "store").orElseThrow());
        assertTrue(reopened.find("Alice", "base").isEmpty());
    }

    @Test
    void renameMovesTheDefaultHomeBetweenLegacyAndNamedStorage(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point legacy = new Point(10.5f, 20.5f, 0.0f);
        Places places = places(file);
        Homes homes = new Homes(places);

        assertTrue(homes.set("Alice", "", legacy, 2));
        assertEquals(Homes.RenameResult.RENAMED, homes.rename("Alice", "home", "base"));
        assertNull(places.home("Alice"));
        assertEquals(legacy, homes.find("alice", "base").orElseThrow());
        assertEquals(List.of("base"), homes.names("alice"));
        assertEquals(1, homes.count("alice"));

        assertEquals(Homes.RenameResult.RENAMED, homes.rename("Alice", "base", "HOME"));
        assertEquals(legacy, places.home("Alice"));
        assertTrue(homes.find("alice", "base").isEmpty());
        assertEquals(List.of("home"), homes.names("alice"));
        assertEquals(1, homes.count("alice"));
    }

    @Test
    void renameDoesNotOverwriteANamedOrDefaultTarget(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point legacy = new Point(10.5f, 20.5f, 0.0f);
        Point base = new Point(30.5f, 40.5f, 0.0f);
        Point farm = new Point(50.5f, 60.5f, 0.0f);
        Places places = places(file);
        Homes homes = new Homes(places);

        assertTrue(homes.set("Alice", "home", legacy, 3));
        assertTrue(homes.set("Alice", "base", base, 3));
        assertTrue(homes.set("Alice", "farm", farm, 3));

        assertEquals(Homes.RenameResult.CONFLICT, homes.rename("Alice", "base", "farm"));
        assertEquals(Homes.RenameResult.CONFLICT, homes.rename("Alice", "base", "home"));
        assertEquals(Homes.RenameResult.CONFLICT, homes.rename("Alice", "home", "farm"));
        assertEquals(base, homes.find("alice", "base").orElseThrow());
        assertEquals(farm, homes.find("alice", "farm").orElseThrow());
        assertEquals(legacy, places.home("Alice"));
        assertEquals(3, homes.count("alice"));
    }

    @Test
    void renameOfMissingHomeOrSameNameReportsTheExactOutcome(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point base = new Point(10.5f, 20.5f, 0.0f);
        Homes homes = new Homes(places(file));

        assertEquals(Homes.RenameResult.NOT_FOUND, homes.rename("Alice", "base", "store"));
        assertEquals(Homes.RenameResult.NOT_FOUND, homes.rename(" ", "base", "store"));
        assertTrue(homes.set("Alice", "base", base, 1));
        assertEquals(Homes.RenameResult.RENAMED, homes.rename("Alice", "BASE", "base"));
        assertEquals(base, homes.find("alice", "base").orElseThrow());
        assertEquals(1, homes.count("alice"));
    }

    @Test
    void renameRollsBackBothTablesWhenTheLegacyDeleteFails(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point legacy = new Point(12.25f, -34.75f, 2.0f);
        Places places = places(file);
        Homes homes = new Homes(places);

        assertTrue(homes.set("Alice", "", legacy, 2));
        String reason = "SQLite trigger rejected default home rename";
        places.database().execute("CREATE TRIGGER reject_default_home_delete "
                + "BEFORE DELETE ON places WHEN OLD.kind = 'home' "
                + "BEGIN SELECT RAISE(ABORT, '" + reason + "'); END");

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> homes.rename("Alice", "home", "base"));

        Throwable triggerError = null;
        for (Throwable current = failure; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.contains(reason)) {
                triggerError = current;
                break;
            }
        }
        assertTrue(triggerError != null,
                "The rename must fail because of the SQLite trigger, but the error was: " + failure);
        assertEquals(legacy, places.home("Alice"),
                "The original default home must survive the rolled back rename");
        assertTrue(homes.find("alice", "base").isEmpty(),
                "The named home written before the failed delete must be rolled back");
        assertEquals(List.of("home"), homes.names("alice"),
                "The named table must not keep the target of the rolled back rename");
        assertEquals(1, homes.count("alice"));
    }

    @Test
    void defaultLimitAppliesWithoutPermission() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();

        HomeLimits limits = HomeLimits.load(root);

        assertEquals(HomeLimits.DEFAULT_LIMIT, limits.resolve(node -> false));
        assertEquals(HomeLimits.DEFAULT_LIMIT, root.node("travel", "homes", "default-limit").getInt());
        assertTrue(root.node("travel", "homes", "permission-limits").isMap(),
                "Missing permission limits must be materialized as an empty map");
    }

    @Test
    void grantedPermissionRaisesTheLimitToTheHighestValue() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("travel", "homes", "default-limit").raw(2);
        root.node("travel", "homes", "permission-limits", "survivex.homes.3").raw(3);
        root.node("travel", "homes", "permission-limits", "survivex.homes.5").raw(5);

        HomeLimits limits = HomeLimits.load(root);

        assertEquals(2, limits.resolve(node -> false));
        assertEquals(3, limits.resolve("survivex.homes.3"::equals));
        assertEquals(5, limits.resolve(node -> true));
    }

    @Test
    void configuredLimitsAreBounded() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("travel", "homes", "default-limit").raw(0);
        root.node("travel", "homes", "permission-limits", "survivex.homes.huge").raw(1000);

        HomeLimits limits = HomeLimits.load(root);

        assertEquals(1, limits.resolve(node -> false));
        assertEquals(64, limits.resolve(node -> true));
    }

    @Test
    void limitsAreClampedBeforeNarrowing() {
        CommentedConfigurationNode permissions = CommentedConfigurationNode.root();
        permissions.node("travel", "homes", "default-limit").raw(2);
        permissions.node("travel", "homes", "permission-limits", "survivex.homes.overflow")
                .raw(2_147_483_648L);

        HomeLimits limits = HomeLimits.load(permissions);

        assertEquals(2, limits.resolve(node -> false));
        assertEquals(64, limits.resolve("survivex.homes.overflow"::equals));

        CommentedConfigurationNode defaults = CommentedConfigurationNode.root();
        defaults.node("travel", "homes", "default-limit").raw(2_147_483_648L);

        assertEquals(64, HomeLimits.load(defaults).resolve(node -> false));
    }

    private Places places(Path file) {
        return new Places(open(file));
    }
}
