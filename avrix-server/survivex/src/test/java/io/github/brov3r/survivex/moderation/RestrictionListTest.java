package io.github.brov3r.survivex.moderation;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the paged listing of stored voice and text chat restrictions.
 */
class RestrictionListTest extends DatabaseTest {

    @Test
    void listsOneChannelInAccountOrderWithinThePageLimit(@TempDir final Path directory) {
        SqliteDatabase database = open(directory.resolve("restrictions.sqlite"));
        Restrictions restrictions = new Restrictions(database);
        long now = System.currentTimeMillis();
        for (String name : List.of("Gina", "alan", "Carl", "frank", "Bob", "Dora", "erin")) {
            assertTrue(restrictions.set(name, true, now + 60_000L));
        }
        assertTrue(restrictions.set("Text-only", false, now + 60_000L));

        Restrictions.RestrictionPage first = restrictions.restrictionPage(true, 1, 5, now);
        assertEquals(1, first.page());
        assertTrue(first.more(), "More than five entries must report a following page");
        assertEquals(List.of("alan", "bob", "carl", "dora", "erin"), accounts(first));
        assertTrue(first.entries().stream().allMatch(entry -> entry.expiresAt() == now + 60_000L));

        Restrictions.RestrictionPage second = restrictions.restrictionPage(true, 2, 5, now);
        assertEquals(2, second.page());
        assertFalse(second.more());
        assertEquals(List.of("frank", "gina"), accounts(second));

        Restrictions.RestrictionPage beyond = restrictions.restrictionPage(true, 3, 5, now);
        assertFalse(beyond.more());
        assertTrue(beyond.entries().isEmpty());

        Restrictions.RestrictionPage text = restrictions.restrictionPage(false, 1, 5, now);
        assertEquals(List.of("text-only"), accounts(text));
    }

    @Test
    void reportsNoFurtherPageAtTheExactPageBoundary(@TempDir final Path directory) {
        Restrictions restrictions = new Restrictions(open(directory.resolve("restrictions.sqlite")));
        long now = System.currentTimeMillis();
        for (int index = 0; index < 5; index++) {
            assertTrue(restrictions.set("user" + index, false, now + 60_000L));
        }

        Restrictions.RestrictionPage full = restrictions.restrictionPage(false, 1, 5, now);
        assertEquals(5, full.entries().size());
        assertFalse(full.more(), "A page filled exactly must not report a following page");

        assertTrue(restrictions.set("user5", false, now + 60_000L));
        Restrictions.RestrictionPage withExtra = restrictions.restrictionPage(false, 1, 5, now);
        assertEquals(5, withExtra.entries().size());
        assertTrue(withExtra.more(), "A sixth entry must report a following page");
        assertEquals(List.of("user5"), accounts(restrictions.restrictionPage(false, 2, 5, now)));
        assertTrue(restrictions.restrictionPage(false, 3, 5, now).entries().isEmpty());
    }

    @Test
    void excludesExpiredRestrictionsAndKeepsPermanentOnes(@TempDir final Path directory) {
        Restrictions restrictions = new Restrictions(open(directory.resolve("restrictions.sqlite")));
        long now = System.currentTimeMillis();
        long future = now + 120_000L;
        assertTrue(restrictions.set("expired", false, now - 1L));
        assertTrue(restrictions.set("future", false, future));
        assertTrue(restrictions.set("permanent", false, SanctionDuration.PERMANENT_EXPIRY));

        Restrictions.RestrictionPage page = restrictions.restrictionPage(false, 1, 5, now);
        assertEquals(List.of("future", "permanent"), accounts(page));
        assertEquals(future, page.entries().getFirst().expiresAt());
        assertEquals(SanctionDuration.PERMANENT_EXPIRY, page.entries().getLast().expiresAt());
        assertFalse(page.more());
    }

    @Test
    void returnsAnEmptyPageForAnOversizedPageNumber(@TempDir final Path directory) {
        Restrictions restrictions = new Restrictions(open(directory.resolve("restrictions.sqlite")));
        long now = System.currentTimeMillis();
        assertTrue(restrictions.set("alice", false, now + 60_000L));

        Restrictions.RestrictionPage page = restrictions.restrictionPage(false, Integer.MAX_VALUE, 5, now);
        assertEquals(Integer.MAX_VALUE, page.page());
        assertFalse(page.more());
        assertTrue(page.entries().isEmpty());
    }

    private static List<String> accounts(final Restrictions.RestrictionPage page) {
        return page.entries().stream().map(Restrictions.Restriction::account).toList();
    }
}
