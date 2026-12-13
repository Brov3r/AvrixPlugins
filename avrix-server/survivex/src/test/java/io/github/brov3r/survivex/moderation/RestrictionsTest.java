package io.github.brov3r.survivex.moderation;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import io.github.brov3r.survivex.player.Accounts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RestrictionsTest extends DatabaseTest {

    @Test
    void persistsChannelsIndependentlyAndKeepsOtherEntries(@TempDir final Path directory) {
        Path file = directory.resolve("restrictions.sqlite");
        SqliteDatabase database = open(file);
        Restrictions restrictions = new Restrictions(database);
        insertRow(database, "other", "kept", 42L);

        long permanent = Long.MAX_VALUE;
        assertTrue(restrictions.set("Alice", true, permanent));
        assertTrue(restrictions.set(" alice ", false, permanent - 1));
        assertTrue(restrictions.active("ALICE", true, 1_000L));
        assertTrue(restrictions.active("aLiCe", false, 1_000L));

        Restrictions reloaded = new Restrictions(open(file));
        assertTrue(reloaded.active("alice", true, 1_000L));
        assertTrue(reloaded.active("alice", false, 1_000L));
        assertTrue(reloaded.remove("ALICE", true));
        assertFalse(reloaded.active("alice", true, 1_000L));
        assertTrue(reloaded.active("alice", false, 1_000L));
        assertEquals(permanent - 1, deadline(database, "text", "alice").longValue());
        assertEquals(42L, deadline(database, "other", "kept").longValue());

        Restrictions afterRestart = new Restrictions(open(file));
        assertFalse(afterRestart.active("alice", true, 1_000L));
        assertTrue(afterRestart.active("alice", false, 1_000L));
    }

    @Test
    void treatsStoredDeadlineAsAnExclusiveBoundary(@TempDir final Path directory) {
        SqliteDatabase database = open(directory.resolve("restrictions.sqlite"));
        Restrictions restrictions = new Restrictions(database);
        long now = 1_000_000L;

        assertTrue(restrictions.set("bob", false, now + 1));
        assertFalse(restrictions.set("bob", false, now + 1));
        assertTrue(restrictions.active("bob", false, now));
        assertFalse(restrictions.active("bob", false, now + 1));
        assertFalse(restrictions.active("bob", false, now + 2));

        assertTrue(restrictions.set("bob", true, Long.MAX_VALUE));
        assertTrue(restrictions.active("bob", true, Long.MAX_VALUE - 1));
        assertFalse(restrictions.active("bob", true, Long.MAX_VALUE));
        assertTrue(restrictions.active("bob", false, now));

        database.close();
        assertTrue(restrictions.active("bob", false, now));
        restrictions.purgeExpired(now);
        assertFalse(restrictions.active("nobody", false, now));
        assertFalse(restrictions.active("   ", false, now));
        assertFalse(restrictions.set(null, false, now));
        assertFalse(restrictions.remove("nobody", false));
    }

    @Test
    void removesExpiredEntriesOnStartupWithoutRepeatedWrites(@TempDir final Path directory) {
        Path file = directory.resolve("restrictions.sqlite");
        SqliteDatabase database = open(file);
        new Restrictions(database);
        long now = System.currentTimeMillis();
        long expired = now - 86_400_000L;
        insertRow(database, "voice", "gone", expired);
        insertRow(database, "voice", "kept", Long.MAX_VALUE);
        insertRow(database, "text", "gone", expired);
        insertRow(database, "other", "kept", 42L);

        Restrictions restrictions = new Restrictions(database);
        assertFalse(restrictions.active("gone", true, now));
        assertFalse(restrictions.active("gone", false, now));
        assertTrue(restrictions.active("kept", true, now));

        assertNull(deadline(database, "voice", "gone"));
        assertNull(deadline(database, "text", "gone"));
        assertEquals(Long.MAX_VALUE, deadline(database, "voice", "kept").longValue());
        assertEquals(42L, deadline(database, "other", "kept").longValue());

        long changes = totalChanges(database);
        restrictions.purgeExpired(System.currentTimeMillis());
        assertEquals(changes, totalChanges(database));

        assertTrue(restrictions.set("late", true, System.currentTimeMillis() - 1));
        long beforePurge = totalChanges(database);
        restrictions.purgeExpired(System.currentTimeMillis());
        assertTrue(totalChanges(database) > beforePurge);
        assertFalse(restrictions.active("late", true, System.currentTimeMillis()));
    }

    @Test
    void keepsCommittedEntriesWhenAWriteFails(@TempDir final Path directory) {
        Path file = directory.resolve("restrictions.sqlite");
        SqliteDatabase database = open(file);
        Restrictions restrictions = new Restrictions(database);
        assertTrue(restrictions.set("alice", false, Long.MAX_VALUE));

        database.execute("CREATE TRIGGER reject_bob BEFORE INSERT ON restrictions "
                + "WHEN NEW.account = 'bob' BEGIN SELECT RAISE(ABORT, 'blocked'); END");
        assertThrows(RuntimeException.class, () -> restrictions.set("bob", false, Long.MAX_VALUE));
        assertTrue(restrictions.active("alice", false, 0L));
        assertFalse(restrictions.active("bob", false, 0L));
        assertNull(deadline(database, "text", "bob"));
        assertEquals(Long.MAX_VALUE, deadline(database, "text", "alice").longValue());

        database.execute("CREATE TRIGGER reject_delete BEFORE DELETE ON restrictions "
                + "BEGIN SELECT RAISE(ABORT, 'blocked'); END");
        assertThrows(RuntimeException.class, () -> restrictions.remove("alice", false));
        assertTrue(restrictions.active("alice", false, 0L));
        assertEquals(Long.MAX_VALUE, deadline(database, "text", "alice").longValue());
    }

    @Test
    void foldsOnlyAsciiLettersInAccountKeys(@TempDir final Path directory) {
        Path file = directory.resolve("restrictions.sqlite");
        SqliteDatabase database = open(file);
        Restrictions restrictions = new Restrictions(database);

        assertTrue(restrictions.set("ALICE", false, Long.MAX_VALUE));
        assertTrue(restrictions.active("alice", false, 0L));

        assertTrue(restrictions.set(" ÉLODIE ", false, Long.MAX_VALUE));
        assertTrue(restrictions.active("Élodie", false, 0L));
        assertFalse(restrictions.active("élodie", false, 0L));

        assertTrue(restrictions.set("élodie", false, Long.MAX_VALUE));
        assertTrue(restrictions.active("élodie", false, 0L));
        assertTrue(restrictions.active("ÉLODIE", false, 0L));

        Restrictions reloaded = new Restrictions(open(file));
        assertTrue(reloaded.active("Élodie", false, 0L));
        assertTrue(reloaded.active("élodie", false, 0L));
        assertTrue(reloaded.active("alice", false, 0L));
        assertEquals(Long.MAX_VALUE, deadline(database, "text", "Élodie").longValue());
        assertEquals(Long.MAX_VALUE, deadline(database, "text", "élodie").longValue());

        assertEquals("Élodie", Accounts.key(" ÉLODIE "));
        assertEquals("élodie", Accounts.key("élodie"));
        assertNotEquals(Accounts.key("Élodie"), Accounts.key("élodie"));
        assertNull(Accounts.key("   "));
        assertNull(Accounts.key(null));
    }

    @Test
    void normalizesUsernamesWithRootLocale(@TempDir final Path directory) {
        Path file = directory.resolve("restrictions.sqlite");
        SqliteDatabase database = open(file);
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            Restrictions restrictions = new Restrictions(database);
            assertTrue(restrictions.set("TITLE", false, Long.MAX_VALUE));
            assertTrue(restrictions.active("title", false, 0L));
            assertTrue(restrictions.active(" TiTlE ", false, 0L));
            assertFalse(restrictions.active("t\u0131tle", false, 0L));

            assertEquals(Long.MAX_VALUE, deadline(database, "text", "title").longValue());
        } finally {
            Locale.setDefault(previous);
        }
    }

    private static void insertRow(final SqliteDatabase database, final String channel,
                                  final String account, final long expiresAt) {
        database.execute("INSERT INTO restrictions (channel, account, expires_at) VALUES (?, ?, ?)",
                channel, account, expiresAt);
    }

    private static Long deadline(final SqliteDatabase database, final String channel, final String account) {
        List<Long> rows = database.query(
                "SELECT expires_at FROM restrictions WHERE channel = ? AND account = ?",
                row -> row.getLong(1), channel, account);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static long totalChanges(final SqliteDatabase database) {
        return database.query("SELECT total_changes()", row -> row.getLong(1)).getFirst();
    }
}
