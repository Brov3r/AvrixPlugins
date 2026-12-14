package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Matches player input against the selectable options of a dialogue page.
 * <p>
 * Numeric input selects an option directly, while phrase input is matched conservatively against
 * option labels and aliases. Matching ignores case, punctuation, {@code ё}/{@code е}, word order,
 * and common polite fillers, and tolerates minor typos in long words.
 */
final class DialogueAnswers {

    private static final int MAX_INPUT_LENGTH = 180;
    private static final int NO_MATCH = -1;
    private static final int AMBIGUOUS = -2;
    private static final int CLOSE = 0;
    private static final int NOT_A_NUMBER = Integer.MIN_VALUE;
    private static final int TIER_NONE = 0;
    private static final int TIER_EXACT = 1;
    private static final int TIER_FUZZY = 2;
    private static final int MIN_TYPO_LENGTH = 6;
    private static final int MIN_SUBSTITUTION_TYPO_LENGTH = 8;
    private static final int MAX_FILLER_PHRASE_LENGTH = 3;

    private static final Set<String> FILLER_WORDS = Set.of(
            "please", "pls", "plz", "kindly", "thanks", "thx",
            "hello", "hi", "hey", "sir", "madam", "maam",
            "пожалуйста", "пож", "плиз", "спасибо", "благодарю",
            "привет", "здравствуйте", "здрасте", "извините", "извини",
            "простите", "прости", "скажите", "скажи", "подскажите",
            "слушай", "послушайте");

    private static final Set<String> FILLER_PHRASES = Set.of(
            "thank you",
            "could you", "would you", "can you", "excuse me",
            "good morning", "good afternoon", "good evening", "good day",
            "добрый день", "доброе утро", "добрый вечер",
            "будь добр", "будьте добры", "будьте любезны",
            "если можно", "если не трудно", "если не сложно");

    private static final Set<String> NEGATIONS = Set.of(
            "not", "no", "never", "dont", "doesnt", "didnt", "isnt", "arent",
            "wasnt", "werent", "wont", "cant", "cannot", "couldnt", "shouldnt",
            "wouldnt", "mustnt", "neednt", "without", "nobody", "nothing",
            "nowhere", "none", "neither", "nor",
            "не", "нет", "ни", "никогда", "нельзя", "ничего", "никого",
            "никому", "нигде", "никуда", "без");

    /**
     * Prevents instantiation of this utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private DialogueAnswers() {
        throw new UnsupportedOperationException("DialogueAnswers is a utility class.");
    }

    /**
     * Matches player text against the selectable options of a dialogue page.
     * <p>
     * Inputs longer than 180 characters, blank inputs, empty pages, and options marked
     * {@link DialogueOption#exactOnly()} do not participate in phrase matching.
     *
     * @param page dialogue page whose options are matched, must not be null
     * @param text raw player input, must not be null
     * @return 1-based index of the uniquely matched option, {@code 0} when the input requests
     *         closing the dialogue, {@code -1} when nothing matches, or {@code -2} when several
     *         options match with equal confidence
     * @throws NullPointerException if page or text is null
     */
    static int match(DialoguePage page, String text) {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(text, "text");
        if (text.length() > MAX_INPUT_LENGTH) {
            return NO_MATCH;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return NO_MATCH;
        }
        int numeric = matchNumeric(page.options().size(), trimmed);
        if (numeric != NOT_A_NUMBER) {
            return numeric;
        }

        List<String> inputTokens = tokenize(trimmed);
        if (inputTokens.isEmpty()) {
            return NO_MATCH;
        }
        List<TokenForm> inputForms = forms(inputTokens);
        List<DialogueOption> options = page.options();
        int exactMatch = 0;
        boolean exactAmbiguous = false;
        int fuzzyMatch = 0;
        boolean fuzzyAmbiguous = false;
        for (int index = 0; index < options.size(); index++) {
            DialogueOption option = options.get(index);
            if (option.exactOnly()) {
                continue;
            }
            int tier = phraseTier(option.label(), inputForms);
            if (tier != TIER_EXACT) {
                for (String alias : option.aliases()) {
                    int aliasTier = phraseTier(alias, inputForms);
                    if (aliasTier == TIER_EXACT) {
                        tier = TIER_EXACT;
                        break;
                    }
                    if (aliasTier == TIER_FUZZY) {
                        tier = TIER_FUZZY;
                    }
                }
            }
            int optionIndex = index + 1;
            if (tier == TIER_EXACT) {
                if (exactMatch == 0) {
                    exactMatch = optionIndex;
                } else {
                    exactAmbiguous = true;
                }
            } else if (tier == TIER_FUZZY) {
                if (fuzzyMatch == 0) {
                    fuzzyMatch = optionIndex;
                } else {
                    fuzzyAmbiguous = true;
                }
            }
        }

        if (exactMatch != 0) {
            return exactAmbiguous ? AMBIGUOUS : exactMatch;
        }
        if (fuzzyAmbiguous) {
            return AMBIGUOUS;
        }
        return fuzzyMatch != 0 ? fuzzyMatch : NO_MATCH;
    }

