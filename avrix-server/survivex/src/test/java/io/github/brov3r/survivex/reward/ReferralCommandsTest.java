package io.github.brov3r.survivex.reward;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReferralCommandsTest {

    @Test
    void pageParsingAcceptsOnlyPlainPositiveNumbers() {
        assertEquals(1, ReferralCommands.parsePage(null));
        assertEquals(5, ReferralCommands.parsePage("5"));
        assertEquals(5, ReferralCommands.parsePage(" 5 "));

        for (String invalid : List.of("", "0", "-1", "+1", "1.0", "1 2", "one",
                "999999999999999999999999")) {
            assertThrows(IllegalArgumentException.class, () -> ReferralCommands.parsePage(invalid),
                    "Page should be rejected: '" + invalid + "'");
        }
    }

    @Test
    void pageCountUsesFiveEntriesAndKeepsOneEmptyPage() {
        assertEquals(1, ReferralCommands.pages(0));
        assertEquals(1, ReferralCommands.pages(5));
        assertEquals(2, ReferralCommands.pages(6));
        assertEquals(5, ReferralCommands.pages(25));
    }

    @Test
    void migratesOnlyThePreviousDefaultUsage() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "ref", "usage").raw("ref [code|claim]");

        ReferralCommands.migrateUsage(root);

        assertEquals("ref [code|claim|list [page]|info]",
                root.node("commands", "ref", "usage").getString());
    }

    @Test
    void keepsCustomUsageDuringMigration() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "ref", "usage").raw("ref [code|claim] extra");

        ReferralCommands.migrateUsage(root);

        assertEquals("ref [code|claim] extra", root.node("commands", "ref", "usage").getString());
    }
}
