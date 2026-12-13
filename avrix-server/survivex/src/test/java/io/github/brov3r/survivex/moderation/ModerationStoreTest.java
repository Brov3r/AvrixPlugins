package io.github.brov3r.survivex.moderation;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies persistence, expiration and jail return behavior of the moderation SQLite store.
 */
class ModerationStoreTest extends DatabaseTest {

    @Test
    void persistsWarningsAndPagesThemNewestFirst(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        ModerationStore store = new ModerationStore(open(file));

        long first = store.addWarning("Alice", "first reason", "Admin", 1_000L);
        long second = store.addWarning("alice", "second reason", "Moderator", 2_000L);
        long third = store.addWarning("ALICE", "third reason", "Console", 3_000L);
        long other = store.addWarning("Bob", "other reason", "Admin", 4_000L);

        ModerationStore reloaded = new ModerationStore(open(file));
        ModerationStore.WarningPage page = reloaded.warnings("aLiCe", 1, 2);
        assertEquals(3, page.total());
        assertEquals(2, page.pageCount());
        assertEquals(List.of(third, second), page.warnings().stream()
                .map(ModerationStore.Warning::id).toList());
        assertEquals("alice", page.warnings().getFirst().account());
        assertEquals(List.of(third, second, first), reloaded.warnings("alice", 1, 10).warnings().stream()
                .map(ModerationStore.Warning::id).toList());

        ModerationStore.WarningPage beyond = reloaded.warnings("alice", 3, 2);
        assertEquals(3, beyond.page());
        assertEquals(2, beyond.pageCount());
        assertEquals(0, beyond.warnings().size());

        Optional<ModerationStore.Warning> removed = reloaded.removeWarning(second);
        assertTrue(removed.isPresent());
        assertEquals("alice", removed.get().account());
        assertEquals("second reason", removed.get().reason());
        assertEquals(List.of(first, third), reloaded.warnings("alice", 1, 10).warnings().stream()
                .map(ModerationStore.Warning::id).sorted().toList());
        assertTrue(reloaded.removeWarning(second).isEmpty());
        assertTrue(reloaded.removeWarning(-1L).isEmpty());
        assertEquals(2, new ModerationStore(open(file)).warnings("alice", 1, 10).total());

        assertEquals(1, reloaded.warnings("Bob", 1, 10).total());
        assertEquals(other, reloaded.warnings("Bob", 1, 10).warnings().getFirst().id());
        assertEquals(0, reloaded.warnings("nobody", 1, 10).total());
    }

    @Test
    void persistsTimedFreezeAndPurgesItAtTheDeadline(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        long now = System.currentTimeMillis();
        long expiresAt = now + 60_000L;
        ModerationStore.Location anchor = new ModerationStore.Location(10.5D, 20.25D, 1.0D);
        ModerationStore store = new ModerationStore(open(file));
        store.saveRestriction(ModerationStore.Kind.FREEZE, "Alice", expiresAt, anchor, null);

        SqliteDatabase reopened = open(file);
        ModerationStore reloaded = new ModerationStore(reopened);
        Optional<ModerationStore.Sanction> stored = reloaded.restriction(ModerationStore.Kind.FREEZE, "alice");
        assertTrue(stored.isPresent());
        assertEquals(expiresAt, stored.get().expiresAt());
        assertEquals(anchor, stored.get().anchor());
        assertNull(stored.get().release());

        long changes = totalChanges(reopened);
        assertTrue(reloaded.purgeExpired(ModerationStore.Kind.FREEZE, now).isEmpty());
        assertEquals(changes, totalChanges(reopened));
        assertTrue(reloaded.restriction(ModerationStore.Kind.FREEZE, "alice").isPresent());
        assertEquals(1, reloaded.purgeExpired(ModerationStore.Kind.FREEZE, expiresAt).size());
        assertTrue(reloaded.restriction(ModerationStore.Kind.FREEZE, "alice").isEmpty());
        assertTrue(new ModerationStore(open(file)).restriction(ModerationStore.Kind.FREEZE, "alice").isEmpty());

        reloaded.saveRestriction(ModerationStore.Kind.FREEZE, "bob", Long.MAX_VALUE, anchor, null);
        assertTrue(reloaded.purgeExpired(ModerationStore.Kind.FREEZE, Long.MAX_VALUE - 1L).isEmpty());
        assertTrue(reloaded.restriction(ModerationStore.Kind.FREEZE, "bob").isPresent());
    }

