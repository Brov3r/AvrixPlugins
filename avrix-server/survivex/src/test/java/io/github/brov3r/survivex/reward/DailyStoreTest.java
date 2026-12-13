package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyStoreTest extends DatabaseTest {

    private static final int CYCLE_LENGTH = 7;

    @TempDir
    private Path directory;

    @Test
    void consecutiveClaimsAdvanceAndRestartAfterTheCycle() {
        DailyStore store = openStore("cycle.db");
        LocalDate start = LocalDate.parse("2026-01-01");

        for (int day = 1; day <= 8; day++) {
            DailyStore.Claim claim = store.reserve("Player", start.plusDays(day - 1L),
                    CYCLE_LENGTH, DailyStoreTest::configured);
            assertEquals(DailyStore.Status.GRANTED, claim.status());
            assertEquals(day == 8 ? 1 : day, claim.day());
            store.confirm("Player", claim);
        }

        DailyStore.State state = store.state("Player");
        assertEquals("2026-01-08", state.lastDate());
        assertEquals(1, state.streak());
    }

    @Test
    void missedDateRestartsTheStreakAtDayOne() {
        DailyStore store = openStore("missed.db");
        LocalDate start = LocalDate.parse("2026-02-01");

        DailyStore.Claim first = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(1, first.day());
        store.confirm("Player", first);

        DailyStore.Claim skipped = store.reserve("Player", start.plusDays(2), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, skipped.status());
        assertEquals(1, skipped.day());
        store.confirm("Player", skipped);

        DailyStore.Claim repeated = store.reserve("Player", start.plusDays(2), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.ALREADY_CLAIMED, repeated.status());
        assertNull(repeated.token());
    }

    @Test
    void clockReversalNeitherReclaimsNorResetsTheStreak() {
        DailyStore store = openStore("clock.db");
        LocalDate start = LocalDate.parse("2026-03-01");

        DailyStore.Claim first = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        store.confirm("Player", first);
        DailyStore.Claim second = store.reserve("Player", start.plusDays(1), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(2, second.day());
        store.confirm("Player", second);

        DailyStore.Claim reversed = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.CLOCK_REVERSED, reversed.status());
        assertEquals("2026-03-02", store.state("Player").lastDate());
        assertEquals(2, store.state("Player").streak());

        DailyStore.Claim sameDay = store.reserve("Player", start.plusDays(1), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.ALREADY_CLAIMED, sameDay.status());

        DailyStore.Claim next = store.reserve("Player", start.plusDays(2), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, next.status());
        assertEquals(3, next.day());
    }

    @Test
    void releaseRestoresThePreviousStateOnlyForTheMatchingToken() {
        DailyStore store = openStore("release.db");
        LocalDate start = LocalDate.parse("2026-04-01");

        DailyStore.Claim first = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(1, first.day());
        store.confirm("Player", first);

        DailyStore.Claim second = store.reserve("Player", start.plusDays(1), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(2, second.day());

        store.release("Player", new DailyStore.Claim(DailyStore.Status.GRANTED, second.day(),
                "stale-token"));
        assertEquals(DailyStore.Status.ALREADY_CLAIMED, store.preview("Player", start.plusDays(1),
                CYCLE_LENGTH, DailyStoreTest::configured).status());

        store.release("Player", second);
        DailyStore.State rolledBack = store.state("Player");
        assertEquals("2026-04-01", rolledBack.lastDate());
        assertEquals(1, rolledBack.streak());

        DailyStore.Claim reopened = store.preview("Player", start.plusDays(1), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, reopened.status());
        assertEquals(2, reopened.day());

        store.release("Player", second);
        assertEquals(DailyStore.Status.GRANTED, store.preview("Player", start.plusDays(1),
                CYCLE_LENGTH, DailyStoreTest::configured).status());
    }

    @Test
    void confirmMatchesOnlyTheCurrentReservationToken() {
        DailyStore store = openStore("confirm.db");
        LocalDate start = LocalDate.parse("2026-08-01");

        DailyStore.Claim first = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, first.status());
        store.release("Player", first);
        DailyStore.Claim second = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, second.status());

        assertFalse(store.confirm("Player", first));
        assertTrue(store.state("Player").reserved());

        assertTrue(store.confirm("Player", second));
        assertFalse(store.state("Player").reserved());
        assertFalse(store.confirm("Player", second));
    }

    @Test
    void snapshotKeepsStateAndPreviewConsistent() {
        DailyStore store = openStore("snapshot.db");
        LocalDate start = LocalDate.parse("2026-05-10");

        DailyStore.Claim first = store.reserve("Player", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        store.confirm("Player", first);

        DailyStore.Snapshot snapshot = store.snapshot("PLAYER", start.plusDays(1), CYCLE_LENGTH,
                DailyStoreTest::configured);

        assertEquals(store.state("Player"), snapshot.state());
        assertEquals(DailyStore.Status.GRANTED, snapshot.preview().status());
        assertEquals(2, snapshot.preview().day());
    }

    @Test
    void reservationAndConfirmedStreakPersistAcrossReopen() {
        Path file = directory.resolve("persistent.db");
        SqliteDatabase first = open(file);
        DailyStore store = new DailyStore(first);
        LocalDate start = LocalDate.parse("2026-05-01");

        DailyStore.Claim reservation = store.reserve("PlayerOne", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, reservation.status());
        first.close();

        SqliteDatabase reopened = open(file);
        DailyStore reloaded = new DailyStore(reopened);
        DailyStore.State state = reloaded.state("PLAYERONE");
        assertEquals("2026-05-01", state.lastDate());
        assertEquals(1, state.streak());
        assertTrue(state.reserved());

        assertEquals(DailyStore.Status.ALREADY_CLAIMED, reloaded.preview("playerone", start,
                CYCLE_LENGTH, DailyStoreTest::configured).status());
        DailyStore.Claim next = reloaded.reserve("playerone", start.plusDays(1), CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, next.status());
        assertEquals(2, next.day());
        reloaded.confirm("playerone", next);
        assertEquals("2026-05-02", reloaded.state("PlayerOne").lastDate());
        reopened.close();

        SqliteDatabase third = open(file);
        DailyStore again = new DailyStore(third);
        DailyStore.State confirmed = again.state("PlayerOne");
        assertEquals("2026-05-02", confirmed.lastDate());
        assertEquals(2, confirmed.streak());
        assertFalse(confirmed.reserved());
    }

    @Test
    void accountKeysFoldAsciiLettersOnly() {
        DailyStore store = openStore("accounts.db");
        LocalDate start = LocalDate.parse("2026-06-01");

        DailyStore.Claim first = store.reserve("PlayerOne", start, CYCLE_LENGTH,
                DailyStoreTest::configured);
        assertEquals(DailyStore.Status.GRANTED, first.status());
        store.confirm("PlayerOne", first);
        assertEquals(DailyStore.Status.ALREADY_CLAIMED, store.preview("PLAYERONE", start,
                CYCLE_LENGTH, DailyStoreTest::configured).status());

        assertEquals(DailyStore.Status.GRANTED, store.reserve("Élodie", start, CYCLE_LENGTH,
                DailyStoreTest::configured).status());
        assertEquals(DailyStore.Status.GRANTED, store.reserve("élodie", start, CYCLE_LENGTH,
                DailyStoreTest::configured).status());
    }

    @Test
    void missingRewardDoesNotCreateAStreakRow() {
        DailyStore store = openStore("no-reward.db");
        LocalDate start = LocalDate.parse("2026-07-01");

        DailyStore.Claim claim = store.reserve("Player", start, CYCLE_LENGTH, day -> false);
        assertEquals(DailyStore.Status.NO_REWARD, claim.status());
        assertNull(claim.token());

        DailyStore.State state = store.state("Player");
        assertNull(state.lastDate());
        assertEquals(0, state.streak());
    }

    private DailyStore openStore(String fileName) {
        return new DailyStore(open(directory.resolve(fileName)));
    }

    private static boolean configured(int day) {
        return day == 1 || day == CYCLE_LENGTH;
    }
}
