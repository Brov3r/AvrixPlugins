package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandSource;
import org.junit.jupiter.api.Test;

import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies game-independent argument parsing for {@link InventoryCommands}.
 */
class InventoryCommandsTest {

    @Test
    void clearInventoryRequiresExactlyOneNonblankTarget() {
        assertFalse(InventoryCommands.parseClear(context()).valid());
        assertFalse(InventoryCommands.parseClear(context(" ")).valid());
        assertFalse(InventoryCommands.parseClear(context("Alice", "Bob")).valid());
        assertFalse(InventoryCommands.parseClear(context("Alice", "confirm")).valid());
        assertFalse(InventoryCommands.parseClear(context("Alice", "Bob", "confirm")).valid());

        var named = InventoryCommands.parseClear(context("  Alice  "));
        assertTrue(named.valid());
        assertEquals("Alice", named.target());
    }

    @Test
    void clearInventoryTreatsConfirmAsPlainUsername() {
        var namedConfirm = InventoryCommands.parseClear(context("confirm"));
        assertTrue(namedConfirm.valid());
        assertEquals("confirm", namedConfirm.target());

        var paddedConfirm = InventoryCommands.parseClear(context(" confirm "));
        assertTrue(paddedConfirm.valid());
        assertEquals("confirm", paddedConfirm.target());

        assertFalse(InventoryCommands.parseClear(context("confirm", "confirm")).valid());
    }

    @Test
    void repairScopeParsesDefaultsScopesAndTargets() {
        var defaults = InventoryCommands.parseRepair(context());
        assertTrue(defaults.valid());
        assertEquals("hand", defaults.scope());
        assertEquals("", defaults.target());

        var all = InventoryCommands.parseRepair(context("ALL"));
        assertTrue(all.valid());
        assertEquals("all", all.scope());
        assertEquals("", all.target());

        var playerOnly = InventoryCommands.parseRepair(context("Alice"));
        assertTrue(playerOnly.valid());
        assertEquals("hand", playerOnly.scope());
        assertEquals("Alice", playerOnly.target());

        var scopedTarget = InventoryCommands.parseRepair(context("all", "Alice"));
        assertTrue(scopedTarget.valid());
        assertEquals("all", scopedTarget.scope());
        assertEquals("Alice", scopedTarget.target());

        assertFalse(InventoryCommands.parseRepair(context("Alice", "all")).valid());
        assertFalse(InventoryCommands.parseRepair(context("all", "Alice", "extra")).valid());
        assertFalse(InventoryCommands.parseRepair(context(" ")).valid());
    }

    @Test
    void quantityRejectsMissingNonPositiveAndMalformedValues() {
        assertTrue(InventoryCommands.parseQuantity(null, 100).isEmpty());
        assertTrue(InventoryCommands.parseQuantity("", 100).isEmpty());
        assertTrue(InventoryCommands.parseQuantity("0", 100).isEmpty());
        assertTrue(InventoryCommands.parseQuantity("-3", 100).isEmpty());
        assertTrue(InventoryCommands.parseQuantity("2.5", 100).isEmpty());
        assertTrue(InventoryCommands.parseQuantity("ten", 100).isEmpty());
    }

    @Test
    void quantityIsClampedToTheConfiguredLimit() {
        assertEquals(OptionalInt.of(1), InventoryCommands.parseQuantity("1", 100));
        assertEquals(OptionalInt.of(37), InventoryCommands.parseQuantity("37", 100));
        assertEquals(OptionalInt.of(40), InventoryCommands.parseQuantity("400", 40));
        assertEquals(OptionalInt.of(100), InventoryCommands.parseQuantity("101", 100));
        assertEquals(OptionalInt.of(100), InventoryCommands.parseQuantity("999999999999999999999", 100));
    }

    @Test
    void configuredLimitCannotExceedItemSpawnCeiling() {
        assertEquals(100, InventoryCommands.effectiveMaxCount(null));
        assertEquals(100, InventoryCommands.effectiveMaxCount(500));
        assertEquals(100, InventoryCommands.effectiveMaxCount(0));
        assertEquals(100, InventoryCommands.effectiveMaxCount(-5));
        assertEquals(25, InventoryCommands.effectiveMaxCount(25));
        assertEquals(30, InventoryCommands.effectiveMaxCount("30"));
        assertEquals(100, InventoryCommands.effectiveMaxCount("not-a-number"));
    }

    @Test
    void fullTypeRequiresNamespaceAndRejectsWhitespace() {
        assertTrue(InventoryCommands.isFullType("Base.Axe"));
        assertFalse(InventoryCommands.isFullType("Axe"));
        assertFalse(InventoryCommands.isFullType("Base."));
        assertFalse(InventoryCommands.isFullType(".Axe"));
        assertFalse(InventoryCommands.isFullType("Base. Axe"));
        assertFalse(InventoryCommands.isFullType(""));
        assertFalse(InventoryCommands.isFullType(null));
    }

    private static CommandContext context(String... args) {
        return new CommandContext("Tester", CommandSource.serverConsole(), null, null, "test", args);
    }
}
