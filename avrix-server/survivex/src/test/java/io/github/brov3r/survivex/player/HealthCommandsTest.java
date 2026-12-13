package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the pure target parsing and infection reporting rules of health commands without a running game.
 */
class HealthCommandsTest {

    @Test
    void knoxInfectionIsDetectedFromTheFlagOrAnyBodyPart() {
        assertFalse(HealthCommands.isKnoxInfected(false, false));
        assertTrue(HealthCommands.isKnoxInfected(true, false));
        assertTrue(HealthCommands.isKnoxInfected(false, true));
        assertTrue(HealthCommands.isKnoxInfected(true, true));
    }

    @Test
    void infectionPercentUsesOneDecimalPlace() {
        assertEquals("0.0", HealthCommands.infectionPercent(0.0f));
        assertEquals("50.5", HealthCommands.infectionPercent(50.5f));
        assertEquals("100.0", HealthCommands.infectionPercent(100.0f));
    }

    @Test
    void optionalTargetDefaultsToSelfWithoutArguments() {
        HealthCommands.TargetRequest request = HealthCommands.parseTarget(context(), false);

        assertEquals(HealthCommands.TargetMode.SELF, request.mode());
        assertNull(request.username());
    }

    @Test
    void optionalTargetAcceptsSingleTrimmedUsername() {
        HealthCommands.TargetRequest request = HealthCommands.parseTarget(context("  Bob  "), false);

        assertEquals(HealthCommands.TargetMode.NAMED, request.mode());
        assertEquals("Bob", request.username());
    }

    @Test
    void optionalTargetRejectsBlankUsername() {
        assertEquals(
                HealthCommands.TargetMode.INVALID,
                HealthCommands.parseTarget(context("   "), false).mode()
        );
    }

    @Test
    void optionalTargetRejectsExtraArguments() {
        assertEquals(
                HealthCommands.TargetMode.INVALID,
                HealthCommands.parseTarget(context("Bob", "Alice"), false).mode()
        );
    }

    @Test
    void requiredTargetRejectsMissingArgument() {
        assertEquals(
                HealthCommands.TargetMode.INVALID,
                HealthCommands.parseTarget(context(), true).mode()
        );
    }

    @Test
    void requiredTargetAcceptsSingleTrimmedUsername() {
        HealthCommands.TargetRequest request = HealthCommands.parseTarget(context("  Bob  "), true);

        assertEquals(HealthCommands.TargetMode.NAMED, request.mode());
        assertEquals("Bob", request.username());
    }

    @Test
    void requiredTargetRejectsBlankUsernameAndExtraArguments() {
        assertEquals(
                HealthCommands.TargetMode.INVALID,
                HealthCommands.parseTarget(context("   "), true).mode()
        );
        assertEquals(
                HealthCommands.TargetMode.INVALID,
                HealthCommands.parseTarget(context("Bob", "Alice"), true).mode()
        );
    }

    @Test
    void suicideAcceptsOnlyAnEmptyArgumentList() {
        assertTrue(HealthCommands.isSuicideArgumentFree(context()));
    }

    @Test
    void suicideRejectsNamesConfirmAndExtraArguments() {
        assertFalse(HealthCommands.isSuicideArgumentFree(context("Bob")));
        assertFalse(HealthCommands.isSuicideArgumentFree(context("confirm")));
        assertFalse(HealthCommands.isSuicideArgumentFree(context("CONFIRM")));
        assertFalse(HealthCommands.isSuicideArgumentFree(context("Bob", "Alice")));
        assertFalse(HealthCommands.isSuicideArgumentFree(context("   ")));
    }

    private static CommandContext context(String... args) {
        return new CommandContext("Tester", CommandSource.serverConsole(), null, null, "test", args);
    }
}