    /**
     * Interprets an exact single-digit numeric selection command.
     *
     * @param optionCount number of options available on the page
     * @param trimmed player input with surrounding whitespace removed
     * @return selected option index, {@code 0} to close, {@code -1} when out of range or for
     *         multi-digit numbers, or {@link #NOT_A_NUMBER} when the input is not a numeric command
     */
    private static int matchNumeric(int optionCount, String trimmed) {
        String digits = trimmed.startsWith("#") ? trimmed.substring(1) : trimmed;
        if (digits.length() != 1) {
            if (!digits.isEmpty() && isAsciiDigit(digits.charAt(0))) {
                return NO_MATCH;
            }
            return NOT_A_NUMBER;
        }
        char digit = digits.charAt(0);
        if (!isAsciiDigit(digit)) {
            return NOT_A_NUMBER;
        }
        int value = digit - '0';
        if (value == 0) {
            return CLOSE;
        }
        return value <= optionCount ? value : NO_MATCH;
    }

    /**
     * Checks whether a character is an ASCII decimal digit.
     *
     * @param character character to test
     * @return true for characters {@code 0} through {@code 9}
     */
    private static boolean isAsciiDigit(char character) {
        return character >= '0' && character <= '9';
    }

    /**
     * Tokenizes text into lowercase words, removing punctuation and normalizing {@code ё} to
     * {@code е}.
     *
     * @param value text to tokenize
     * @return ordered list of normalized tokens, possibly empty
     */
    private static List<String> tokenize(String value) {
        String lowered = value.toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < lowered.length(); index++) {
            char character = lowered.charAt(index);
            if (character == 'ё') {
                character = 'е';
            }
            if (isApostrophe(character)) {
                continue;
            }
            if (Character.isLetterOrDigit(character)) {
                current.append(character);
            } else if (current.length() > 0) {
                tokens.add(current.toString());
                current.setLength(0);
            }
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    /**
     * Checks whether a character is an apostrophe that should stay inside a word.
     *
     * @param character character to test
     * @return true for straight and typographic apostrophes
     */
    private static boolean isApostrophe(char character) {
        return character == '\'' || character == '\u2018' || character == '\u2019';
    }

    /**
     * Builds the raw token form and, when different, the polite-filler-stripped token form.
     *
     * @param tokens normalized tokens of a phrase
     * @return non-empty list of distinct token forms with pre-sorted token views
     */
    private static List<TokenForm> forms(List<String> tokens) {
        List<TokenForm> forms = new ArrayList<>(2);
        forms.add(formOf(tokens));
        List<String> stripped = stripFillers(tokens);
        if (!stripped.isEmpty() && !stripped.equals(tokens)) {
            forms.add(formOf(stripped));
        }
        return forms;
    }

    /**
     * Creates a token form with its tokens sorted once for order-insensitive comparisons.
     *
     * @param tokens normalized tokens of a phrase
     * @return token form holding original and sorted views
     */
    private static TokenForm formOf(List<String> tokens) {
        return new TokenForm(tokens, tokens.stream().sorted().toList());
    }

    /**
     * Removes common polite filler words and phrases from a token sequence.
     *
     * @param tokens normalized tokens of a phrase
     * @return tokens without polite fillers, possibly empty
     */
    private static List<String> stripFillers(List<String> tokens) {
        List<String> result = new ArrayList<>(tokens.size());
        int index = 0;
        while (index < tokens.size()) {
            int phraseLength = fillerPhraseLength(tokens, index);
            if (phraseLength > 0) {
                index += phraseLength;
            } else if (FILLER_WORDS.contains(tokens.get(index))) {
                index++;
            } else {
                result.add(tokens.get(index));
                index++;
            }
        }
        return result;
    }

    /**
     * Finds the longest polite filler phrase starting at the given token index.
     *
     * @param tokens normalized tokens of a phrase
     * @param start index of the first candidate token
     * @return length of the matched filler phrase in tokens, or {@code 0} when none matches
     */
    private static int fillerPhraseLength(List<String> tokens, int start) {
        int maxLength = Math.min(MAX_FILLER_PHRASE_LENGTH, tokens.size() - start);
        for (int length = maxLength; length >= 2; length--) {
            StringBuilder phrase = new StringBuilder(tokens.get(start));
            for (int offset = 1; offset < length; offset++) {
                phrase.append(' ').append(tokens.get(start + offset));
            }
            if (FILLER_PHRASES.contains(phrase.toString())) {
                return length;
            }
        }
        return 0;
    }

    /**
     * Determines how strongly a candidate label or alias matches the input forms.
     *
     * @param phrase option label or alias to compare
     * @param inputForms normalized input token forms
     * @return {@link #TIER_EXACT}, {@link #TIER_FUZZY}, or {@link #TIER_NONE}
     */
    private static int phraseTier(String phrase, List<TokenForm> inputForms) {
        List<String> targetTokens = tokenize(phrase);
        if (targetTokens.isEmpty()) {
            return TIER_NONE;
        }
        List<TokenForm> targetForms = forms(targetTokens);
        boolean fuzzy = false;
        for (TokenForm input : inputForms) {
            for (TokenForm target : targetForms) {
                if (input.tokens().size() != target.tokens().size()) {
                    continue;
                }
                if (hasNegation(input.tokens()) != hasNegation(target.tokens())) {
                    continue;
                }
                if (sameMultiset(input, target)) {
                    return TIER_EXACT;
                }
                if (similarMultiset(input, target)) {
                    fuzzy = true;
                }
            }
        }
        return fuzzy ? TIER_FUZZY : TIER_NONE;
    }

    /**
     * Checks whether any token is a negation marker.
     *
     * @param tokens normalized tokens of a phrase
     * @return true when the phrase contains a known negation
     */
    private static boolean hasNegation(List<String> tokens) {
        for (String token : tokens) {
            if (NEGATIONS.contains(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether two token forms contain the same tokens in any order.
     *
     * @param first first token form
     * @param second second token form
     * @return true when both forms have equal multisets of tokens
     */
    private static boolean sameMultiset(TokenForm first, TokenForm second) {
        if (first.tokens().size() != second.tokens().size()) {
            return false;
        }
        return first.sorted().equals(second.sorted());
    }

    /**
     * Checks whether two same-sized token forms match with reordering and minor long-word typos.
     *
     * @param first first token form
     * @param second second token form
     * @return true when tokens match exactly or with at most one minor typo per long word
     */
    private static boolean similarMultiset(TokenForm first, TokenForm second) {
        if (first.tokens().size() != second.tokens().size()) {
            return false;
        }
        if (similarInOrder(first.tokens(), second.tokens())) {
            return true;
        }
        return similarInOrder(first.sorted(), second.sorted());
    }

    /**
     * Checks pairwise token similarity while preserving list order.
     *
     * @param first first token list
     * @param second second token list
     * @return true when every token pair is equal or a minor typo match
     */
    private static boolean similarInOrder(List<String> first, List<String> second) {
        for (int index = 0; index < first.size(); index++) {
            if (!tokensSimilar(first.get(index), second.get(index))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether two tokens are equal or a minor typo apart.
     *
     * @param first first normalized token
     * @param second second normalized token
     * @return true when the tokens match exactly or within one allowed typo without digits
     */
    private static boolean tokensSimilar(String first, String second) {
        if (first.equals(second)) {
            return true;
        }
        if (containsDigit(first) || containsDigit(second)) {
            return false;
        }
        int firstLength = first.length();
        int secondLength = second.length();
        if (firstLength < MIN_TYPO_LENGTH || secondLength < MIN_TYPO_LENGTH) {
            return false;
        }
        if (Math.abs(firstLength - secondLength) > 1) {
            return false;
        }
        if (firstLength + 1 == secondLength) {
            return oneInsertionApart(first, second);
        }
        if (secondLength + 1 == firstLength) {
            return oneInsertionApart(second, first);
        }
        return oneSubstitutionOrTranspositionApart(first, second);
    }

    /**
     * Checks whether a token contains a digit, protecting numeric values from typo matching.
     *
     * @param token normalized token to inspect
     * @return true when the token contains at least one digit
     */
    private static boolean containsDigit(String token) {
        for (int index = 0; index < token.length(); index++) {
            if (Character.isDigit(token.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether a longer token becomes a shorter token by deleting one character.
     *
     * @param shorter shorter token
     * @param longer longer token
     * @return true when deleting one character from the longer token yields the shorter token
     */
    private static boolean oneInsertionApart(String shorter, String longer) {
        int shorterIndex = 0;
        int longerIndex = 0;
        boolean skipped = false;
        while (shorterIndex < shorter.length() && longerIndex < longer.length()) {
            if (shorter.charAt(shorterIndex) == longer.charAt(longerIndex)) {
                shorterIndex++;
                longerIndex++;
            } else if (skipped) {
                return false;
            } else {
                skipped = true;
                longerIndex++;
            }
        }
        return true;
    }

    /**
     * Checks whether equal-length tokens differ by one substitution or one adjacent transposition.
     *
     * @param first first token
     * @param second second token
     * @return true when the tokens are a single substitution or adjacent swap apart
     */
    private static boolean oneSubstitutionOrTranspositionApart(String first, String second) {
        int firstMismatch = -1;
        int secondMismatch = -1;
        int mismatches = 0;
        for (int index = 0; index < first.length(); index++) {
            if (first.charAt(index) != second.charAt(index)) {
                mismatches++;
                if (mismatches == 1) {
                    firstMismatch = index;
                } else if (mismatches == 2) {
                    secondMismatch = index;
                } else {
                    return false;
                }
            }
        }
        if (mismatches == 1) {
            return first.length() >= MIN_SUBSTITUTION_TYPO_LENGTH;
        }
        if (mismatches == 2) {
            return secondMismatch == firstMismatch + 1
                    && first.charAt(firstMismatch) == second.charAt(secondMismatch)
                    && first.charAt(secondMismatch) == second.charAt(firstMismatch);
        }
        return false;
    }

    /**
     * Normalized token form with tokens kept both in original and sorted order.
     *
     * @param tokens tokens in original order
     * @param sorted tokens sorted for order-insensitive comparison
     */
    private record TokenForm(List<String> tokens, List<String> sorted) {
    }
}
