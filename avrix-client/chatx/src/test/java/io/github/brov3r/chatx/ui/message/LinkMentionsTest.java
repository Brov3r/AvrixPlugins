package io.github.brov3r.chatx.ui.message;

import com.lixui.graphics.Color;
import io.github.brov3r.chatx.ui.message.ChatMarkupParser.Run;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LinkMentionsTest {
    private static final Color DEFAULT = Color.hex("#F2F2F2");
    private static final Color RED = Color.rgb(1f, 0f, 0f);
    private static final Color BLUE = Color.rgb(0f, 0f, 1f);
    private static final Color ACCENT = Color.hex("#FFC857");

    @Test
    void urlsDoNotNotifyForNamesInsideThem() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));

        assertThat(mentions.mentionsPlayer("https://example.com/Bob?ref=@Bob", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("example.com/Bob", "Bob")).isFalse();
    }

    @Test
    void standaloneNameNextToLinkStillNotifies() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));

        assertThat(mentions.mentionsPlayer("Bob https://example.com/Bob", "Bob")).isTrue();
    }

    @Test
    void highlightAccentsOnlyTheStandaloneName() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));

        List<Run> highlighted = mentions.highlightNames(List.of(
                new Run("Bob https://example.com/Bob", DEFAULT)));

        assertThat(highlighted).containsExactly(
                new Run("Bob", ACCENT),
                new Run(" https://example.com/Bob", DEFAULT));
    }

    @Test
    void linkSplitAcrossColoredRunsHidesItsNames() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));
        List<Run> runs = List.of(
                new Run("Bob https://example.com/Bo", RED),
                new Run("b?ref=@Bob ok", BLUE));

        assertThat(mentions.highlightNames(runs)).containsExactly(
                new Run("Bob", ACCENT),
                new Run(" https://example.com/Bo", RED),
                new Run("b?ref=@Bob ok", BLUE));
    }
}
