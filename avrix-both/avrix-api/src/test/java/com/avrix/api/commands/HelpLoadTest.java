package com.avrix.api.commands;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HelpLoadTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(HelpLoadTest.class);

    private static final int COMMANDS = 10_000;
    private static final int PAGE_SIZE = 10;
    private static final int PAGES = 500;
    private static final int NAME_BASE = 10_000;
    private static final long NANOS_PER_MICRO = 1_000L;
    private static final Command SHARED_COMMAND = context -> "ok";

    @Test
    void paginatesTenThousandCommandsThroughTheLastPage() {
        Object owner = new Object();
        CommandSource source = CommandSource.rcon();
        boolean firstPublished = false;
        long registerUs;
        long pageUs;
        long warm100Us;
        String lastPage;
        String warmPage = null;

        try {
            assertThat(CommandManager.getDescriptors())
                    .as("preexisting commands would change the expected page count")
                    .isEmpty();
            long registerStart = System.nanoTime();
            for (int index = 0; index < COMMANDS; index++) {
                CommandMetadata metadata = CommandMetadata.builder()
                        .name(name(index))
                        .prefix("!")
                        .aliases(alias(index))
                        .description("Mass command " + index)
                        .scope(scope(index))
                        .build();
                CommandManager.register(owner, SHARED_COMMAND, metadata);
            }
            firstPublished = CommandManager.isCommandRegistered("!mass10000");
            registerUs = elapsedMicros(registerStart);

            long pageStart = System.nanoTime();
            lastPage = CommandHelpPages.render("500", source, List.of());
            pageUs = elapsedMicros(pageStart);

            long warmStart = System.nanoTime();
            for (int page = 1; page <= 100; page++) {
                warmPage = CommandHelpPages.render(String.valueOf(page), source, List.of());
            }
            warm100Us = elapsedMicros(warmStart);

            LOGGER.info("HELP_LOAD commands={} registerUs={} pageUs={} warm100Us={}",
                    COMMANDS, registerUs, pageUs, warm100Us);

            assertThat(firstPublished).isTrue();
            assertPage(lastPage, 500, lastPageNames(), false);
            assertPage(CommandHelpPages.render("1", source, List.of()), 1, firstPageNames(), true);
            List<String> pageHundred = pageNames(100);
            assertThat(warmPage)
                    .isNotNull()
                    .contains("Commands (page 100/" + PAGES + ")")
                    .contains("* !" + pageHundred.getFirst())
                    .contains("* !" + pageHundred.getLast());

            assertThat(CommandHelpPages.render("501", source, List.of()))
                    .isEqualTo("Page must be between 1 and " + PAGES + ".");
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }

    private static void assertPage(String page, int number, List<String> expectedNames, boolean hasNextPage) {
        assertThat(page).doesNotContain("massalias");
        List<String> lines = lines(page);
        assertThat(lines.getFirst()).isEqualTo("Commands (page " + number + "/" + PAGES + ")");
        List<String> entries = lines.stream().skip(1).filter(line -> line.startsWith("* ")).toList();
        assertThat(entries).hasSize(PAGE_SIZE);
        for (int index = 0; index < expectedNames.size(); index++) {
            assertThat(entries.get(index)).startsWith("* !" + expectedNames.get(index));
        }
        List<String> footers = lines.stream().skip(1).filter(line -> !line.startsWith("* ")).toList();
        if (hasNextPage) {
            assertThat(footers).containsExactly("/help " + (number + 1));
        } else {
            assertThat(footers).isEmpty();
        }
    }

    private static List<String> lines(String text) {
        assertThat(text).isNotNull();
        return text.lines()
                .map(String::strip)
                .filter(line -> !line.isBlank())
                .toList();
    }

    private static List<String> firstPageNames() {
        return pageNames(1);
    }

    private static List<String> lastPageNames() {
        return pageNames(PAGES);
    }

    private static List<String> pageNames(int page) {
        List<String> visible = visibleNames();
        int from = (page - 1) * PAGE_SIZE;
        return visible.subList(from, from + PAGE_SIZE);
    }

    private static List<String> visibleNames() {
        List<String> names = new ArrayList<>(COMMANDS / 2);
        for (int index = 0; index < COMMANDS; index++) {
            if (scope(index) == CommandScope.CONSOLE) {
                names.add(name(index));
            }
        }
        return names;
    }

    private static CommandScope scope(int index) {
        return index % 2 == 0 ? CommandScope.CHAT : CommandScope.CONSOLE;
    }

    private static String name(int index) {
        // The fixed five-digit suffix keeps lexicographic order identical to numeric order.
        return "mass" + (NAME_BASE + index);
    }

    private static String alias(int index) {
        return "massalias" + (NAME_BASE + index);
    }

    private static long elapsedMicros(long startNanos) {
        return (System.nanoTime() - startNanos) / NANOS_PER_MICRO;
    }
}