    @Test
    void returnsJailedPlayerToTheStoredPointAfterExpiry(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        long now = System.currentTimeMillis();
        long expiresAt = now + 60_000L;
        ModerationStore.Location anchor = new ModerationStore.Location(100.0D, 200.0D, 0.0D);
        ModerationStore.Location release = new ModerationStore.Location(12.0D, 34.0D, 2.0D);
        ModerationStore store = new ModerationStore(open(file));
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", expiresAt, anchor, release);

        ModerationStore reloaded = new ModerationStore(open(file));
        assertEquals(release, reloaded.restriction(ModerationStore.Kind.JAIL, "bob")
                .orElseThrow().release());
        assertTrue(reloaded.purgeExpired(ModerationStore.Kind.JAIL, now).isEmpty());
        assertTrue(reloaded.pendingReturns().isEmpty());

        assertEquals(1, reloaded.purgeExpired(ModerationStore.Kind.JAIL, expiresAt).size());
        assertTrue(reloaded.restriction(ModerationStore.Kind.JAIL, "bob").isEmpty());
        assertEquals(release, reloaded.pendingReturns().get("bob"));
        assertEquals(Optional.of(release), reloaded.takeReturn("bob"));
        assertTrue(reloaded.takeReturn("bob").isEmpty());

        ModerationStore reconnected = new ModerationStore(open(file));
        assertTrue(reconnected.pendingReturns().isEmpty());
        assertTrue(reconnected.takeReturn("bob").isEmpty());
    }

    @Test
    void expiresOfflineJailOnStartupAndKeepsTheReturnPoint(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        long now = System.currentTimeMillis();
        ModerationStore.Location anchor = new ModerationStore.Location(50.0D, 60.0D, 0.0D);
        ModerationStore.Location release = new ModerationStore.Location(9.0D, 10.0D, 1.0D);
        ModerationStore store = new ModerationStore(open(file));
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", now - 1L, anchor, release);

        ModerationStore restarted = new ModerationStore(open(file));
        assertTrue(restarted.restriction(ModerationStore.Kind.JAIL, "bob").isEmpty());
        assertEquals(release, restarted.pendingReturns().get("bob"));
        assertEquals(Optional.of(release), restarted.takeReturn("bob"));
    }

    @Test
    void persistsPendingReturnForAnOfflinePlayer(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        ModerationStore.Location release = new ModerationStore.Location(5.0D, 6.0D, 0.0D);
        ModerationStore store = new ModerationStore(open(file));
        store.saveReturn("Carol", release);

        ModerationStore reloaded = new ModerationStore(open(file));
        assertEquals(Optional.of(release), reloaded.takeReturn("carol"));
        assertTrue(reloaded.takeReturn("carol").isEmpty());
    }

    @Test
    void persistsJailLocationAndKeepsRestrictionKindsIndependent(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        long now = System.currentTimeMillis();
        long expiresAt = now + 60_000L;
        ModerationStore.Location freezeAnchor = new ModerationStore.Location(1.0D, 2.0D, 0.0D);
        ModerationStore.Location jailAnchor = new ModerationStore.Location(30.0D, 40.0D, 1.0D);
        ModerationStore.Location release = new ModerationStore.Location(7.0D, 8.0D, 0.0D);
        ModerationStore store = new ModerationStore(open(file));
        store.saveJail(jailAnchor, 12.5D);
        store.saveRestriction(ModerationStore.Kind.FREEZE, "Alice", expiresAt, freezeAnchor, null);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Alice", expiresAt, jailAnchor, release);

        ModerationStore reloaded = new ModerationStore(open(file));
        assertEquals(Optional.of(jailAnchor), reloaded.jailLocation());
        assertEquals(12.5D, reloaded.jailRadius().orElseThrow(), 0.0001D);
        assertTrue(reloaded.restriction(ModerationStore.Kind.FREEZE, "alice").isPresent());
        assertTrue(reloaded.restriction(ModerationStore.Kind.JAIL, "alice").isPresent());

        assertTrue(reloaded.removeRestriction(ModerationStore.Kind.FREEZE, "ALICE").isPresent());
        assertTrue(reloaded.restriction(ModerationStore.Kind.FREEZE, "alice").isEmpty());
        assertTrue(reloaded.restriction(ModerationStore.Kind.JAIL, "alice").isPresent());
        assertTrue(reloaded.removeRestriction(ModerationStore.Kind.JAIL, "alice").isPresent());

        ModerationStore cleared = new ModerationStore(open(file));
        assertFalse(cleared.restriction(ModerationStore.Kind.FREEZE, "alice").isPresent());
        assertFalse(cleared.restriction(ModerationStore.Kind.JAIL, "alice").isPresent());
    }

    private static long totalChanges(final SqliteDatabase database) {
        return database.queryValue("SELECT total_changes()", Long.class).orElseThrow();
    }
}
