package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.GeneralSettings;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.text.VariantSelector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

class MessageDispatcherTest {
    private static final String BASE_COLOR = "#D6D6D6";

    @Test
    void partialKillDeliveryReportsFailureAndKeepsSubstitutedChunks() {
        List<String> submissions = new ArrayList<>();
        MessageDispatcher dispatcher = dispatcher(false, chunk -> {
            submissions.add(chunk);
            return submissions.size() == 1;
        });

        boolean delivered = dispatcher.sendBroadcast(
                "kill",
                List.of(new MessageTemplate("<KILLER> killed\n<VICTIM> with <WEAPON>", "")),
                Map.of("KILLER", "Alice", "VICTIM", "Bob", "WEAPON", "Axe")
        );

        assertThat(delivered).isFalse();
        assertThat(submissions).hasSize(2);
        assertThat(submissions.get(0)).contains("Alice");
        assertThat(submissions.get(1)).contains("Bob", "Axe");
        assertThat(String.join("", submissions))
                .doesNotContain("<KILLER>", "<VICTIM>", "<WEAPON>");
    }

    @Test
    void emptyKillVariantListIsNotBroadcast() {
        AtomicInteger submissions = new AtomicInteger();
        MessageDispatcher dispatcher = dispatcher(false, chunk -> {
            submissions.incrementAndGet();
            return true;
        });

        boolean delivered = dispatcher.sendBroadcast(
                "kill",
                List.of(),
                Map.of("KILLER", "Alice", "VICTIM", "Bob")
        );

        assertThat(delivered).isFalse();
        assertThat(submissions).hasValue(0);
    }

    @Test
    void appliesAvrixColorSpanAcrossLinesWithConfiguredBaseColor() {
        List<String> submissions = new ArrayList<>();
        MessageDispatcher dispatcher = dispatcher(true, chunk -> {
            submissions.add(chunk);
            return true;
        });

        boolean delivered = dispatcher.sendBroadcast(
                "kill",
                List.of(new MessageTemplate("<COLOR:#FF8000>Alice\nBob</COLOR>", "")),
                Map.of()
        );

        assertThat(delivered).isTrue();
        assertThat(submissions).hasSize(2);

        String baseColorTag = submissions.get(0).substring(0, submissions.get(0).indexOf('>') + 1);
        assertThat(baseColorTag).startsWith("<RGB:");
        assertThat(submissions).allSatisfy(chunk -> {
            assertThat(chunk).startsWith(baseColorTag);
            assertThat(chunk).contains("<PUSHRGB:");
            assertThat(chunk).doesNotContain("<COLOR", "</COLOR>");
        });
        assertThat(submissions.get(0))
                .contains("Alice")
                .doesNotContain("<POPRGB>");
        assertThat(submissions.get(1))
                .contains("Bob")
                .endsWith("<POPRGB>");
    }

    @Test
    void colorlessRenderingKeepsSubstitutedTextWithoutColorTags() {
        List<String> submissions = new ArrayList<>();
        MessageDispatcher dispatcher = dispatcher(false, chunk -> {
            submissions.add(chunk);
            return true;
        });

        boolean delivered = dispatcher.sendBroadcast(
                "join",
                List.of(new MessageTemplate("<COLOR:#FF0000><PLAYER></COLOR> joined <SERVERNAME>", "")),
                Map.of("PLAYER", "Alice", "SERVERNAME", "My Server")
        );

        assertThat(delivered).isTrue();
        assertThat(submissions).containsExactly("Alice joined My Server");
        assertThat(submissions.getFirst())
                .doesNotContain("<COLOR", "</COLOR>", "<RGB", "<PUSHRGB", "<POPRGB");
    }

    private static MessageDispatcher dispatcher(boolean colorsEnabled, Predicate<String> sender) {
        GeneralSettings general = new GeneralSettings(
                colorsEnabled,
                BASE_COLOR,
                "Bare hands",
                "Unknown",
                "Zombie",
                "Environment",
                "%.1f"
        );
        return new MessageDispatcher(general, new VariantSelector(), sender);
    }
}
