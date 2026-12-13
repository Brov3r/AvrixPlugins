package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromoManagementTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void disabledCodePersistsAndIsNeverConsumed() {
        Path file = directory.resolve("disabled.db");
        SqliteDatabase first = open(file);
        PromoRedemptions redemptions = new PromoRedemptions(first);
        PromoCode code = code("DISABLED", 0, 5);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(code, "PlayerOne", start).granted());
        assertTrue(redemptions.disable("DISABLED", start.plusSeconds(1)));
        assertFalse(redemptions.disable("disabled", start.plusSeconds(2)));
        long changes = totalChanges(first);

        assertEquals(PromoRedemptions.Status.DISABLED,
                redemptions.reserve(code, "PlayerTwo", start.plusSeconds(3)).status());
        assertEquals(changes, totalChanges(first),
                "A disabled code must not write counters or redemption rows");
        first.close();

        SqliteDatabase reopened = open(file);
        PromoRedemptions reloaded = new PromoRedemptions(reopened);
        assertTrue(reloaded.disabled("disabled"), "The disabled marker did not survive a reopen");
        assertEquals(PromoRedemptions.Status.DISABLED,
                reloaded.reserve(code, "PlayerThree", start.plusSeconds(4)).status());
        assertEquals(1, reloaded.stats("disabled").uses(),
                "Disabling must keep the previous counters");
    }

    @Test
    void pageUsagesReadCountersAndDisabledStateTogether() {
        SqliteDatabase database = open(directory.resolve("usages.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode active = code("ACTIVE", 5, 2);
        PromoCode disabled = code("DISABLED", 5, 1);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(active, "PlayerOne", start).granted());
        assertTrue(redemptions.reserve(active, "PlayerOne", start.plusSeconds(1)).granted());
        assertTrue(redemptions.reserve(disabled, "PlayerOne", start.plusSeconds(2)).granted());
        assertTrue(redemptions.disable("disabled", start.plusSeconds(3)));

        Map<String, PromoRedemptions.Usage> usages =
                redemptions.usages(List.of("ACTIVE", "disabled", "MISSING"));

        assertEquals(2, usages.get("active").uses());
        assertFalse(usages.get("active").disabled());
        assertEquals(1, usages.get("disabled").uses());
        assertTrue(usages.get("disabled").disabled());
        assertEquals(0, usages.get("missing").uses());
        assertFalse(usages.get("missing").disabled());
    }

    @Test
    void historyKeepsPreviousCountersAndActorTimesAfterDisable() {
        SqliteDatabase database = open(directory.resolve("history.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("HISTORY", 0, 5);
        Instant first = Instant.parse("2026-01-01T00:00:00Z");
        Instant second = first.plusSeconds(60);
        Instant third = first.plusSeconds(120);

        assertTrue(redemptions.reserve(code, "Alice", first).granted());
        assertTrue(redemptions.reserve(code, "Bob", second).granted());
        assertTrue(redemptions.reserve(code, "Alice", third).granted());

        PromoRedemptions.Stats stats = redemptions.stats("hISTORY");
        assertEquals(3, stats.uses());
        assertEquals(2, stats.accounts());
        assertEquals(3, stats.entries());
        assertEquals(Long.valueOf(third.toEpochMilli()), stats.lastReservedAt());

        PromoRedemptions.History newest = redemptions.history("history", 2, 0);
        assertEquals(2, newest.entries().size());
        assertEquals("alice", newest.entries().get(0).account());
        assertEquals(third.toEpochMilli(), newest.entries().get(0).reservedAt());
        assertEquals("bob", newest.entries().get(1).account());
        assertEquals(second.toEpochMilli(), newest.entries().get(1).reservedAt());

        PromoRedemptions.History oldest = redemptions.history("history", 2, 2);
        assertEquals(1, oldest.entries().size());
        assertEquals("alice", oldest.entries().getFirst().account());
        assertEquals(first.toEpochMilli(), oldest.entries().getFirst().reservedAt());

        assertTrue(redemptions.disable("history", third.plusSeconds(1)));
        assertEquals(stats, redemptions.stats("history"),
                "Disabling must not change the stored counters");
        assertEquals(3, redemptions.history("history", 10, 0).entries().size());
    }

    @Test
    void releaseRemovesExactlyTheFailedReservationFromHistory() {
        SqliteDatabase database = open(directory.resolve("release-history.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("RELEASE", 0, 3);
        Instant first = Instant.parse("2026-01-01T00:00:00Z");
        Instant second = first.plusSeconds(60);

        PromoRedemptions.Reservation failed = redemptions.reserve(code, "PlayerOne", first);
        PromoRedemptions.Reservation kept = redemptions.reserve(code, "PlayerTwo", second);
        assertTrue(failed.granted());
        assertTrue(kept.granted());

        redemptions.release(code, "PlayerOne", failed);
        PromoRedemptions.History history = redemptions.history("release", 10, 0);
        assertEquals(1, history.stats().uses());
        assertEquals(1, history.stats().entries());
        assertEquals(1, history.entries().size());
        assertEquals("playertwo", history.entries().getFirst().account());
        assertEquals(second.toEpochMilli(), history.entries().getFirst().reservedAt());
        assertEquals(history.entries(), redemptions.entries("release", 10, 0),
                "The entries-only read must return the same page");

        redemptions.release(code, "PlayerOne", failed);
        assertEquals(history.stats(), redemptions.stats("release"),
                "A repeated release must not remove another reservation");
    }

    @Test
    void disabledIdentifierCannotBeReusedByWorldInsert() {
        Path file = directory.resolve("reuse.db");
        SqliteDatabase first = open(file);
        PromoRedemptions redemptions = new PromoRedemptions(first);
        WorldPromos promos = new WorldPromos(first);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.disable("CONFIGURED", now));
        assertFalse(promos.insert(definition("CONFIGURED")),
                "A disabled configured code must stay reserved");
        assertEquals(0, scalar(first, "SELECT COUNT(*) FROM world_promos"));
        first.close();

        SqliteDatabase reopened = open(file);
        PromoRedemptions reloaded = new PromoRedemptions(reopened);
        WorldPromos reloadedPromos = new WorldPromos(reopened);
        assertFalse(reloadedPromos.insert(definition("configured")),
                "A disabled code must stay reserved after a restart");
        assertEquals(0, scalar(reopened, "SELECT COUNT(*) FROM world_promos"));
        assertTrue(reloaded.disabled("configured"));
    }

    @Test
    void historyPageIsServedByTheCodeTimeIndex() {
        SqliteDatabase database = open(directory.resolve("plan.db"));
        new PromoRedemptions(database);

        List<String> plan = database.query("EXPLAIN QUERY PLAN SELECT account, reserved_at"
                        + " FROM promo_redemptions WHERE code = ?"
                        + " ORDER BY reserved_at DESC, id DESC LIMIT ? OFFSET ?",
                row -> row.getString(4), "code", 10, 0);

        assertTrue(plan.stream().anyMatch(detail -> detail.contains("promo_redemptions_code_time")),
                () -> "The history page does not use its index: " + plan);
        assertTrue(plan.stream().noneMatch(detail -> detail.contains("SCAN promo_redemptions")),
                () -> "The history page scans the redemption log: " + plan);
    }

    @Test
    void parsedDefinitionsExposeRewardDetailsForAdminInfo() {
        PromoCode kit = new PromoDefinition("KIT", "kit", "starter", 0, 1, null, 0).toPromoCode();
        assertEquals("kit", kit.rewardType());
        assertEquals("starter", kit.rewardValue());
        assertEquals(0, kit.rewardDurationSeconds());

        PromoCode permission = new PromoDefinition("PERMISSION", "permission", "survivex.vip",
                5, 2, null, 3600).toPromoCode();
        assertEquals("permission", permission.rewardType());
        assertEquals("survivex.vip", permission.rewardValue());
        assertEquals(3600, permission.rewardDurationSeconds());

        PromoCode event = new PromoDefinition("EVENT", "event", "SurviveX_Test",
                0, 1, null, 0).toPromoCode();
        assertNull(event.rewardType());
        assertNull(event.rewardValue());
        assertEquals("SurviveX_Test", event.event());
    }

    @Test
    void unknownCodeStatsAreEmpty() {
        PromoRedemptions redemptions = new PromoRedemptions(open(directory.resolve("empty.db")));

        PromoRedemptions.Stats stats = redemptions.stats("UNKNOWN");

        assertEquals(0, stats.uses());
        assertEquals(0, stats.accounts());
        assertEquals(0, stats.entries());
        assertNull(stats.lastReservedAt());
    }

    private static PromoCode code(String id, int maxUses, int maxUsesPerAccount) {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("max-uses").raw(maxUses);
        node.node("max-uses-per-account").raw(maxUsesPerAccount);
        return PromoCode.parse(id, node);
    }

    private static PromoDefinition definition(String code) {
        return new PromoDefinition(code, "event", "SurviveX_Test", 0, 1, null, 0);
    }

    private static long totalChanges(SqliteDatabase database) {
        return database.query("SELECT total_changes()", row -> row.getLong(1)).getFirst();
    }

    private static int scalar(SqliteDatabase database, String sql, Object... parameters) {
        List<Integer> rows = database.query(sql, row -> row.getInt(1), parameters);
        return rows.isEmpty() ? 0 : rows.getFirst();
    }
}
