package io.github.brov3r.survivex.player;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountsTest {

    @Test
    void matchesAsciiCaseButKeepsNonAsciiCaseDistinct() {
        assertTrue(Accounts.matches("Alice", "aLiCe"));
        assertTrue(Accounts.matches("  ALICE  ", "alice"));
        assertTrue(Accounts.matches("ÉLODIE", "Élodie"));
        assertTrue(Accounts.matches("AÉbc", "aÉBC"));

        assertFalse(Accounts.matches("Élodie", "élodie"));
        assertFalse(Accounts.matches("élodie", "Élodie"));
        assertFalse(Accounts.matches("AÉbc", "aébc"));
    }

    @Test
    void rejectsInvalidAccountNames() {
        assertFalse(Accounts.matches(null, "alice"));
        assertFalse(Accounts.matches("   ", "alice"));
        assertFalse(Accounts.matches("alice", null));
        assertFalse(Accounts.matches("alice", "   "));
    }
}
