package io.github.brov3r.survivex.moderation;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the jail anchor a new character of a jailed account is placed at.
 * <p>
 * The anchor resolution is game independent, so every test uses the real SQLite moderation store and
 * a fixed clock instead of a running game or a player instance.
 */
class JailRespawnTest extends DatabaseTest {

    private static final long NOW = 1_700_000_000_000L;

    @Test
    @DisplayName("Places a new character at the configured jail anchor for permanent and timed sentences")
    void placesNewCharacterAtConfiguredAnchorForBothSanctionKinds(@TempDir final Path directory) {
        ModerationStore store = new ModerationStore(open(directory.resolve("moderation.sqlite")));
        ModerationService moderation = new ModerationService(store);
        ModerationStore.Location stored = new ModerationStore.Location(1.0D, 2.0D, 0.0D);
        ModerationStore.Location jail = new ModerationStore.Location(30.5D, 40.25D, 1.0D);
        ModerationStore.Location release = new ModerationStore.Location(7.0D, 8.0D, 2.0D);
        long expiresAt = NOW + 60_000L;
        store.saveJail(jail, 8.0D);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Permanent", Long.MAX_VALUE, stored, null);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Timed", expiresAt, stored, release);

        assertEquals(Optional.of(jail), moderation.activeJailAnchor("permanent", NOW));
        assertEquals(Optional.of(jail), moderation.activeJailAnchor("TIMED", NOW));

        ModerationStore.Sanction kept = store.restriction(ModerationStore.Kind.JAIL, "timed").orElseThrow();
        assertEquals(expiresAt, kept.expiresAt());
        assertEquals(release, kept.release());
        assertEquals(stored, kept.anchor());
    }

    @Test
    @DisplayName("Falls back to the anchor stored with the sentence when no jail location is configured")
    void fallsBackToTheStoredSentenceAnchor(@TempDir final Path directory) {
        ModerationStore store = new ModerationStore(open(directory.resolve("moderation.sqlite")));
        ModerationService moderation = new ModerationService(store);
        ModerationStore.Location stored = new ModerationStore.Location(3.0D, 4.0D, 1.0D);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", Long.MAX_VALUE, stored, null);

        assertTrue(moderation.jailLocation().isEmpty());
        assertEquals(Optional.of(stored), moderation.activeJailAnchor("bob", NOW));
    }

    @Test
    @DisplayName("Does not place a new character when the sentence has expired")
    void ignoresAnExpiredSentence(@TempDir final Path directory) {
        ModerationStore store = new ModerationStore(open(directory.resolve("moderation.sqlite")));
        ModerationService moderation = new ModerationService(store);
        ModerationStore.Location stored = new ModerationStore.Location(5.0D, 6.0D, 0.0D);
        store.saveJail(new ModerationStore.Location(50.0D, 60.0D, 0.0D), 8.0D);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", NOW - 1L, stored, null);

        assertTrue(moderation.activeJailAnchor("bob", NOW).isEmpty());
        assertEquals(NOW - 1L,
                store.restriction(ModerationStore.Kind.JAIL, "bob").orElseThrow().expiresAt());
    }

    @Test
    @DisplayName("Does not place a new character of an account without an active sentence")
    void ignoresAnotherAccount(@TempDir final Path directory) {
        ModerationStore store = new ModerationStore(open(directory.resolve("moderation.sqlite")));
        ModerationService moderation = new ModerationService(store);
        ModerationStore.Location stored = new ModerationStore.Location(9.0D, 10.0D, 0.0D);
        store.saveJail(new ModerationStore.Location(90.0D, 100.0D, 0.0D), 8.0D);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", Long.MAX_VALUE, stored, null);

        assertTrue(moderation.activeJailAnchor("Alice", NOW).isEmpty());
    }

    @Test
    @DisplayName("Returns the same anchor on every respawn and keeps the sentence untouched")
    void keepsAnchorAndSentenceAcrossRepeatedRespawns(@TempDir final Path directory) {
        SqliteDatabase database = open(directory.resolve("moderation.sqlite"));
        ModerationStore store = new ModerationStore(database);
        ModerationService moderation = new ModerationService(store);
        ModerationStore.Location stored = new ModerationStore.Location(11.0D, 12.0D, 0.0D);
        ModerationStore.Location jail = new ModerationStore.Location(110.5D, 120.5D, 1.0D);
        ModerationStore.Location release = new ModerationStore.Location(13.0D, 14.0D, 2.0D);
        long expiresAt = NOW + 60_000L;
        store.saveJail(jail, 8.0D);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", expiresAt, stored, release);
        long changes = totalChanges(database);

        Optional<ModerationStore.Location> first = moderation.activeJailAnchor("bob", NOW);
        assertEquals(Optional.of(jail), first);
        assertEquals(first, moderation.activeJailAnchor("Bob", NOW));
        assertEquals(first, moderation.activeJailAnchor("BOB", NOW + 1_000L));

        assertEquals(changes, totalChanges(database), "Resolving a respawn anchor must not write");
        ModerationStore.Sanction kept = store.restriction(ModerationStore.Kind.JAIL, "bob").orElseThrow();
        assertEquals(expiresAt, kept.expiresAt());
        assertEquals(release, kept.release());
        assertTrue(store.pendingReturns().isEmpty());
    }

    @Test
    @DisplayName("Places a new character at the new jail location after the jail location was replaced")
    void usesTheReplacedJailLocation(@TempDir final Path directory) {
        ModerationStore store = new ModerationStore(open(directory.resolve("moderation.sqlite")));
        ModerationService moderation = new ModerationService(store);
        ModerationStore.Location stored = new ModerationStore.Location(15.0D, 16.0D, 0.0D);
        ModerationStore.Location original = new ModerationStore.Location(150.5D, 160.5D, 0.0D);
        ModerationStore.Location updated = new ModerationStore.Location(170.5D, 180.5D, 1.0D);
        store.saveJail(original, 8.0D);
        store.saveRestriction(ModerationStore.Kind.JAIL, "Bob", Long.MAX_VALUE, stored, null);
        assertEquals(Optional.of(original), moderation.activeJailAnchor("bob", NOW));

        store.saveJail(updated, 12.0D);

        assertEquals(Optional.of(updated), moderation.activeJailAnchor("bob", NOW));
        assertEquals(Optional.of(updated), moderation.jailLocation());
    }

    private static long totalChanges(final SqliteDatabase database) {
        return database.queryValue("SELECT total_changes()", Long.class).orElseThrow();
    }
}
