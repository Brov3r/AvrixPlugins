package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogueTextTest {

    @Test
    void explicitHashFormsAreRecognizedForSelectionCloseAndInput() {
        DialogueText.Explicit choice = DialogueText.parseExplicit(" #1 ");
        assertNotNull(choice);
        assertEquals(DialogueText.ExplicitKind.CHOICE, choice.kind());
        assertEquals(1, choice.choice());

        DialogueText.Explicit close = DialogueText.parseExplicit("#0");
        assertNotNull(close);
        assertEquals(DialogueText.ExplicitKind.CLOSE, close.kind());
        assertEquals(0, close.choice());

        DialogueText.Explicit input = DialogueText.parseExplicit("#> show me your goods");
        assertNotNull(input);
        assertEquals(DialogueText.ExplicitKind.INPUT, input.kind());
        assertEquals("show me your goods", input.payload());

        DialogueText.Explicit compact = DialogueText.parseExplicit("#>hello");
        assertNotNull(compact);
        assertEquals("hello", compact.payload());

        assertNull(DialogueText.parseExplicit("#"));
        assertNull(DialogueText.parseExplicit("# 1"));
        assertNull(DialogueText.parseExplicit("#x"));
        assertNull(DialogueText.parseExplicit("1"));
    }

    @Test
    void malformedHashNumericFormsAreReservedWithoutSelectingChoiceOne() {
        for (String malformed : List.of("#1 no", "#01", "#1other", "#10", "#0extra")) {
            DialogueText.Explicit explicit = DialogueText.parseExplicit(malformed);
            assertNotNull(explicit, malformed);
            assertEquals(DialogueText.ExplicitKind.MALFORMED, explicit.kind(), malformed);
            assertEquals(0, explicit.choice(), malformed);
        }
    }

    @Test
    void singleDigitsAndNameSuffixesAreParsedForActiveSessions() {
        assertEquals(3, DialogueText.singleDigit(" 3 "));
        assertEquals(0, DialogueText.singleDigit("0"));
        assertEquals(-1, DialogueText.singleDigit("10"));
        assertEquals(-1, DialogueText.singleDigit("x"));

        assertEquals("Bob", DialogueText.addressee("Bob, hello!"));
        assertEquals("Bob", DialogueText.addressee("Bob"));
        assertEquals("Bobby", DialogueText.addressee("Bobby, hello!"));
        assertNull(DialogueText.addressee("Bob's shop"));
        assertNull(DialogueText.addressee(" , hello"));

        assertEquals("show me your goods",
                DialogueText.suffixAfterName("Bob, show me your goods", "Bob"));
        assertEquals("show me your goods",
                DialogueText.suffixAfterName("bob: show me your goods", "Bob"));
        assertEquals("", DialogueText.suffixAfterName("Bob", "Bob"));
        assertNull(DialogueText.suffixAfterName("Bobby, hello", "Bob"));
        assertNull(DialogueText.suffixAfterName("Alice, hello", "Bob"));
    }

    @Test
    void addresseeCandidatesResolveConfiguredPrefixAndRawExactNameInOrder() {
        assertEquals(List.of("Alice"), DialogueText.addresseeCandidates("Alice", "NPC_"));
        assertEquals(List.of("Alice", "NPC_Alice"),
                DialogueText.addresseeCandidates("NPC_Alice", "NPC_"));
        assertEquals(List.of("alice", "npc_alice"),
                DialogueText.addresseeCandidates("npc_alice, hello", "NPC_"));
        assertEquals(List.of("NPC_Alice"),
                DialogueText.addresseeCandidates("NPC_Alice", "Citizen_"));
        assertEquals(List.of("NPC_Alice"), DialogueText.addresseeCandidates("NPC_Alice", ""));
        assertEquals(List.of("Alice", "Cit"),
                DialogueText.addresseeCandidates("Cit Alice", "Cit "));
        assertEquals(List.of("NPC_"), DialogueText.addresseeCandidates("NPC_", "NPC_"));
        assertTrue(DialogueText.addresseeCandidates("NPC_Alice's", "NPC_").isEmpty());
        assertTrue(DialogueText.addresseeCandidates(" , hello", "NPC_").isEmpty());
        assertTrue(DialogueText.addresseeCandidates(null, "NPC_").isEmpty());
    }

    @Test
    void exactNameCandidatesRequireTheWholeTrimmedText() {
        assertEquals(List.of("Alice", "NPC_Alice"),
                DialogueText.exactNameCandidates("  NPC_Alice  ", "NPC_"));
        assertEquals(List.of("Alice"), DialogueText.exactNameCandidates("Alice", "NPC_"));
        assertEquals(List.of("NPC_Alice"),
                DialogueText.exactNameCandidates("NPC_Alice", "Citizen_"));
        assertEquals(List.of("Alice"),
                DialogueText.exactNameCandidates("Cit Alice", "Cit "));
        assertTrue(DialogueText.exactNameCandidates("Alice, hello", "NPC_").isEmpty());
        assertTrue(DialogueText.exactNameCandidates("Alice hello", "NPC_").isEmpty());
        assertTrue(DialogueText.exactNameCandidates("#> Alice", "NPC_").isEmpty());
        assertTrue(DialogueText.exactNameCandidates("NPC_Alice's", "NPC_").isEmpty());
        assertTrue(DialogueText.exactNameCandidates("", "NPC_").isEmpty());
    }

    @Test
    void formatPageNumbersOptionsAndMentionsInputPrefix() {
        DialoguePage options = DialoguePage.withOptions("Choose", List.of(
                new DialogueOption("First", "first"),
                new DialogueOption("Second", "second")));
        String formatted = DialogueText.formatPage(options);
        assertTrue(formatted.contains("Choose"));
        assertTrue(formatted.contains("1. First"));
        assertTrue(formatted.contains("2. Second"));
        assertFalse(formatted.contains("#>"));

        DialoguePage input = new DialoguePage("Type", List.of(), "action");
        assertTrue(DialogueText.formatPage(input).contains("#>"));
    }

    @Test
    void formatPageUsesConfiguredTemplatesAndAppliesPlaceholdersOnce() {
        DialoguePage page = DialoguePage.withOptions("Choose", List.of(
                new DialogueOption("First", "first")));
        String formatted = DialogueText.formatPage(page, "[{0}] {1}", "Custom hint");
        assertTrue(formatted.contains("[1] First"));
        assertFalse(formatted.contains("Custom hint"));

        DialoguePage input = new DialoguePage("Type", List.of(), "action");
        assertTrue(DialogueText.formatPage(input, "[{0}] {1}", "Custom hint")
                .contains("Custom hint"));
        assertEquals("[1] First", DialogueText.formatDetails(page, "[{0}] {1}", "Custom hint"));
        assertTrue(DialogueText.formatDetails(input, "[{0}] {1}", "Custom hint")
                .contains("Custom hint"));
        assertEquals("", DialogueText.formatDetails(DialoguePage.terminal("Done"),
                "[{0}] {1}", "Custom hint"));
        assertEquals("Value {1}", DialogueText.applyTemplate("{0}", "Value {1}"));
        assertEquals("{2} and A", DialogueText.applyTemplate("{2} and {0}", "A"));
    }
}
