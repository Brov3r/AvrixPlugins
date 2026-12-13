package io.github.brov3r.survivex.travel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the home name validation shared by the home commands.
 */
class TravelNamesTest {

    @Test
    void helpIsRejectedAsHomeName() {
        assertFalse(TravelCommands.validHomeName("help"));
        assertFalse(TravelCommands.validHomeName("HELP"));

        assertTrue(TravelCommands.validHomeName("home"));
        assertTrue(TravelCommands.validHomeName("base_1"));
    }
}
