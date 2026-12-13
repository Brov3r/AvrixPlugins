package io.github.brov3r.survivex.kit;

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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KitClaimsTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void cooldownBlocksUntilExactBoundary() {
        SqliteDatabase database = open(directory.resolve("cooldown.db"));
        KitClaims claims = new KitClaims(database);
        Kit kit = kit("starter", 60, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(kit, "PlayerOne", start).granted());

        KitClaims.Reservation blocked = claims.reserve(kit, "PlayerOne", start.plusSeconds(59));
        assertEquals(KitClaims.Status.COOLDOWN, blocked.status());
        assertEquals(1L, blocked.retryAfterSeconds());

        KitClaims.Reservation almostReady =
                claims.reserve(kit, "PlayerOne", start.plusSeconds(60).minusNanos(1));
        assertEquals(KitClaims.Status.COOLDOWN, almostReady.status());
        assertEquals(1L, almostReady.retryAfterSeconds());
        assertEquals(List.of(1), uses(database, "playerone", "starter"));

        assertTrue(claims.reserve(kit, "PlayerOne", start.plusSeconds(60)).granted());
    }

    @Test
    void maxUsesStopsClaimsAtLimit() {
        KitClaims claims = new KitClaims(open(directory.resolve("limited.db")));
        Kit kit = kit("limited", 0, 2);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(kit, "Player", start).granted());
        assertTrue(claims.reserve(kit, "Player", start.plusSeconds(1)).granted());

        KitClaims.Reservation exhausted = claims.reserve(kit, "Player", start.plusSeconds(2));
        assertEquals(KitClaims.Status.LIMIT, exhausted.status());
    }

    @Test
    void zeroMaxUsesAllowsRepeatedClaims() {
        KitClaims claims = new KitClaims(open(directory.resolve("unlimited.db")));
        Kit kit = kit("unlimited", 0, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        for (int index = 0; index < 5; index++) {
            assertTrue(claims.reserve(kit, "Player", start.plusSeconds(index)).granted());
        }

        assertEquals(5, claims.state("Player", "unlimited").uses());
    }

    @Test
    void claimsAreIsolatedByPlayerAndKit() {
        KitClaims claims = new KitClaims(open(directory.resolve("isolated.db")));
        Kit starter = kit("starter", 600, 0);
        Kit vip = kit("vip", 600, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(starter, "Alice", start).granted());
        assertTrue(claims.reserve(starter, "Bob", start).granted());
        assertTrue(claims.reserve(vip, "Alice", start).granted());

        assertEquals(1, claims.state("Alice", "starter").uses());
        assertEquals(1, claims.state("Bob", "starter").uses());
        assertEquals(1, claims.state("Alice", "vip").uses());
        assertEquals(KitClaims.Status.COOLDOWN,
                claims.reserve(starter, "Alice", start.plusSeconds(1)).status());
        assertEquals(KitClaims.Status.COOLDOWN,
                claims.reserve(starter, "Bob", start.plusSeconds(1)).status());
    }

    @Test
    void accountKeysFoldAsciiLettersOnly() {
        KitClaims claims = new KitClaims(open(directory.resolve("accounts.db")));
        Kit kit = kit("starter", 600, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(kit, "Élodie", start).granted());
        assertEquals(1, claims.state("ÉLODIE", "starter").uses());
        assertEquals(0, claims.state("élodie", "starter").uses());
    }

    @Test
    void claimsPersistAcrossReloadWithNormalizedUsername() {
        Path file = directory.resolve("persistent.db");
        SqliteDatabase first = open(file);
        KitClaims claims = new KitClaims(first);
        Kit kit = kit("starter", 300, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(kit, "  PlayerOne ", start).granted());
        first.close();

        SqliteDatabase reopened = open(file);
        KitClaims reloaded = new KitClaims(reopened);

        KitClaims.ClaimState saved = reloaded.state("playerone", "starter");
        assertEquals(1, saved.uses());
        assertEquals(start, saved.lastClaim());
        assertEquals(List.of(1), uses(reopened, "playerone", "starter"));
        assertEquals(KitClaims.Status.COOLDOWN,
                reloaded.reserve(kit, "PLAYERONE", start.plusSeconds(299)).status());
        assertTrue(reloaded.reserve(kit, "PlayerOne", start.plusSeconds(300)).granted());
    }

    @Test
    void releaseRestoresStateWhenNothingWasDelivered() {
        SqliteDatabase database = open(directory.resolve("released.db"));
        KitClaims claims = new KitClaims(database);
        Kit kit = kit("starter", 600, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00.123456789Z");

        KitClaims.Reservation reservation = claims.reserve(kit, "Alice", start);
        assertTrue(reservation.granted());

        claims.release(kit, "Alice", reservation);

        KitClaims.ClaimState restored = claims.state("Alice", "starter");
        assertEquals(0, restored.uses());
        assertNull(restored.lastClaim());
        assertFalse(hasRow(database, "alice", "starter"));
        assertTrue(claims.reserve(kit, "Alice", start).granted());
    }

    @Test
    void staleReleaseDoesNotUndoNewerClaim() {
        KitClaims claims = new KitClaims(open(directory.resolve("stale.db")));
        Kit kit = kit("free", 0, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        KitClaims.Reservation first = claims.reserve(kit, "Alice", start);
        KitClaims.Reservation second = claims.reserve(kit, "Alice", start.plusSeconds(1));
        assertTrue(first.granted());
        assertTrue(second.granted());

        claims.release(kit, "Alice", first);

        KitClaims.ClaimState state = claims.state("Alice", "free");
        assertEquals(2, state.uses());
        assertEquals(start.plusSeconds(1), state.lastClaim());
    }

    @Test
    void availabilityPreviewDoesNotReserveOrWrite() {
        SqliteDatabase database = open(directory.resolve("preview.db"));
        KitClaims claims = new KitClaims(database);
        Kit kit = kit("starter", 60, 1);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        KitClaims.Availability first = claims.availability(kit, "Alice", now);
        assertEquals(KitClaims.AvailabilityStatus.READY, first.status());
        assertEquals(0L, first.retryAfterSeconds());

        KitClaims.Availability second = claims.availability(kit, "Alice", now);
        assertEquals(KitClaims.AvailabilityStatus.READY, second.status());

        assertFalse(hasRow(database, "alice", "starter"));
        KitClaims.ClaimState state = claims.state("Alice", "starter");
        assertEquals(0, state.uses());
        assertNull(state.lastClaim());
    }

    @Test
    void availabilityIsIsolatedByAccount() {
        KitClaims claims = new KitClaims(open(directory.resolve("preview-isolation.db")));
        Kit starter = kit("starter", 600, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(starter, "Alice", start).granted());

        assertEquals(KitClaims.AvailabilityStatus.COOLDOWN,
                claims.availability(starter, "ALICE", start.plusSeconds(1)).status());
        assertEquals(KitClaims.AvailabilityStatus.READY,
                claims.availability(starter, "Bob", start.plusSeconds(1)).status());
    }

    @Test
    void availabilityPrioritizesLimitOverCooldown() {
        KitClaims claims = new KitClaims(open(directory.resolve("preview-limit.db")));
        Kit kit = kit("limited", 600, 1);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(kit, "Alice", start).granted());

        KitClaims.Availability availability = claims.availability(kit, "Alice", start.plusSeconds(1));
        assertEquals(KitClaims.AvailabilityStatus.LIMIT, availability.status());
        assertEquals(0L, availability.retryAfterSeconds());
        assertEquals(KitClaims.Status.LIMIT,
                claims.reserve(kit, "Alice", start.plusSeconds(1)).status());
    }

    @Test
    void availabilityCooldownBoundaryMatchesReserve() {
        KitClaims claims = new KitClaims(open(directory.resolve("preview-boundary.db")));
        Kit kit = kit("starter", 60, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(kit, "Alice", start).granted());

        KitClaims.Availability almost =
                claims.availability(kit, "Alice", start.plusSeconds(60).minusNanos(1));
        assertEquals(KitClaims.AvailabilityStatus.COOLDOWN, almost.status());
        assertEquals(1L, almost.retryAfterSeconds());

        KitClaims.Availability ready = claims.availability(kit, "Alice", start.plusSeconds(60));
        assertEquals(KitClaims.AvailabilityStatus.READY, ready.status());
        assertEquals(0L, ready.retryAfterSeconds());
    }

    @Test
    void accountSnapshotLoadsAllKitsForListing() {
        KitClaims claims = new KitClaims(open(directory.resolve("snapshot.db")));
        Kit starter = kit("starter", 0, 0);
        Kit vip = kit("vip", 600, 0);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(claims.reserve(starter, "Alice", start).granted());
        assertTrue(claims.reserve(vip, "Alice", start).granted());
        assertTrue(claims.reserve(starter, "Bob", start).granted());

        Map<String, KitClaims.ClaimState> alice = claims.states("ALICE");
        assertEquals(2, alice.size());
        assertEquals(1, alice.get("starter").uses());
        assertEquals(1, alice.get("vip").uses());
        assertEquals(KitClaims.AvailabilityStatus.COOLDOWN,
                claims.availability(vip, alice.get("vip"), start.plusSeconds(1)).status());

        Map<String, KitClaims.ClaimState> bob = claims.states("Bob");
        assertEquals(1, bob.size());
        assertTrue(bob.containsKey("starter"));
        assertFalse(bob.containsKey("vip"));
    }

    @Test
    void availabilityWindowIncludesStartAndExcludesEnd() {
        CommentedConfigurationNode node = kitNode("Base.Apple", 1);
        node.node("available-from").raw("2026-01-01T00:00:00Z");
        node.node("available-until").raw("2026-01-02T00:00:00Z");
        Kit kit = Kit.parse("event", node);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Instant end = Instant.parse("2026-01-02T00:00:00Z");

        assertTrue(kit.availableAt(start));
        assertTrue(kit.availableAt(end.minusNanos(1)));
        assertFalse(kit.availableAt(start.minusNanos(1)));
        assertFalse(kit.availableAt(end));
    }

    @Test
    void malformedPermissionIsRejectedInsteadOfBecomingPublic() {
        CommentedConfigurationNode blank = kitNode("Base.Apple", 1);
        blank.node("permission").raw("   ");
        assertThrows(IllegalArgumentException.class, () -> Kit.parse("blank", blank));

        CommentedConfigurationNode internal = kitNode("Base.Apple", 1);
        internal.node("permission").raw("survivex kit vip");
        assertThrows(IllegalArgumentException.class, () -> Kit.parse("internal", internal));

        CommentedConfigurationNode publicKit = kitNode("Base.Apple", 1);
        publicKit.node("permission").raw("");
        assertTrue(Kit.parse("public", publicKit).permission().isEmpty());
    }

    @Test
    void itemTotalCannotExceedOneHundred() {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("items", "Base.Apple").raw(60);
        node.node("items", "Base.Bandage").raw(41);
        assertThrows(IllegalArgumentException.class, () -> Kit.parse("oversized", node));
    }

    @Test
    void invalidTimeWindowsAreRejected() {
        CommentedConfigurationNode reversed = kitNode("Base.Apple", 1);
        reversed.node("available-from").raw("2026-01-02T00:00:00Z");
        reversed.node("available-until").raw("2026-01-01T00:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> Kit.parse("reversed", reversed));

        CommentedConfigurationNode empty = kitNode("Base.Apple", 1);
        empty.node("available-from").raw("2026-01-01T00:00:00Z");
        empty.node("available-until").raw("2026-01-01T00:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> Kit.parse("empty", empty));

        CommentedConfigurationNode malformed = kitNode("Base.Apple", 1);
        malformed.node("available-from").raw("tomorrow");
        assertThrows(IllegalArgumentException.class, () -> Kit.parse("malformed", malformed));
    }

    private static List<Integer> uses(SqliteDatabase database, String account, String kit) {
        return database.query("SELECT uses FROM kit_claims WHERE account = ? AND kit = ?",
                row -> row.getInt(1), account, kit);
    }

    private static boolean hasRow(SqliteDatabase database, String account, String kit) {
        return !database.query("SELECT 1 FROM kit_claims WHERE account = ? AND kit = ?",
                row -> 1, account, kit).isEmpty();
    }

    private static Kit kit(String id, int cooldownSeconds, int maxUses) {
        CommentedConfigurationNode node = kitNode("Base.Apple", 1);
        node.node("cooldown-seconds").raw(cooldownSeconds);
        node.node("max-uses").raw(maxUses);
        return Kit.parse(id, node);
    }

    private static CommentedConfigurationNode kitNode(String type, int count) {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("cooldown-seconds").raw(0);
        node.node("max-uses").raw(0);
        node.node("items", type).raw(count);
        return node;
    }
}
