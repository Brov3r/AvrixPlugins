package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromoDeniedTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void globalLimitRefusalWritesNothingForKnownAndUnknownAccounts() {
        SqliteDatabase database = open(directory.resolve("global-denied.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("GLOBAL", 1, 3);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(code, "PlayerOne", start).granted());
        long changes = totalChanges(database);

        assertEquals(PromoRedemptions.Status.LIMIT,
                redemptions.reserve(code, "PlayerOne", start.plusSeconds(1)).status());
        assertEquals(changes, totalChanges(database));

        assertEquals(PromoRedemptions.Status.LIMIT,
                redemptions.reserve(code, "UnseenPlayer", start.plusSeconds(2)).status());
        assertEquals(changes, totalChanges(database));
        assertEquals(0, scalar(database,
                "SELECT COUNT(*) FROM promo_accounts WHERE account = 'unseenplayer'"));
    }

    @Test
    void accountLimitRefusalWritesNothing() {
        SqliteDatabase database = open(directory.resolve("account-denied.db"));
        PromoRedemptions redemptions = new PromoRedemptions(database);
        PromoCode code = code("ACCOUNT", 0, 1);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");

        assertTrue(redemptions.reserve(code, "PlayerOne", start).granted());
        long changes = totalChanges(database);

        assertEquals(PromoRedemptions.Status.ACCOUNT_LIMIT,
                redemptions.reserve(code, "PlayerOne", start.plusSeconds(1)).status());
        assertEquals(changes, totalChanges(database));
        assertEquals(1, scalar(database, "SELECT uses FROM promo_codes WHERE code = 'account'"));
        assertEquals(1, scalar(database,
                "SELECT uses FROM promo_accounts WHERE code = 'account' AND account = 'playerone'"));
    }

    private static PromoCode code(String id, int maxUses, int maxUsesPerAccount) {
        CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.node("max-uses").raw(maxUses);
        node.node("max-uses-per-account").raw(maxUsesPerAccount);
        return PromoCode.parse(id, node);
    }

    private static long totalChanges(SqliteDatabase database) {
        return database.query("SELECT total_changes()", row -> row.getLong(1)).getFirst();
    }

    private static int scalar(SqliteDatabase database, String sql, Object... parameters) {
        List<Integer> rows = database.query(sql, row -> row.getInt(1), parameters);
        return rows.isEmpty() ? 0 : rows.getFirst();
    }
}
