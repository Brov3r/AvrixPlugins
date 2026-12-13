package com.avrix.api.commands;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;
import zombie.core.Translator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;

/**
 * Verifies that one help page translates only its visible descriptions and re-reads changed text.
 */
class HelpTranslationTest {

    private static final Object OWNER = new Object();
    private static final String PREFIX = "!";
    private static final int COMMANDS = 25;
    private static final int FIRST_VISIBLE = 21;

    @Test
    void translatesOnlyVisibleDescriptionsAndRefreshesChangedText() {
        Map<String, String> texts = new HashMap<>();
        List<String> translatedKeys = new ArrayList<>();

        try (MockedStatic<Translator> translations = mockStatic(Translator.class, invocation -> {
            if ("getTextOrNull".equals(invocation.getMethod().getName())) {
                String key = invocation.getArgument(0);
                translatedKeys.add(key);
                return texts.get(key);
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        })) {
            try {
                for (int index = 1; index <= COMMANDS; index++) {
                    String name = name(index);
                    texts.put(descriptionKey(index), "description-" + name);
                    texts.put(usageKey(index), "usage-" + name);
                    CommandMetadata metadata = CommandMetadata.builder()
                            .name(name)
                            .prefix(PREFIX)
                            .description(descriptionKey(index))
                            .usage(usageKey(index))
                            .build();
                    CommandManager.register(OWNER, context -> "ok", metadata);
                }
                assertThat(translatedKeys).isEmpty();

                String page = CommandHelpPages.render("3", CommandSource.rcon(), List.of());

                assertThat(page).startsWith("Commands (page 3/3)");
                assertThat(page.lines().filter(line -> line.startsWith("* ")).count())
                        .isEqualTo(COMMANDS - FIRST_VISIBLE + 1);
                for (int index = 1; index < FIRST_VISIBLE; index++) {
                    assertThat(page).doesNotContain("description-" + name(index));
                }
                for (int index = FIRST_VISIBLE; index <= COMMANDS; index++) {
                    String name = name(index);
                    assertThat(page).contains("* " + PREFIX + name + " : description-" + name);
                }
                assertThat(page).doesNotContain("usage-").doesNotContain("UI_");
                assertThat(translatedKeys).containsExactlyInAnyOrderElementsOf(visibleDescriptionKeys());

                translatedKeys.clear();
                for (int index = FIRST_VISIBLE; index <= COMMANDS; index++) {
                    texts.put(descriptionKey(index), "refreshed-" + name(index));
                }

                String refreshed = CommandHelpPages.render("3", CommandSource.rcon(), List.of());

                assertThat(refreshed).startsWith("Commands (page 3/3)");
                for (int index = FIRST_VISIBLE; index <= COMMANDS; index++) {
                    String name = name(index);
                    assertThat(refreshed)
                            .contains("* " + PREFIX + name + " : refreshed-" + name)
                            .doesNotContain("description-" + name);
                }
                assertThat(refreshed).doesNotContain("usage-").doesNotContain("UI_");
                assertThat(translatedKeys).containsExactlyInAnyOrderElementsOf(visibleDescriptionKeys());
            } finally {
                CommandManager.unregisterAll(OWNER);
            }
        }
    }

    private static String name(int index) {
        return "%02d".formatted(index);
    }

    private static String descriptionKey(int index) {
        return "UI_HelpTranslationDescription" + name(index);
    }

    private static String usageKey(int index) {
        return "UI_HelpTranslationUsage" + name(index);
    }

    private static List<String> visibleDescriptionKeys() {
        List<String> keys = new ArrayList<>();
        for (int index = FIRST_VISIBLE; index <= COMMANDS; index++) {
            keys.add(descriptionKey(index));
        }
        return keys;
    }
}
