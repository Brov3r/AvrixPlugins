package io.github.brov3r.survivex.kit;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests claim reset persistence without a game runtime.
 */
class KitResetTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void resetRemovesOnlyRequestedClaimAndAllowsImmediateReclaim() {
        SqliteDatabase database = open(directory.resolve("reset.db"));
        KitClaims claims = new KitClaims(database);
        Kit starter = Kit.create("starter", "", 600, 1, Map.of("Base.Apple", 1));
        Kit vip = Kit.create("vip", "", 600, 0, Map.of("Base.Bandage", 1));
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        assertTrue(claims.reserve(starter, "Alice", start).granted());
        assertTrue(claims.reserve(starter, "Bob", start).granted());
        assertTrue(claims.reserve(vip, "Alice", start).granted());

        assertEquals(1, claims.reset("ALICE", "Starter"));

        KitClaims.ClaimState cleared = claims.state("Alice", "starter");
        assertEquals(0, cleared.uses());
        assertNull(cleared.lastClaim());
        assertFalse(database.exists("SELECT 1 FROM kit_claims WHERE account = ? AND kit = ?",
                "alice", "starter"));
        assertEquals(1, claims.state("Bob", "starter").uses());
        assertEquals(1, claims.state("Alice", "vip").uses());

        assertTrue(claims.reserve(starter, "Alice", start.plusSeconds(1)).granted());
    }

    @Test
    void resetWithoutStoredClaimChangesNothing() {
        SqliteDatabase database = open(directory.resolve("missing.db"));
        KitClaims claims = new KitClaims(database);
        Kit starter = Kit.create("starter", "", 0, 0, Map.of("Base.Apple", 1));
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        assertTrue(claims.reserve(starter, "Alice", start).granted());

        assertEquals(0, claims.reset("Bob", "starter"));

        assertEquals(1, claims.state("Alice", "starter").uses());
        assertEquals(start, claims.state("Alice", "starter").lastClaim());
    }
}
