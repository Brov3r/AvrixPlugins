package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromoRedemptionsTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void concurrentReservationsNeverExceedGlobalLimit() throws Exception {
        SqliteDatabase database = open(directory.resolve("global-race.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("RACE", 5, 1);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        List<PromoRedemptions.Reservation> reservations = runConcurrently(24,
                index -> redemptions.reserve(code, "Player" + index, now));

        long granted = reservations.stream()
                .filter(PromoRedemptions.Reservation::granted)
                .count();
        assertEquals(5, granted);
        assertEquals(5, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'race'"));
        assertEquals(5, scalar(database, "SELECT COUNT(*) FROM promo_redemptions"));
        assertEquals(5, scalar(database,
                "SELECT COUNT(*) FROM promo_accounts WHERE code = 'race' AND uses = 1"));
    }

    @Test
    void concurrentReservationsNeverExceedPerAccountLimit() throws Exception {
        SqliteDatabase database = open(directory.resolve("account-race.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("SINGLE", 0, 1);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        List<PromoRedemptions.Reservation> reservations = runConcurrently(24,
                index -> redemptions.reserve(code, "PlayerOne", now));

        long granted = reservations.stream()
                .filter(PromoRedemptions.Reservation::granted)
                .count();
        assertEquals(1, granted);
        assertEquals(1, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'single'"));
        assertEquals(1, scalar(database,
                "SELECT uses FROM promo_accounts WHERE code = 'single' AND account = 'playerone'"));
        assertEquals(1, scalar(database, "SELECT COUNT(*) FROM promo_redemptions"));
    }

    @Test
    void reservationsPersistAcrossReopenWithNormalizedAccountKey() {
        Path file = directory.resolve("persistent.db");
        SqliteDatabase first = open(file);
        PromoRedemptions redemptions = new PromoRedemptions(first);
        PromoCode code = code("KEEP", 0, 2);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(code, "PlayerOne", start).granted());
        first.close();

        SqliteDatabase reopened = open(file);
        PromoRedemptions reloaded = new PromoRedemptions(reopened);

        assertTrue(reloaded.reserve(code, "PLAYERONE", start.plusSeconds(1)).granted());
        PromoRedemptions.Reservation exhausted =
                reloaded.reserve(code, "playerone", start.plusSeconds(2));
        assertEquals(PromoRedemptions.Status.ACCOUNT_LIMIT, exhausted.status());
        assertEquals(2, scalar(reopened,
                "SELECT uses FROM promo_accounts WHERE code = 'keep' AND account = 'playerone'"));
        assertEquals(2, scalar(reopened, "SELECT COUNT(*) FROM promo_redemptions"));
    }

    @Test
    void releaseRestoresBothCountersAndCannotRefundTwice() {
        SqliteDatabase database = open(directory.resolve("release.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("REFUND", 0, 1);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        PromoRedemptions.Reservation reservation = redemptions.reserve(code, "PlayerOne", start);
        assertTrue(reservation.granted());
        assertNotNull(reservation.id());

        redemptions.release(code, "PlayerOne", reservation);
        assertEquals(0, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'refund'"));
        assertEquals(0, scalar(database,
                "SELECT uses FROM promo_accounts WHERE code = 'refund' AND account = 'playerone'"));
        assertEquals(0, scalar(database, "SELECT COUNT(*) FROM promo_redemptions"));

        redemptions.release(code, "PlayerOne", reservation);
        assertEquals(0, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'refund'"));
        assertEquals(0, scalar(database,
                "SELECT uses FROM promo_accounts WHERE code = 'refund' AND account = 'playerone'"));

        assertTrue(redemptions.reserve(code, "PlayerOne", start.plusSeconds(1)).granted());
    }

    @Test
    void releaseRemovesOnlyTheExactReservation() {
        SqliteDatabase database = open(directory.resolve("exact-release.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("EXACT", 0, 2);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        PromoRedemptions.Reservation first = redemptions.reserve(code, "PlayerOne", start);
        PromoRedemptions.Reservation second =
                redemptions.reserve(code, "PlayerOne", start.plusSeconds(1));
        assertTrue(first.granted());
        assertTrue(second.granted());

        redemptions.release(code, "PlayerOne", first);
        assertEquals(1, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'exact'"));
        assertEquals(1, scalar(database,
                "SELECT uses FROM promo_accounts WHERE code = 'exact' AND account = 'playerone'"));
        assertEquals(1, scalar(database, "SELECT COUNT(*) FROM promo_redemptions"));

        redemptions.release(code, "PlayerOne", second);
        assertEquals(0, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'exact'"));
        assertEquals(0, scalar(database, "SELECT COUNT(*) FROM promo_redemptions"));
    }

    @Test
    void availabilityWindowIsCheckedInsideTheReservation() {
        SqliteDatabase database = open(directory.resolve("window.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("max-uses-per-account").raw(5);
        node.node("available-from").raw("2026-01-01T00:00:00Z");
        node.node("available-until").raw("2026-01-02T00:00:00Z");
        PromoCode code = PromoCode.parse("WINDOW", node);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Instant end = Instant.parse("2026-01-02T00:00:00Z");

        assertEquals(PromoRedemptions.Status.UNAVAILABLE,
                redemptions.reserve(code, "PlayerOne", start.minusNanos(1)).status());
        assertEquals(PromoRedemptions.Status.UNAVAILABLE,
                redemptions.reserve(code, "PlayerOne", end).status());
        assertEquals(0, scalar(database, "SELECT COUNT(*) FROM promo_codes"));

        assertTrue(redemptions.reserve(code, "PlayerOne", start).granted());
        assertTrue(redemptions.reserve(code, "PlayerOne", end.minusNanos(1)).granted());
        assertEquals(2, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'window'"));
    }

    @Test
    void everyGrantedReservationUsesAUniqueId() {
        SqliteDatabase database = open(directory.resolve("ids.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("MULTI", 0, 5);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Set<String> ids = new HashSet<>();

        for (int index = 0; index < 5; index++) {
            PromoRedemptions.Reservation reservation =
                    redemptions.reserve(code, "PlayerOne", start.plusSeconds(index));
            assertTrue(reservation.granted());
            assertNotNull(reservation.id());
            assertTrue(ids.add(reservation.id()));
        }
        assertEquals(5, ids.size());
        assertEquals(5, scalar(database, "SELECT COUNT(*) FROM promo_redemptions"));
    }

    @Test
    void accountKeysFoldAsciiLettersOnly() {
        PromoRedemptions redemptions = new PromoRedemptions(open(directory.resolve("accounts.db")));
        PromoCode code = code("ACCOUNT", 0, 1);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(code, "PlayerOne", start).granted());
        assertEquals(PromoRedemptions.Status.ACCOUNT_LIMIT,
                redemptions.reserve(code, "PLAYERONE", start.plusSeconds(1)).status());
        assertTrue(redemptions.reserve(code, "Élodie", start.plusSeconds(2)).granted());
        assertTrue(redemptions.reserve(code, "élodie", start.plusSeconds(3)).granted());
        assertFalse(redemptions.reserve(code, "ÉLODIE", start.plusSeconds(4)).granted());
    }

    private static PromoCode code(String id, int maxUses, int maxUsesPerAccount) {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("max-uses").raw(maxUses);
        node.node("max-uses-per-account").raw(maxUsesPerAccount);
        return PromoCode.parse(id, node);
    }

    private static List<PromoRedemptions.Reservation> runConcurrently(
            int workers, ReservationTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PromoRedemptions.Reservation>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < workers; index++) {
                int worker = index;
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.reserve(worker);
                }));
            }
            start.countDown();
            List<PromoRedemptions.Reservation> reservations = new ArrayList<>();
            for (Future<PromoRedemptions.Reservation> future : futures) {
                reservations.add(future.get(10, TimeUnit.SECONDS));
            }
            return reservations;
        } finally {
            executor.shutdownNow();
        }
    }

    private static int scalar(SqliteDatabase database, String sql, Object... parameters) {
        List<Integer> rows = database.query(sql, row -> row.getInt(1), parameters);
        return rows.isEmpty() ? 0 : rows.getFirst();
    }

    @FunctionalInterface
    private interface ReservationTask {
        PromoRedemptions.Reservation reserve(int worker) throws Exception;
    }
}
