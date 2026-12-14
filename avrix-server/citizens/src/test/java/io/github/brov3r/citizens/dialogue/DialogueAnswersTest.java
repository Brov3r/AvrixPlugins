package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DialogueAnswersTest {

    @Test
    void numericInputSelectsOptionAndZeroCloses() {
        DialoguePage page = page(
                new DialogueOption("Buy", "buy"),
                new DialogueOption("Sell", "sell"),
                new DialogueOption("Leave", "leave"));

        assertEquals(1, DialogueAnswers.match(page, "1"));
        assertEquals(2, DialogueAnswers.match(page, " #2 "));
        assertEquals(0, DialogueAnswers.match(page, "0"));
        assertEquals(0, DialogueAnswers.match(page, "#0"));
        assertEquals(3, DialogueAnswers.match(page, "3"));
        assertEquals(-1, DialogueAnswers.match(page, "4"));
        assertEquals(-1, DialogueAnswers.match(page, "01"));

        DialoguePage terminal = DialoguePage.terminal("Goodbye");
        assertEquals(0, DialogueAnswers.match(terminal, "#0"));
        assertEquals(-1, DialogueAnswers.match(terminal, "1"));
    }

    @Test
    void exactOnlyOptionAcceptsOnlyNumber() {
        DialoguePage page = page(
                new DialogueOption("Buy", "buy"),
                new DialogueOption("Confirm", "confirm", List.of("yes"), true));

        assertEquals(2, DialogueAnswers.match(page, "#2"));
        assertEquals(1, DialogueAnswers.match(page, "buy"));
        assertEquals(-1, DialogueAnswers.match(page, "confirm"));
        assertEquals(-1, DialogueAnswers.match(page, "yes"));
    }

    @Test
    void matchesLabelsIgnoringCasePunctuationAndYo() {
        DialoguePage page = page(
                new DialogueOption("Buy now", "buy"),
                new DialogueOption("Ещё вопросы", "more"),
                new DialogueOption("Don't leave", "stay"),
                new DialogueOption("Trade-in", "trade"));

        assertEquals(1, DialogueAnswers.match(page, "  BUY, now!  "));
        assertEquals(2, DialogueAnswers.match(page, "еще вопросы"));
        assertEquals(2, DialogueAnswers.match(page, "ЕЩЁ, ВОПРОСЫ?!"));
        assertEquals(3, DialogueAnswers.match(page, "dont leave"));
        assertEquals(3, DialogueAnswers.match(page, "don’t, leave!"));
        assertEquals(4, DialogueAnswers.match(page, "trade in"));
    }

    @Test
    void matchesReorderedWordsAndPoliteFillers() {
        DialoguePage page = page(
                new DialogueOption("Buy bread now", "buy"),
                new DialogueOption("Поговорить с торговцем", "talk"));

        assertEquals(1, DialogueAnswers.match(page, "please now bread buy"));
        assertEquals(1, DialogueAnswers.match(page, "Could you buy bread now, please?"));
        assertEquals(1, DialogueAnswers.match(page, "buy bread now, thank you"));
        assertEquals(2, DialogueAnswers.match(page,
                "пожалуйста, с торговцем поговорить"));
        assertEquals(2, DialogueAnswers.match(page,
                "будьте добры, с торговцем поговорить"));
    }

    @Test
    void matchesAliasesAndTreatsEqualAliasesAsAmbiguous() {
        DialoguePage aliases = page(
                new DialogueOption("Trade", "trade", List.of("shop", "поторговать")),
                new DialogueOption("Leave", "leave", List.of("exit")));

        assertEquals(1, DialogueAnswers.match(aliases, "SHOP!"));
        assertEquals(1, DialogueAnswers.match(aliases, "поторговать"));
        assertEquals(2, DialogueAnswers.match(aliases, "exit"));

        DialoguePage shared = page(
                new DialogueOption("Buy", "buy", List.of("deal")),
                new DialogueOption("Sell", "sell", List.of("deal")));
        assertEquals(-2, DialogueAnswers.match(shared, "deal"));
    }

    @Test
    void matchesMinorTyposOnlyOnLongWords() {
        DialoguePage page = page(
                new DialogueOption("Market", "market"),
                new DialogueOption("Goodbye", "goodbye"),
                new DialogueOption("Buy", "buy"),
                new DialogueOption("Trade", "trade"));

        assertEquals(1, DialogueAnswers.match(page, "markte"));
        assertEquals(2, DialogueAnswers.match(page, "goodby"));
        assertEquals(-1, DialogueAnswers.match(page, "guy"));
        assertEquals(-1, DialogueAnswers.match(page, "trace"));
    }

    @Test
    void rejectsTyposInWordsContainingDigits() {
        DialoguePage page = page(new DialogueOption("Buy 12345678", "buy"));

        assertEquals(1, DialogueAnswers.match(page, "buy 12345678"));
        assertEquals(-1, DialogueAnswers.match(page, "buy 12345679"));
    }

    @Test
    void conservativeAgainstNearWordsAndRussianNegation() {
        DialoguePage page = page(
                new DialogueOption("Купить", "buy"),
                new DialogueOption("Уйти", "leave"));

        assertEquals(-1, DialogueAnswers.match(page, "покупка?"));
        assertEquals(1, DialogueAnswers.match(page, "купить"));
        assertEquals(2, DialogueAnswers.match(page, "уйти"));
        assertEquals(-1, DialogueAnswers.match(page, "курить"));
        assertEquals(-1, DialogueAnswers.match(page, "не купить"));
        assertEquals(-1, DialogueAnswers.match(page, "никогда не уйти"));
        assertEquals(-1, DialogueAnswers.match(page, "купить сейчас"));
    }

    @Test
    void russianMatchesPoliteFillerYoAndLongWordTypo() {
        DialoguePage page = page(
                new DialogueOption("Поговорить", "talk"),
                new DialogueOption("Ещё вопросы", "more"));

        assertEquals(1, DialogueAnswers.match(page, "пожалуйста, поговорить!"));
        assertEquals(2, DialogueAnswers.match(page, "еще вопросы"));
        assertEquals(1, DialogueAnswers.match(page, "поговарить"));
        assertEquals(1, DialogueAnswers.match(page, "будьте добры, поговарить"));
    }

    @Test
    void ambiguousLabelsReturnMinusTwo() {
        DialoguePage page = page(
                new DialogueOption("Buy now", "buy"),
                new DialogueOption("Now buy!", "buy-alt"));
        assertEquals(-2, DialogueAnswers.match(page, "buy now"));
        assertEquals(-2, DialogueAnswers.match(page, "now, buy"));

        DialoguePage labelAndAlias = page(
                new DialogueOption("Trade", "trade"),
                new DialogueOption("Shop", "shop", List.of("trade")));
        assertEquals(-2, DialogueAnswers.match(labelAndAlias, "trade"));
    }

    @Test
    void rejectsSubstringsChatterAndBlankInput() {
        DialoguePage page = page(
                new DialogueOption("Open shop", "open"),
                new DialogueOption("Buy", "buy"));

        assertEquals(1, DialogueAnswers.match(page, "open shop"));
        assertEquals(-1, DialogueAnswers.match(page, "shop"));
        assertEquals(-1, DialogueAnswers.match(page, "open"));
        assertEquals(-1, DialogueAnswers.match(page, "open shop now"));
        assertEquals(-1, DialogueAnswers.match(page, "I would like to open shop"));
        assertEquals(-1, DialogueAnswers.match(page, "   "));
        assertEquals(-1, DialogueAnswers.match(page, "..."));
    }

    @Test
    void rejectsNegatedAndOppositePhrases() {
        DialoguePage page = page(
                new DialogueOption("Buy", "buy"),
                new DialogueOption("Leave", "leave"));

        assertEquals(1, DialogueAnswers.match(page, "buy"));
        assertEquals(-1, DialogueAnswers.match(page, "not buy"));
        assertEquals(-1, DialogueAnswers.match(page, "don't buy"));
        assertEquals(-1, DialogueAnswers.match(page, "never buy"));
        assertEquals(2, DialogueAnswers.match(page, "leave"));
        assertEquals(-1, DialogueAnswers.match(page, "don't leave"));

        DialoguePage warning = page(new DialogueOption("Do not disturb", "disturb"));
        assertEquals(1, DialogueAnswers.match(warning, "do not disturb"));
        assertEquals(-1, DialogueAnswers.match(warning, "disturb"));
    }

    @Test
    void ambiguousYesNoIsNotGuessed() {
        DialoguePage yesNo = page(
                new DialogueOption("Yes", "yes"),
                new DialogueOption("No", "no"));
        assertEquals(1, DialogueAnswers.match(yesNo, "yes"));
        assertEquals(2, DialogueAnswers.match(yesNo, "no, please"));

        DialoguePage confirm = page(
                new DialogueOption("Confirm", "confirm"),
                new DialogueOption("Cancel", "cancel"));
        assertEquals(-1, DialogueAnswers.match(confirm, "yes"));
        assertEquals(-1, DialogueAnswers.match(confirm, "да"));
    }

    @Test
    void rejectsInputsLongerThanLimitAndNulls() {
        DialoguePage page = page(new DialogueOption("Buy", "buy"));
        String withinLimit = "please ".repeat(24) + "buy";
        String tooLong = "please ".repeat(26) + "buy";

        assertEquals(1, DialogueAnswers.match(page, withinLimit));
        assertEquals(-1, DialogueAnswers.match(page, tooLong));
        assertThrows(NullPointerException.class, () -> DialogueAnswers.match(null, "buy"));
        assertThrows(NullPointerException.class, () -> DialogueAnswers.match(page, null));
    }

    private static DialoguePage page(DialogueOption... options) {
        return DialoguePage.withOptions("Choose", List.of(options));
    }
}
