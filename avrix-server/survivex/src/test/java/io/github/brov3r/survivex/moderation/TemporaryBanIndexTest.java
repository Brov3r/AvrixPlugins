package io.github.brov3r.survivex.moderation;

import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the stored index of temporary bans used by the ban list.
 */
class TemporaryBanIndexTest extends DatabaseTest {

    @Test
    void listsIndexedBansInAccountOrderWithPageLimit(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        ModerationStore store = new ModerationStore(open(file));
        long now = System.currentTimeMillis();
        store.saveTemporaryBan("Gina", now + 60_000L);
        store.saveTemporaryBan("alan", now + 30_000L);
        store.saveTemporaryBan("bob", now + 180_000L);

        ModerationStore.TemporaryBanPage first = store.temporaryBans(1, 2, now);
        assertEquals(1, first.page());
        assertTrue(first.more(), "A third ban must report a following page");
        assertEquals(List.of("alan", "bob"), accounts(first));
        assertEquals(now + 30_000L, first.bans().getFirst().expiresAt());

        ModerationStore.TemporaryBanPage second = store.temporaryBans(2, 2, now);
        assertEquals(2, second.page());
        assertFalse(second.more());
        assertEquals(List.of("gina"), accounts(second));

        ModerationStore.TemporaryBanPage beyond = store.temporaryBans(3, 2, now);
        assertFalse(beyond.more());
        assertTrue(beyond.bans().isEmpty());

        ModerationStore.TemporaryBanPage full = store.temporaryBans(1, 3, now);
        assertEquals(3, full.bans().size());
        assertFalse(full.more(), "A page filled exactly must not report a following page");
    }

    @Test
    void ignoresExpiredBansAndKeepsTheIndexAcrossRestart(@TempDir final Path directory) {
        Path file = directory.resolve("moderation.sqlite");
        long now = System.currentTimeMillis();
        ModerationStore store = new ModerationStore(open(file));
        store.saveTemporaryBan("expired", now - 1L);
        store.saveTemporaryBan("kept", now + 60_000L);

        assertEquals(List.of("kept"), accounts(store.temporaryBans(1, 5, now)));

        ModerationStore reloaded = new ModerationStore(open(file));
        ModerationStore.TemporaryBanPage page = reloaded.temporaryBans(1, 5, now);
        assertEquals(List.of("kept"), accounts(page));
        assertEquals(now + 60_000L, page.bans().getFirst().expiresAt());
        assertEquals(List.of("kept"), accounts(reloaded.temporaryBans(1, 5, 0L)),
                "A restart must drop expired index rows instead of keeping them forever");

        reloaded.removeTemporaryBan(" KEPT ");
        assertTrue(reloaded.temporaryBans(1, 5, now).bans().isEmpty());
        assertTrue(new ModerationStore(open(file)).temporaryBans(1, 5, now).bans().isEmpty());
    }

    @Test
    void refreshesAnExistingIndexedBan(@TempDir final Path directory) {
        ModerationStore store = new ModerationStore(open(directory.resolve("moderation.sqlite")));
        long now = System.currentTimeMillis();
        store.saveTemporaryBan("alice", now + 60_000L);
        store.saveTemporaryBan("ALICE", now + 600_000L);

        ModerationStore.TemporaryBanPage page = store.temporaryBans(1, 5, now);
        assertEquals(1, page.bans().size(), "A renewed ban must keep a single index entry");
        assertEquals("alice", page.bans().getFirst().account());
        assertEquals(now + 600_000L, page.bans().getFirst().expiresAt());

        store.removeTemporaryBan("nobody");
        assertEquals(1, store.temporaryBans(1, 5, now).bans().size());
    }

    private static List<String> accounts(final ModerationStore.TemporaryBanPage page) {
        return page.bans().stream().map(ModerationStore.TemporaryBan::account).toList();
    }
}
