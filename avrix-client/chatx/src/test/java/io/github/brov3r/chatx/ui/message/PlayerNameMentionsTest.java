package io.github.brov3r.chatx.ui.message;

import com.lixui.graphics.Color;
import io.github.brov3r.chatx.ui.message.ChatMarkupParser.Run;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerNameMentionsTest {
    private static final Color DEFAULT = Color.hex("#F2F2F2");
    private static final Color RED = Color.rgb(1f, 0f, 0f);
    private static final Color BLUE = Color.rgb(0f, 0f, 1f);
    private static final Color ACCENT = Color.hex("#FFC857");

    @Test
    void knownNameMatchesWithAndWithoutAt() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));

        assertThat(mentions.mentionsPlayer("hello Bob!", "bob")).isTrue();
        assertThat(mentions.mentionsPlayer("hello @Bob!", "BOB")).isTrue();
    }

    @Test
    void knownNameStartingWithAtMatchesItsFullNameAndKeepsUnknownMentions() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("@Wolf"));

        assertThat(mentions.mentionsPlayer("hi @Wolf", "@Wolf")).isTrue();
        assertThat(mentions.mentionsPlayer("hi @Wolf", "Wolf")).isFalse();
        assertThat(mentions.mentionsPlayer("hi @Unknown", "Unknown")).isTrue();
    }

    @Test
    void multiplePlayersMatchTheirOwnNames() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Alice", "Bob"));

        assertThat(mentions.mentionsPlayer("Alice и Bob", "alice")).isTrue();
        assertThat(mentions.mentionsPlayer("Alice и Bob", "bob")).isTrue();
        assertThat(mentions.mentionsPlayer("Alice и Bob", "Carol")).isFalse();
    }

    @Test
    void knownNameDoesNotMatchInsideOtherTokensOrEmails() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));

        assertThat(mentions.mentionsPlayer("Bob123", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("Bob.Smith", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("bob-test", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("bob@example.com", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("@Bobby", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("mail@Bob", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("Bo\u0301b", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("Bob\u0301", "Bob")).isFalse();
    }

    @Test
    void sentencePunctuationEndsAMatch() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob"));

        assertThat(mentions.mentionsPlayer("Hi Bob.", "Bob")).isTrue();
        assertThat(mentions.mentionsPlayer("Bob, hi", "Bob")).isTrue();
        assertThat(mentions.mentionsPlayer("(Bob)", "Bob")).isTrue();
    }

    @Test
    void matchingIsCaseInsensitiveForCyrillicAndLatin() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Алиса", "Bob"));

        assertThat(mentions.mentionsPlayer("привет, @АЛИСА", "алиса")).isTrue();
        assertThat(mentions.mentionsPlayer("привет, алиса", "Алиса")).isTrue();
        assertThat(mentions.mentionsPlayer("BOB, hi", "bob")).isTrue();
    }

    @Test
    void fullKnownNameWinsOverShorterPrefix() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob", "Bob Smith"));

        assertThat(mentions.mentionsPlayer("Hi Bob Smith!", "Bob Smith")).isTrue();
        assertThat(mentions.mentionsPlayer("Hi Bob Smith!", "Bob")).isFalse();
        assertThat(mentions.mentionsPlayer("Hi Bob!", "Bob")).isTrue();
    }

    @Test
    void regexCharactersInNamesAreMatchedLiterally() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("A.B+C*"));

        assertThat(mentions.mentionsPlayer("hi A.B+C*!", "A.B+C*")).isTrue();
        assertThat(ChatMentions.forPlayers(List.of("B.b")).mentionsPlayer("Bob", "B.b")).isFalse();
    }

    @Test
    void highlightNamesAccentsKnownNamesAcrossColoredRuns() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob Smith"));
        List<Run> highlighted = mentions.highlightNames(List.of(
                new Run("Hi @Bo", RED),
                new Run("b Smith!", BLUE)));

        assertThat(highlighted).containsExactly(
                new Run("Hi ", RED),
                new Run("@Bo", ACCENT),
                new Run("b Smith", ACCENT),
                new Run("!", BLUE));
    }

    @Test
    void highlightNamesPrefersTheFullKnownName() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of("Bob", "Bob Smith"));
        List<Run> highlighted = mentions.highlightNames(List.of(new Run("Bob Smith!", DEFAULT)));

        assertThat(highlighted).containsExactly(
                new Run("Bob Smith", ACCENT),
                new Run("!", DEFAULT));
    }

    @Test
    void explicitMatcherKeepsUnknownAtMentionsAndIgnoresBareNames() {
        assertThat(ChatMentions.EXPLICIT.highlightNames(List.of(new Run("hi @Bob", DEFAULT))))
                .containsExactly(new Run("hi ", DEFAULT), new Run("@Bob", ACCENT));
        assertThat(ChatMentions.EXPLICIT.mentionsPlayer("hi @Bob", "Bob")).isTrue();
        assertThat(ChatMentions.EXPLICIT.mentionsPlayer("hi Bob", "Bob")).isFalse();
    }

    @Test
    void staticMentionsAcceptsBareNamesAndKeepsBlankChecks() {
        assertThat(ChatMentions.mentions("hi Bob", "bob")).isTrue();
        assertThat(ChatMentions.mentions("hi @Bob", "BOB")).isTrue();
        assertThat(ChatMentions.mentions("hi Bob", null)).isFalse();
        assertThat(ChatMentions.mentions("hi Bob", "  ")).isFalse();
    }

    @Test
    void emptyPlayerListFallsBackToExplicitMentions() {
        ChatMentions mentions = ChatMentions.forPlayers(List.of(" ", ""));

        assertThat(mentions).isSameAs(ChatMentions.EXPLICIT);
        assertThat(mentions.mentionsPlayer("hi @Bob", "Bob")).isTrue();
        assertThat(mentions.mentionsPlayer("hi Bob", "Bob")).isFalse();
    }
}
