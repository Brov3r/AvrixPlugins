package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenMemoryTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void rescueBuildsTrustButAnAttackTakesPrecedenceUntilTheMemoryExpires() throws Exception {
        UUID id = UUID.randomUUID();
        AtomicLong clock = new AtomicLong(100L);
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("encounter.db"))) {
            CitizenStore store = new CitizenStore(database, "World", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, config(true, 8), clock::get);
            SurvivorRelations relations = new SurvivorRelations(memory);
            relations.remember(id, "Max", false, true);
            assertEquals(SurvivorRelations.Reaction.THANK, relations.response(id, "Max", 3, false));
            assertEquals(SurvivorRelations.Reaction.WARN, relations.response(id, "Max", 3, true));
            assertEquals(SurvivorRelations.Reaction.NONE, relations.response(id, "Sam", 3, true));
            relations.remember(id, "Max", true, true);
            relations.remember(id, "Max", false, true);
            assertEquals(SurvivorRelations.Reaction.AVOID, relations.response(id, "Max", 3, false));
            assertEquals(SurvivorRelations.Reaction.NONE, relations.response(id, "Max", 5, false));
            clock.addAndGet(1_800_000L);
            assertEquals(SurvivorRelations.Reaction.NONE, relations.response(id, "Max", 3, false));
            assertFalse(memory.hasFacts(id));
        }
    }

    @Test
    void reloadsPersistedFactsAfterDatabaseReopenWithCaseSensitivePlayerKeys() throws Exception {
        Path file = directory.resolve("memory.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000401");
        long now = System.currentTimeMillis();
        CommentedConfigurationNode root = config(true, 8);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "World", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(citizen(id, "Alice"))));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);

            assertTrue(memory.remember(id, "Plugin.One", "citizens:name", "Alice", 0, false));
            assertTrue(memory.remember(id, "plugin.one", "citizens:name", "lower", 60, false));
            assertEquals(Optional.of("Alice"),
                    memory.recall(id, "Plugin.One", "citizens:name"));
            assertEquals(Optional.of("lower"),
                    memory.recall(id, "plugin.one", "citizens:name"));
            assertTrue(memory.recall(id, "PLUGIN.ONE", "citizens:name").isEmpty());
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "World", 1);
            assertEquals(List.of(citizen(id, "Alice")), await(store.load()));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertEquals(Optional.of("Alice"),
                    memory.recall(id, "Plugin.One", "citizens:name"));
            assertEquals(Optional.of("lower"),
                    memory.recall(id, "plugin.one", "citizens:name"));
        }
    }

    @Test
    void removesInMemoryOnlyAndClearsFactsForReusedUuidAfterDelete() throws Exception {
        Path file = directory.resolve("reuse.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000402");
        long now = System.currentTimeMillis();
        CommentedConfigurationNode root = config(true, 8);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Reuse", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Old"))));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertTrue(memory.remember(id, "Plugin", "mod:secret", "old-secret", 0, false));
            await(store.load());

            memory.remove(id);
            assertTrue(memory.recall(id, "Plugin", "mod:secret").isEmpty());
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Reuse", 1);
            assertEquals(List.of(citizen(id, "Old")), await(store.load()));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertEquals(Optional.of("old-secret"),
                    memory.recall(id, "Plugin", "mod:secret"));
            await(store.delete(id));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Reuse", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(citizen(id, "Reused"))));
            assertEquals(List.of(citizen(id, "Reused")), await(store.load()));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertTrue(memory.recall(id, "Plugin", "mod:secret").isEmpty());
            assertTrue(memory.remember(id, "Plugin", "mod:secret", "new-secret", 0, false));
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Reuse", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertEquals(Optional.of("new-secret"),
                    memory.recall(id, "Plugin", "mod:secret"));
        }
    }

    @Test
    void isolatesWorldsAndResetIds() throws Exception {
        Path file = directory.resolve("isolation.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000403");
        long now = System.currentTimeMillis();
        CommentedConfigurationNode root = config(true, 8);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore alphaOne = new CitizenStore(database, "Alpha", 1);
            CitizenStore alphaTwo = new CitizenStore(database, "Alpha", 2);
            CitizenStore betaOne = new CitizenStore(database, "Beta", 1);
            await(alphaOne.load());
            await(alphaTwo.load());
            await(betaOne.load());
            await(alphaOne.save(List.of(citizen(id, "AlphaOne"))));
            await(alphaTwo.save(List.of(citizen(id, "AlphaTwo"))));
            await(betaOne.save(List.of(citizen(id, "BetaOne"))));

            CitizenMemory alphaOneMemory = new CitizenMemory(alphaOne, root, () -> now);
            CitizenMemory alphaTwoMemory = new CitizenMemory(alphaTwo, root, () -> now);
            CitizenMemory betaOneMemory = new CitizenMemory(betaOne, root, () -> now);
            assertTrue(alphaOneMemory.remember(id, "Plugin", "mod:scope", "alpha-one",
                    0, false));
            assertTrue(alphaTwoMemory.remember(id, "Plugin", "mod:scope", "alpha-two",
                    0, false));
            assertTrue(betaOneMemory.remember(id, "Plugin", "mod:scope", "beta-one",
                    0, false));
            await(alphaOne.load());
            await(alphaTwo.load());
            await(betaOne.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore alphaOne = new CitizenStore(database, "Alpha", 1);
            CitizenStore alphaTwo = new CitizenStore(database, "Alpha", 2);
            CitizenStore betaOne = new CitizenStore(database, "Beta", 1);
            await(alphaOne.load());
            await(alphaTwo.load());
            await(betaOne.load());
            CitizenMemory alphaOneMemory = new CitizenMemory(alphaOne, root, () -> now);
            CitizenMemory alphaTwoMemory = new CitizenMemory(alphaTwo, root, () -> now);
            CitizenMemory betaOneMemory = new CitizenMemory(betaOne, root, () -> now);
            assertEquals(Optional.of("alpha-one"),
                    alphaOneMemory.recall(id, "Plugin", "mod:scope"));
            assertEquals(Optional.of("alpha-two"),
                    alphaTwoMemory.recall(id, "Plugin", "mod:scope"));
            assertEquals(Optional.of("beta-one"),
                    betaOneMemory.recall(id, "Plugin", "mod:scope"));
            assertTrue(alphaOneMemory.forget(id, "Plugin", "mod:scope", false));
            await(alphaOne.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore alphaOne = new CitizenStore(database, "Alpha", 1);
            CitizenStore alphaTwo = new CitizenStore(database, "Alpha", 2);
            CitizenStore betaOne = new CitizenStore(database, "Beta", 1);
            await(alphaOne.load());
            await(alphaTwo.load());
            await(betaOne.load());
            assertEquals(Optional.empty(), new CitizenMemory(alphaOne, root, () -> now)
                    .recall(id, "Plugin", "mod:scope"));
            assertEquals(Optional.of("alpha-two"), new CitizenMemory(alphaTwo, root, () -> now)
                    .recall(id, "Plugin", "mod:scope"));
            assertEquals(Optional.of("beta-one"), new CitizenMemory(betaOne, root, () -> now)
                    .recall(id, "Plugin", "mod:scope"));
        }
    }

    @Test
    void purgesExpiryEnforcesAcrossPlayerCapAllowsUpdatesAndValidatesArguments()
            throws Exception {
        Path file = directory.resolve("cap.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000404");
        long[] now = {System.currentTimeMillis()};
        CommentedConfigurationNode root = config(true, 2);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Cap", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Capped"))));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now[0]);

            assertTrue(memory.remember(id, "PluginA", "mod:a", "v1", 10, false));
            assertTrue(memory.remember(id, "PluginB", "mod:b", "v2", 0, false));
            assertFalse(memory.remember(id, "PluginA", "mod:c", "v3", 0, false));
            assertTrue(memory.remember(id, "PluginA", "mod:a", "v1-updated", 10, false));
            assertEquals(Optional.of("v1-updated"),
                    memory.recall(id, "PluginA", "mod:a"));
            assertEquals(Optional.of("v2"), memory.recall(id, "PluginB", "mod:b"));
            assertTrue(memory.recall(id, "PluginA", "mod:c").isEmpty());

            now[0] += 10_000L;
            assertTrue(memory.recall(id, "PluginA", "mod:a").isEmpty());
            assertEquals(Optional.of("v2"), memory.recall(id, "PluginB", "mod:b"));
            assertTrue(memory.remember(id, "PluginA", "mod:c", "v3", 0, false));
            assertEquals(Optional.of("v3"), memory.recall(id, "PluginA", "mod:c"));

            assertFalse(memory.remember(id, "PluginA", "mod:a", "v1", -1, false));
            assertFalse(memory.remember(id, "PluginA", "mod:a", "v1", 31_536_001, false));
            assertTrue(memory.remember(id, "PluginA", "mod:c", "v3", 31_536_000, false));
            assertFalse(memory.remember(id, "PluginA", "mod:a", "x".repeat(513), 0, false));
            assertFalse(memory.remember(id, "PluginA", "Bad", "v", 0, false));
            assertFalse(memory.remember(id, "   ", "mod:d", "v", 0, false));
            assertFalse(memory.remember(id, null, "mod:d", "v", 0, false));
            assertFalse(memory.remember(id, "p".repeat(129), "mod:d", "v", 0, false));
            assertFalse(memory.remember(id, "PluginA", null, "v", 0, false));
            assertFalse(memory.remember(id, "PluginA", "mod:d", null, 0, false));
            assertFalse(memory.remember(null, "PluginA", "mod:d", "v", 0, false));
            assertTrue(memory.recall(id, "   ", "mod:a").isEmpty());
            assertTrue(memory.recall(id, "PluginA", "Bad").isEmpty());
            assertFalse(memory.forget(id, "PluginA", "Bad", false));

            assertTrue(memory.forget(id, "PluginB", "mod:b", false));
            assertTrue(memory.recall(id, "PluginB", "mod:b").isEmpty());
            assertFalse(memory.forget(id, "PluginB", "mod:b", false));
            assertTrue(memory.remember(id, "p".repeat(128), "mod:d", "v", 0, false));
            assertTrue(memory.recall(id, "p".repeat(128), "mod:d").isPresent());
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Cap", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, root, () -> now[0]);
            assertTrue(memory.recall(id, "PluginA", "mod:a").isEmpty());
            assertEquals(Optional.of("v3"), memory.recall(id, "PluginA", "mod:c"));
            assertTrue(memory.recall(id, "PluginB", "mod:b").isEmpty());
            assertEquals(Optional.of("v"),
                    memory.recall(id, "p".repeat(128), "mod:d"));
        }
    }

    @Test
    void loweringCapKeepsPersistedUnexpiredFactsAndUsesCapOnActiveMemory() throws Exception {
        Path file = directory.resolve("lower-cap.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000406");
        long now = System.currentTimeMillis();

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "LowerCap", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Lowered"))));
            CitizenMemory memory = new CitizenMemory(store, config(true, 2), () -> now);
            assertTrue(memory.remember(id, "Plugin", "mod:first", "one", 0, false));
            assertTrue(memory.remember(id, "Plugin", "mod:second", "two", 0, false));
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "LowerCap", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, config(true, 1), () -> now);
            assertEquals(Optional.of("one"), memory.recall(id, "Plugin", "mod:first"));
            assertTrue(memory.recall(id, "Plugin", "mod:second").isEmpty());
            assertFalse(memory.remember(id, "Plugin", "mod:third", "three", 0, false));
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "LowerCap", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, config(true, 2), () -> now);
            assertEquals(Optional.of("one"), memory.recall(id, "Plugin", "mod:first"));
            assertEquals(Optional.of("two"), memory.recall(id, "Plugin", "mod:second"));
        }
    }

    @Test
    void nullConfigurationRootUsesEnabledDefaults() throws Exception {
        Path file = directory.resolve("null-root.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000407");
        long now = System.currentTimeMillis();

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "NullRoot", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "NullRoot"))));
            CitizenMemory memory = new CitizenMemory(store, null, () -> now);
            assertTrue(memory.remember(id, "Plugin", "mod:fact", "value", 0, false));
            assertEquals(Optional.of("value"),
                    memory.recall(id, "Plugin", "mod:fact"));
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "NullRoot", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, null, () -> now);
            assertEquals(Optional.of("value"),
                    memory.recall(id, "Plugin", "mod:fact"));
        }
    }

    @Test
    void loadRemovesBulkStaleFactsWithoutBatchLimitFailure() throws Exception {
        Path file = directory.resolve("bulk-stale.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000408");
        long now = System.currentTimeMillis();
        CommentedConfigurationNode root = config(true, 8);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "BulkWorld", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Bulk"))));
            database.execute("""
                    WITH RECURSIVE seq(n) AS (
                        SELECT 1
                        UNION ALL
                        SELECT n + 1 FROM seq WHERE n < 5000
                    )
                    INSERT INTO citizens_memory_v1
                        (world, reset_id, id, player_key, fact_key, value, expires_at)
                    SELECT ?, ?, ?, 'Plugin', printf('mod:fact-%d', n), 'expired', ?
                    FROM seq
                    """, "BulkWorld", 1, id.toString(), now - 1_000L);
            database.execute("INSERT INTO citizens_memory_v1 "
                    + "(world, reset_id, id, player_key, fact_key, value, expires_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    "BulkWorld", 1, id.toString(), "Plugin", "mod:survivor", "alive", 0L);
            assertEquals(List.of(5001), await(database.queryAsync(
                    "SELECT COUNT(*) FROM citizens_memory_v1 WHERE world = ? AND reset_id = ?",
                    row -> row.getInt(1), "BulkWorld", 1)));

            assertEquals(List.of(citizen(id, "Bulk")), await(store.load()));
            assertEquals(List.of(1), await(database.queryAsync(
                    "SELECT COUNT(*) FROM citizens_memory_v1 WHERE world = ? AND reset_id = ?",
                    row -> row.getInt(1), "BulkWorld", 1)));

            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertEquals(Optional.of("alive"),
                    memory.recall(id, "Plugin", "mod:survivor"));
            assertTrue(memory.recall(id, "Plugin", "mod:fact-1").isEmpty());
        }
    }

    @Test
    void neverPersistsTemporaryFactsAndHonorsDisabledAndClampedSettings() throws Exception {
        Path file = directory.resolve("temporary.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000405");
        long now = System.currentTimeMillis();
        CommentedConfigurationNode root = config(true, 8);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Temp", 1);
            await(store.load());
            await(store.save(List.of(citizen(id, "Temporary"))));
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertTrue(memory.remember(id, "Plugin", "mod:temp", "session", 0, true));
            assertEquals(Optional.of("session"),
                    memory.recall(id, "Plugin", "mod:temp"));
            assertTrue(memory.remember(id, "Plugin", "mod:temp2", "gone", 0, true));
            assertTrue(memory.forget(id, "Plugin", "mod:temp2", true));
            assertTrue(memory.remember(id, "Plugin", "mod:keep", "kept", 0, false));
            assertTrue(memory.remember(id, "Plugin", "mod:keep", "temporary-override", 0, true));
            await(store.load());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Temp", 1);
            await(store.load());
            CitizenMemory memory = new CitizenMemory(store, root, () -> now);
            assertTrue(memory.recall(id, "Plugin", "mod:temp").isEmpty());
            assertTrue(memory.recall(id, "Plugin", "mod:temp2").isEmpty());
            assertTrue(memory.recall(id, "Plugin", "mod:keep").isEmpty());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Temp", 1);
            await(store.load());
            CitizenMemory disabled = new CitizenMemory(store, config(false, 8), () -> now);
            assertFalse(disabled.remember(id, "Plugin", "mod:any", "v", 0, false));
            assertTrue(disabled.recall(id, "Plugin", "mod:any").isEmpty());
            assertFalse(disabled.forget(id, "Plugin", "mod:any", false));

            CitizenMemory clamped = new CitizenMemory(store, config(true, 0), () -> now);
            assertTrue(clamped.remember(id, "Plugin", "mod:one", "v", 0, false));
            assertFalse(clamped.remember(id, "Plugin", "mod:two", "v", 0, false));
            await(store.load());
        }
    }

    private static CommentedConfigurationNode config(boolean enabled, int maxFactsPerCitizen) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("memory", "enabled").raw(enabled);
        root.node("memory", "maxFactsPerCitizen").raw(maxFactsPerCitizen);
        return root;
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 1.0f, 2.0f, 0, 0.5f);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
