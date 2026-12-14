package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialoguePageTest {

    @Test
    void terminalPageHasNoOptionsAndNoInput() {
        DialoguePage page = DialoguePage.terminal("Goodbye");

        assertEquals("Goodbye", page.text());
        assertTrue(page.options().isEmpty());
        assertEquals("", page.input());
        assertThrows(UnsupportedOperationException.class,
                () -> page.options().add(new DialogueOption("Buy", "buy")));
    }

    @Test
    void optionsPageCopiesOptionsAndPreservesOrder() {
        List<DialogueOption> source = new ArrayList<>(List.of(
                new DialogueOption("Buy", "buy"),
                new DialogueOption("Leave", "leave")));
        DialoguePage page = DialoguePage.withOptions("What now?", source);
        source.add(new DialogueOption("Sell", "sell"));

        assertEquals("What now?", page.text());
        assertEquals("", page.input());
        assertEquals(List.of(new DialogueOption("Buy", "buy"),
                new DialogueOption("Leave", "leave")), page.options());
        assertThrows(UnsupportedOperationException.class,
                () -> page.options().add(new DialogueOption("Sell", "sell")));
    }

    @Test
    void pageAcceptsFreeFormInputActionIdentifier() {
        DialoguePage page = new DialoguePage("Enter amount", List.of(), "market:set-amount");

        assertEquals("market:set-amount", page.input());
        assertTrue(page.options().isEmpty());
    }

    @Test
    void pageAcceptsMaximumNumberOfOptionsButRejectsMore() {
        List<DialogueOption> nine = new ArrayList<>();
        for (int index = 0; index < 9; index++) {
            nine.add(new DialogueOption("Option " + index, "option-" + index));
        }
        assertEquals(9, DialoguePage.withOptions("Many", nine).options().size());

        List<DialogueOption> ten = new ArrayList<>(nine);
        ten.add(new DialogueOption("Option 9", "option-9"));
        assertThrows(IllegalArgumentException.class,
                () -> DialoguePage.withOptions("Too many", ten));
    }

    @Test
    void pageRejectsDuplicateOptionKeys() {
        List<DialogueOption> options = List.of(
                new DialogueOption("Buy", "select"),
                new DialogueOption("Sell", "select"));

        assertThrows(IllegalArgumentException.class,
                () -> DialoguePage.withOptions("Duplicate", options));
    }

    @Test
    void pageRejectsMixedOptionsAndInput() {
        List<DialogueOption> options = List.of(new DialogueOption("Buy", "buy"));

        assertThrows(IllegalArgumentException.class,
                () -> new DialoguePage("Mixed", options, "market:action"));
        assertThrows(IllegalArgumentException.class,
                () -> new DialoguePage("Blank input", List.of(), "   "));
    }

    @Test
    void pageRejectsNullArgumentsAndOptions() {
        assertThrows(NullPointerException.class, () -> DialoguePage.terminal(null));
        assertThrows(NullPointerException.class,
                () -> DialoguePage.withOptions(null, List.of()));
        assertThrows(NullPointerException.class,
                () -> DialoguePage.withOptions("Text", null));
        assertThrows(NullPointerException.class,
                () -> new DialoguePage("Text", List.of(), null));
        List<DialogueOption> withNull = new ArrayList<>();
        withNull.add(new DialogueOption("Buy", "buy"));
        withNull.add(null);
        assertThrows(NullPointerException.class,
                () -> DialoguePage.withOptions("Text", withNull));
    }

    @Test
    void optionRequiresNonBlankLabelAndKey() {
        DialogueOption option = new DialogueOption("Buy", "buy");
        assertEquals("Buy", option.label());
        assertEquals("buy", option.key());
        assertTrue(option.aliases().isEmpty());
        assertFalse(option.exactOnly());

        assertThrows(NullPointerException.class, () -> new DialogueOption(null, "buy"));
        assertThrows(NullPointerException.class, () -> new DialogueOption("Buy", null));
        assertThrows(IllegalArgumentException.class, () -> new DialogueOption(" ", "buy"));
        assertThrows(IllegalArgumentException.class, () -> new DialogueOption("Buy", ""));
        assertThrows(IllegalArgumentException.class, () -> new DialogueOption("Buy", "  "));
    }

    @Test
    void optionCopiesAliasesIntoImmutableBoundedList() {
        List<String> source = new ArrayList<>(List.of("trade", "buy items"));
        DialogueOption option = new DialogueOption("Buy", "buy", source);
        source.add("shop");

        assertEquals(List.of("trade", "buy items"), option.aliases());
        assertFalse(option.exactOnly());
        assertThrows(UnsupportedOperationException.class, () -> option.aliases().add("shop"));

        List<String> maximum = new ArrayList<>();
        for (int index = 0; index < 32; index++) {
            maximum.add("alias-" + index);
        }
        assertEquals(32, new DialogueOption("Buy", "buy", maximum).aliases().size());
        maximum.add("alias-32");
        assertThrows(IllegalArgumentException.class,
                () -> new DialogueOption("Buy", "buy", maximum));
    }

    @Test
    void optionFourArgConstructorConfiguresExactOnly() {
        DialogueOption exact = new DialogueOption("Pay", "pay", List.of("confirm"), true);

        assertEquals("Pay", exact.label());
        assertEquals("pay", exact.key());
        assertEquals(List.of("confirm"), exact.aliases());
        assertTrue(exact.exactOnly());
        assertFalse(new DialogueOption("Pay", "pay", List.of("confirm"), false).exactOnly());
    }

    @Test
    void optionRejectsNullAliasesAndBlankAliases() {
        assertThrows(NullPointerException.class, () -> new DialogueOption("Buy", "buy", null));
        List<String> withNull = new ArrayList<>();
        withNull.add("trade");
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> new DialogueOption("Buy", "buy", withNull));
        assertThrows(IllegalArgumentException.class,
                () -> new DialogueOption("Buy", "buy", List.of("")));
        assertThrows(IllegalArgumentException.class,
                () -> new DialogueOption("Buy", "buy", List.of(" ")));
        assertThrows(IllegalArgumentException.class,
                () -> new DialogueOption("Buy", "buy", List.of("trade", "  "), true));
    }

    @Test
    void contextRequiresPlayerAndCitizen() {
        Citizen npc = new Citizen(UUID.randomUUID(), "Alice", false, List.of(), "", 0f, 0f, 0, 0f);

        assertThrows(NullPointerException.class, () -> new DialogueContext(null, npc));
        assertThrows(NullPointerException.class, () -> new DialogueContext(null, null));
    }
}
