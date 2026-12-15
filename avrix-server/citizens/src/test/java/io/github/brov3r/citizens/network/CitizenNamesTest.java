package io.github.brov3r.citizens.network;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenNamesTest {

    @Test
    void returnsDefaultPrefixWhenConfigurationIsMissingOrNull() {
        assertEquals("NPC_", CitizenNames.prefix(null));
        assertEquals("NPC_", CitizenNames.prefix(CommentedConfigurationNode.root()));
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("appearance").raw("bad");
        assertEquals("NPC_", CitizenNames.prefix(root));
        CommentedConfigurationNode scalarRoot = CommentedConfigurationNode.root();
        scalarRoot.raw("bad");
        assertEquals("NPC_", CitizenNames.prefix(scalarRoot));
    }

    @Test
    void acceptsCustomEmptyUnicodeAndSpacedPrefixes() {
        assertEquals("Scout_", prefixWithValue("Scout_"));
        assertEquals("", prefixWithValue(""));
        assertEquals("  Wanderer  ", prefixWithValue("  Wanderer  "));
        assertEquals("Гражданин_", prefixWithValue("Гражданин_"));
        assertEquals("市民_", prefixWithValue("市民_"));
        String emojiPrefix = "😀".repeat(24);
        assertEquals(emojiPrefix, prefixWithValue(emojiPrefix));
    }

    @Test
    void fallsBackForNonStringOverlongControlAndMarkupPrefixes() {
        assertEquals("NPC_", prefixWithValue(42));
        assertEquals("NPC_", prefixWithValue(List.of("Scout")));
        assertEquals("NPC_", prefixWithValue("a".repeat(25)));
        assertEquals("NPC_", prefixWithValue("😀".repeat(25)));
        assertEquals("NPC_", prefixWithValue("Bad\nPrefix"));
        assertEquals("NPC_", prefixWithValue("Bad\tPrefix"));
        assertEquals("NPC_", prefixWithValue("<Scout>"));
        assertEquals("NPC_", prefixWithValue("Scout<"));
        assertEquals("NPC_", prefixWithValue("Scout>"));
    }

    @Test
    void formatsCitizenNamesWithPrefixAndKeepsLogicalNameSeparate() {
        assertEquals("Scout_Alice", CitizenNames.format("Scout_", "Alice"));
        assertEquals("Alice", CitizenNames.format("", "Alice"));
        assertEquals("NPC_Alice", CitizenNames.format(null, "Alice"));
        assertEquals("  Иван", CitizenNames.format("  ", "Иван"));
        assertThrows(NullPointerException.class, () -> CitizenNames.format("Scout_", null));
    }

    @Test
    void matchesOnlinePlayerUsernamesIgnoringCase() {
        assertTrue(CitizenNames.matchesUsername("NPC_Alice", "npc_alice"));
        assertTrue(CitizenNames.matchesUsername("NPC_Alice", "NPC_ALICE"));
        assertFalse(CitizenNames.matchesUsername("NPC_Alice", "NPC_Alicia"));
        assertFalse(CitizenNames.matchesUsername("NPC_Alice", null));
        assertFalse(CitizenNames.matchesUsername(null, "NPC_Alice"));
        assertFalse(CitizenNames.matchesUsername(null, null));
    }

    private static String prefixWithValue(Object value) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("appearance", "namePrefix").raw(value);
        return CitizenNames.prefix(root);
    }
}
