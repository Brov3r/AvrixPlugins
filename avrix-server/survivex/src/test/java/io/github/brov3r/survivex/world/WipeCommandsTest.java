package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the wipe command registration and its pure scheduling rules without a running game.
 */
class WipeCommandsTest {

    @Test
    void parsesIsoInstantsWithAnExplicitOffset() {
        assertEquals(Optional.of(Instant.parse("2026-12-13T18:00:00Z")),
                WipeCommands.parseInstant("2026-12-13T18:00:00Z"));
        assertEquals(Optional.of(Instant.parse("2026-12-13T18:00:00Z")),
                WipeCommands.parseInstant(" 2026-12-13T20:00:00+02:00 "));
        assertEquals(Optional.of(Instant.parse("2026-12-13T18:00:00.250Z")),
                WipeCommands.parseInstant("2026-12-13T18:00:00.250Z"));
    }

    @Test
    void rejectsValuesThatAreNotIsoInstants() {
        for (String value : List.of("", " ", "2026-12-13", "2026-12-13T18:00:00", "tomorrow", "18:00")) {
            assertTrue(WipeCommands.parseInstant(value).isEmpty(), value);
        }
        assertTrue(WipeCommands.parseInstant(null).isEmpty());
    }

    @Test
    void requiresTheConfiguredLeadAndAFutureInstant() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");
        assertFalse(WipeCommands.hasEnoughLead(now, now, 0));
        assertTrue(WipeCommands.hasEnoughLead(now.plusSeconds(1), now, 0));
        assertFalse(WipeCommands.hasEnoughLead(now.plusSeconds(59), now, 60));
        assertTrue(WipeCommands.hasEnoughLead(now.plusSeconds(60), now, 60));
        assertTrue(WipeCommands.hasEnoughLead(now.plusSeconds(30), now, -100));
        assertFalse(WipeCommands.hasEnoughLead(now.minusSeconds(1), now, 0));
    }

    @Test
    void clampsNegativeLeadsToZero() {
        assertEquals(0, WipeCommands.clampMinimumLead(-100));
        assertEquals(0, WipeCommands.clampMinimumLead(0));
        assertEquals(60, WipeCommands.clampMinimumLead(60));
    }

    @Test
    void reportsWholeRemainingSecondsAndTreatsPastInstantsAsDue() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");
        assertEquals(0L, WipeCommands.remainingSeconds(now, now));
        assertEquals(0L, WipeCommands.remainingSeconds(now.minusSeconds(10), now));
        assertEquals(90L, WipeCommands.remainingSeconds(now.plusSeconds(90), now));
        assertEquals(90L, WipeCommands.remainingSeconds(now.plusMillis(90_900), now));
    }

    @Test
    void emitsOnlyMilestonesThatStillLieInTheFuture() {
        Instant now = Instant.parse("2026-12-13T12:00:00Z");
        assertEquals(List.of(60, 30, 10, 5, 4, 3, 2, 1),
                WipeCommands.dueMilestones(now.plusSeconds(120), now));
        assertTrue(WipeCommands.dueMilestones(now, now).isEmpty());
        assertEquals(List.of(1), WipeCommands.dueMilestones(now.plusSeconds(2), now));
    }

    @Test
    void formatsInstantsWithTheIsoUtcForm() {
        assertEquals("2026-12-13T18:00:00Z",
                WipeCommands.formatInstant(Instant.parse("2026-12-13T18:00:00Z")));
    }

    @Test
    void registersBothCommandsWithAliasesPermissionsAndGeneratedDefaults() {
        Object owner = new Object();
        CommandBook book = new CommandBook(owner, CommentedConfigurationNode.root());
        WipeCommands wipe = new WipeCommands(book);
        try {
            wipe.register();
            assertDoesNotThrow(() -> {
                wipe.register();
            }, "Registering the same instance twice must be idempotent");

            CommandDescriptor command = CommandManager.getDescriptor("wipe");
            assertNotNull(command, "The wipe command was not registered");
            assertEquals(Set.of("worldwipe"), command.aliases());
            assertEquals(List.of("survivex.wipe"), command.permissions());
            assertEquals("wipe schedule <ISO-8601-instant>|cancel|status", command.usage());
            assertTrue(command.capabilities().isEmpty(),
                    "The native QuitWorld capability is enforced by the handler for players");

            CommandDescriptor info = CommandManager.getDescriptor("wipeinfo");
            assertNotNull(info, "The wipeinfo command was not registered");
            assertEquals(Set.of("nextwipe"), info.aliases());
            assertEquals(List.of("survivex.wipeinfo"), info.permissions());
            assertEquals("wipeinfo", info.usage());

            Object lead = book.root().node("wipe", "minimum-lead-seconds").raw();
            assertTrue(lead instanceof Number, "The minimum lead default was not generated");
            assertEquals(WipeCommands.DEFAULT_MINIMUM_LEAD_SECONDS, ((Number) lead).intValue());
            assertNotNull(book.root().node("wipe").comment(), "The wipe section has no explanatory comment");
            assertNotNull(book.root().node("messages", "world-wipe-idle").raw(),
                    "The wipe message defaults were not generated");
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }

    @Test
    void keepsAnExplicitlyConfiguredMinimumLead() {
        Object owner = new Object();
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("wipe", "minimum-lead-seconds").raw(5);
        CommandBook book = new CommandBook(owner, root);
        try {
            new WipeCommands(book).register();
            assertEquals(5, ((Number) book.root().node("wipe", "minimum-lead-seconds").raw()).intValue());
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }
}
