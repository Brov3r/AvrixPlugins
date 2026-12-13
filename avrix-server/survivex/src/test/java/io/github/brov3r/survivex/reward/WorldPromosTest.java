package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPromosTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void insertPersistsParametersAcrossReopen() {
        Path file = directory.resolve("persist.db");
        SqliteDatabase first = open(file);
        new PromoRedemptions(first);
        WorldPromos promos = new WorldPromos(first);
        Instant expires = Instant.parse("2026-06-01T12:00:00Z");

        assertTrue(promos.insert(new PromoDefinition("ViP-2026", "permission",
                "survivex.vip", 3, 2, expires, 3600)));
        assertTrue(promos.insert(new PromoDefinition("NO-EXPIRY", "kit",
                "starter", 0, 1, null, 0)));
        first.close();

        SqliteDatabase reopened = open(file);
        new PromoRedemptions(reopened);
        Map<String, PromoCode> loaded = new WorldPromos(reopened).load();

        assertEquals(2, loaded.size());
        PromoCode code = loaded.get("vip-2026");
        assertNotNull(code);
        assertEquals("ViP-2026", code.configuredId());
        assertEquals(3, code.maxUses());
        assertEquals(2, code.maxUsesPerAccount());
        assertEquals(expires, code.availableUntil());
        assertNotNull(code.reward());

        PromoCode permanent = loaded.get("no-expiry");
        assertNotNull(permanent);
        assertNull(permanent.availableUntil());
        assertNotNull(permanent.reward());

        assertEquals("ViP-2026", text(reopened,
                "SELECT code FROM world_promos WHERE key = 'vip-2026'"));
        assertEquals(expires.toString(), text(reopened,
                "SELECT expires FROM world_promos WHERE key = 'vip-2026'"));
        assertEquals(3600, scalar(reopened,
                "SELECT grant_seconds FROM world_promos WHERE key = 'vip-2026'"));
        assertNull(text(reopened, "SELECT expires FROM world_promos WHERE key = 'no-expiry'"));
    }

    @Test
    void duplicateCanonicalIdsAreIgnoredInAnyCase() {
        SqliteDatabase database = open(directory.resolve("duplicates.db"));
        new PromoRedemptions(database);
        WorldPromos promos = new WorldPromos(database);

        assertTrue(promos.insert(definition("Again")));
        assertFalse(promos.insert(definition("AGAIN")));
        assertFalse(promos.insert(definition(" again ")));

        assertEquals(1, scalar(database, "SELECT COUNT(*) FROM world_promos"));
        assertEquals("Again", text(database, "SELECT code FROM world_promos"));
        assertEquals("again", text(database, "SELECT key FROM world_promos"));
    }

    @Test
    void identifierRedeemedFromConfigurationCannotBeStored() {
        SqliteDatabase database = open(directory.resolve("history.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode configured = configuredCode("HISTORY", 0, 1);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(configured, "PlayerOne", now).granted());

        WorldPromos promos = new WorldPromos(database);
        assertFalse(promos.insert(definition("history")));
        assertEquals(0, scalar(database, "SELECT COUNT(*) FROM world_promos"));
        assertEquals(1, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'history'"));
    }

    @Test
    void expiredRowsStayLoadedAndKeepTheirIdentifiersReserved() {
        SqliteDatabase database = open(directory.resolve("expired.db"));
        new PromoRedemptions(database);
        WorldPromos promos = new WorldPromos(database);
        Instant past = Instant.parse("2025-01-01T00:00:00Z");

        assertTrue(promos.insert(new PromoDefinition("OLD", "event", "OldEvent",
                0, 1, past, 0)));

        Map<String, PromoCode> loaded = promos.load();
        assertEquals(1, loaded.size());
        PromoCode code = loaded.get("old");
        assertNotNull(code);
        assertFalse(code.availableAt(Instant.parse("2026-01-01T00:00:00Z")));
        assertFalse(promos.insert(new PromoDefinition("old", "event", "NewEvent",
                0, 1, null, 0)));
        assertEquals(1, scalar(database, "SELECT COUNT(*) FROM world_promos"));
    }

    @Test
    void invalidStoredRowsAreSkipped() {
        SqliteDatabase database = open(directory.resolve("invalid.db"));
        new PromoRedemptions(database);
        WorldPromos promos = new WorldPromos(database);
        assertTrue(promos.insert(definition("GOOD")));

        insert(database, "bad-time", "BAD", "event", "Event", "not-a-time");
        insert(database, "bad-type", "BROKEN", "bogus", "value", null);

        Map<String, PromoCode> loaded = promos.load();
        assertEquals(1, loaded.size());
        assertTrue(loaded.containsKey("good"));
    }

    @Test
    void concurrentInsertsKeepExactlyOneRow() throws Exception {
        SqliteDatabase database = open(directory.resolve("race.db"));
        new PromoRedemptions(database);
        WorldPromos promos = new WorldPromos(database);

        List<Boolean> results = runConcurrently(16,
                index -> promos.insert(definition(index % 2 == 0 ? "RACE" : "Race")));

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, scalar(database, "SELECT COUNT(*) FROM world_promos"));
        Map<String, PromoCode> loaded = promos.load();
        assertEquals(1, loaded.size());
        assertNotNull(loaded.get("race"));
    }

    private static PromoDefinition definition(String code) {
        return new PromoDefinition(code, "event", "SurviveX_Test", 0, 1, null, 0);
    }

    private static PromoCode configuredCode(String id, int maxUses, int maxUsesPerAccount) {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("max-uses").raw(maxUses);
        node.node("max-uses-per-account").raw(maxUsesPerAccount);
        return PromoCode.parse(id, node);
    }

    private static void insert(SqliteDatabase database, String key, String code, String type,
                               String value, String expires) {
        database.execute("INSERT INTO world_promos(key, code, type, value, max_uses,"
                        + " per_account, expires, grant_seconds) VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
                key, code, type, value, 0, 1, expires, 0);
    }

    private static List<Boolean> runConcurrently(int workers, InsertTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < workers; index++) {
                int worker = index;
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.insert(worker);
                }));
            }
            start.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private static int scalar(SqliteDatabase database, String sql, Object... parameters) {
        List<Integer> rows = database.query(sql, row -> row.getInt(1), parameters);
        return rows.isEmpty() ? 0 : rows.getFirst();
    }

    private static String text(SqliteDatabase database, String sql, Object... parameters) {
        List<String> rows = database.query(sql, row -> row.getString(1), parameters);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    @FunctionalInterface
    private interface InsertTask {
        boolean insert(int worker) throws Exception;
    }
}
