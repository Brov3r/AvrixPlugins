package io.github.brov3r.chatx.ui.message;

import com.avrix.api.config.Config;
import com.lixui.graphics.Color;
import com.lixui.widget.control.RichLabel;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.settings.ChatFontSize;
import io.github.brov3r.chatx.ui.message.ChatMarkupParser.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatMentionsTest {
    private static final Color DEFAULT = Color.hex("#F2F2F2");
    private static final Color RED = Color.rgb(1f, 0f, 0f);
    private static final Color BLUE = Color.rgb(0f, 0f, 1f);
    private static final Color ACCENT = Color.hex("#FFC857");

    @Test
    void mentionsMatchFormattedUnicodeNamesIgnoringCase() {
        assertThat(ChatMentions.mentions("Привет, @Алиса!", "алиса")).isTrue();
        assertThat(ChatMentions.mentions("<RGB:1,0,0>@Bob<RGB:1,1,1>, hi", "bob")).isTrue();
        assertThat(ChatMentions.mentions("@Алиса", "Боб")).isFalse();
    }

    @Test
    void mentionsIgnoreEmailsPartialNamesAndBlankUsernames() {
        assertThat(ChatMentions.mentions("пишите на bob@example.com", "bob")).isFalse();
        assertThat(ChatMentions.mentions("hello@Bob", "Bob")).isFalse();
        assertThat(ChatMentions.mentions("не@Bob", "Bob")).isFalse();
        assertThat(ChatMentions.mentions("@Bobby", "Bob")).isFalse();
        assertThat(ChatMentions.mentions("@Bob", "  ")).isFalse();
        assertThat(ChatMentions.mentions(null, "Bob")).isFalse();
    }

    @Test
    void highlightAccentsFormattedNamesAndKeepsPunctuation() {
        List<Run> highlighted = ChatMentions.highlight(List.of(
                new Run("Привет, @Алиса и @Bob!", DEFAULT)));

        assertThat(highlighted).containsExactly(
                new Run("Привет, ", DEFAULT),
                new Run("@Алиса", ACCENT),
                new Run(" и ", DEFAULT),
                new Run("@Bob", ACCENT),
                new Run("!", DEFAULT));
    }

    @Test
    void highlightDoesNotAccentEmailOrPartialMention() {
        List<Run> runs = List.of(new Run("bob@example.com", DEFAULT), new Run("@Bobby", RED));

        assertThat(ChatMentions.highlight(runs)).containsExactlyElementsOf(runs);
    }

    @Test
    void highlightPreservesMarkupSizesAndSymbols() {
        List<Run> highlighted = ChatMentions.highlight(
                ChatMarkupParser.parse("<SIZE:large>@Bob [img=music]", DEFAULT));

        assertThat(highlighted).containsExactly(
                new Run("@Bob", ACCENT, ChatFontSize.LARGE),
                new Run(" ", DEFAULT, ChatFontSize.LARGE),
                new Run("\u266A", DEFAULT, ChatFontSize.LARGE, true));
    }

    @Test
    void highlightAccentsNamesSplitAcrossColoredRuns() {
        List<Run> highlighted = ChatMentions.highlight(List.of(
                new Run("Hi @Al", RED),
                new Run("ice!", BLUE)));

        assertThat(highlighted).containsExactly(
                new Run("Hi ", RED),
                new Run("@Al", ACCENT),
                new Run("ice", ACCENT),
                new Run("!", BLUE));
    }

    @Test
    void highlightDoesNotJoinRunsIntoAnEmailAddress() {
        List<Run> runs = List.of(new Run("bob", RED), new Run("@example.com", BLUE));

        assertThat(ChatMentions.highlight(runs)).containsExactlyElementsOf(runs);
    }

    @Test
    void highlightHandlesDottedAndHyphenatedNamesBeforeOtherMentions() {
        List<Run> highlighted = ChatMentions.highlight(List.of(
                new Run("@alice.smith-dev, meet @Bob.", DEFAULT)));

        assertThat(highlighted).containsExactly(
                new Run("@alice.smith-dev", ACCENT),
                new Run(", meet ", DEFAULT),
                new Run("@Bob", ACCENT),
                new Run(".", DEFAULT));
    }

    @Test
    void highlightAccentsANameSpanningRunsWithSurroundingPunctuation() {
        List<Run> highlighted = ChatMentions.highlight(List.of(
                new Run("(@Ali", RED),
                new Run("ce.smith)!", BLUE)));

        assertThat(highlighted).containsExactly(
                new Run("(", RED),
                new Run("@Ali", ACCENT),
                new Run("ce.smith", ACCENT),
                new Run(")!", BLUE));
    }

    @Test
    void mentionsKeepCombiningMarksInsideNames() {
        String name = "Bo\u0301b";

        assertThat(ChatMentions.mentions("Привет, @" + name + "!", name)).isTrue();
        assertThat(ChatMentions.mentions("Привет, @" + name + "!", "Bo")).isFalse();
        assertThat(ChatMentions.mentions("x\u0301@Bob", "Bob")).isFalse();
    }

    @Test
    void mentionsRequireTheWholeDottedAndHyphenatedName() {
        assertThat(ChatMentions.mentions("(@alice.smith-dev), hi", "ALICE.SMITH-DEV")).isTrue();
        assertThat(ChatMentions.mentions("(@alice.smith-dev), hi", "alice")).isFalse();
    }

    @Test
    void opacityScalesHighlightedMentionsWithoutReparsing(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", "Alice", "@Bob, привет");
        ChatMessageLine line = new ChatMessageLine(message, settings);
        RichLabel label = (RichLabel) line.widget();
        int parsed = line.parseCount();

        line.setOpacity(0.5f);

        assertThat(line.parseCount()).isEqualTo(parsed);
        RichLabel.Span mention = label.spans().stream()
                .filter(span -> span.text().startsWith("@"))
                .findFirst()
                .orElseThrow();
        assertThat(mention.color().a()).isEqualTo(0.5f);
    }

    @Test
    void groupingHidesTheHeaderWithoutReparsing(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", "Alice", "@Bob, привет");
        ChatMessageLine line = new ChatMessageLine(message, settings);
        RichLabel label = (RichLabel) line.widget();
        int parsed = line.parseCount();

        assertThat(label.spans().get(line.authorSpanIndex()).text()).isEqualTo("Alice");

        line.setGrouped(true);

        assertThat(line.parseCount()).isEqualTo(parsed);
        assertThat(label.spans().getFirst().text()).isEqualTo("@Bob");
        assertThat(line.authorSpanIndex()).isEqualTo(-1);
        assertThat(line.plainText()).isEqualTo("@Bob, привет");
    }
}
