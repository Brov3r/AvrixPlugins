package io.github.brov3r.citizens.dialogue;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogueHealthGuardTest {

    @Test
    void detectsConfirmedDamageAndRaisesBaselineOnlyWhenHealed() {
        DialogueHealthGuard guard = new DialogueHealthGuard(100);

        assertFalse(guard.damaged(100));
        assertTrue(guard.damaged(75));
        assertTrue(guard.damaged(75));
        assertFalse(guard.damaged(110));
        assertTrue(guard.damaged(100));
        assertFalse(guard.damaged(120));
    }
}
