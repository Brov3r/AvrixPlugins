package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultDialogueProviderTest {

    @Test
    void builtInProviderOffersNeutralOptionsWithRussianAndEnglishAliases() {
        DefaultDialogueProvider provider = new DefaultDialogueProvider();
        DialoguePage page = provider.initialPage();

        assertFalse(page.text().isBlank());
        assertEquals(2, page.options().size());
        assertTrue(page.input().isEmpty());
        Set<String> keys = page.options().stream()
                .map(DialogueOption::key)
                .collect(Collectors.toSet());
        assertEquals(Set.of("directions", "goodbye"), keys);
        for (DialogueOption option : page.options()) {
            assertFalse(option.label().isBlank());
            assertTrue(option.aliases().stream().anyMatch(alias -> alias.chars()
                    .anyMatch(character -> character >= 0x0400 && character <= 0x04FF)));
            assertTrue(option.aliases().stream().anyMatch(alias -> alias.chars()
                    .anyMatch(character -> (character >= 'a' && character <= 'z')
                            || (character >= 'A' && character <= 'Z'))));
        }
    }
}
