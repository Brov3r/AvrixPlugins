package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.control.RichLabel;
import com.lixui.widget.layout.VBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageGroupingTest {
    private final Rect area = new Rect(0, 0, 200, 80);

    @Test
    void groupingRejectsMismatchedPlayerHeaders() {
        ChatEntry first = player("one");

        assertThat(ChatMessageRow.canGroup(first, player("two"))).isTrue();
        assertThat(ChatMessageRow.canGroup(null, first)).isFalse();

        ChatEntry laterTime = entry(ChatEntry.Role.PLAYER, "12:01", ChatEntry.Level.ALL, "", "", "alex", "two");
        assertThat(ChatMessageRow.canGroup(first, laterTime)).isFalse();

        ChatEntry otherLevel = entry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY, "", "", "alex", "two");
        assertThat(ChatMessageRow.canGroup(first, otherLevel)).isFalse();

        ChatEntry whisper = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.WHISPER,
                "", "", "alex", "two", "bob");
        ChatEntry otherRecipient = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.WHISPER,
                "", "", "alex", "three", "carol");
        ChatEntry sameRecipient = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.WHISPER,
                "", "", "alex", "three", "bob");
        assertThat(ChatMessageRow.canGroup(whisper, otherRecipient)).isFalse();
        assertThat(ChatMessageRow.canGroup(whisper, sameRecipient)).isTrue();

        ChatEntry otherAuthor = entry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL, "", "", "sam", "two");
        assertThat(ChatMessageRow.canGroup(first, otherAuthor)).isFalse();

        ChatEntry prefixed = entry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL, "[g]", "", "alex", "two");
        assertThat(ChatMessageRow.canGroup(first, prefixed)).isFalse();

        ChatEntry suffixed = entry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL, "", "!", "alex", "two");
        assertThat(ChatMessageRow.canGroup(first, suffixed)).isFalse();

        ChatEntry admin = entry(ChatEntry.Role.ADMIN, "12:00", ChatEntry.Level.ALL, "", "", "alex", "two");
        ChatEntry nextAdmin = entry(ChatEntry.Role.ADMIN, "12:00", ChatEntry.Level.ALL, "", "", "alex", "three");
        assertThat(ChatMessageRow.canGroup(admin, nextAdmin)).isTrue();
        assertThat(ChatMessageRow.canGroup(first, admin)).isFalse();

        ChatEntry server = entry(ChatEntry.Role.SERVER, "12:00", ChatEntry.Level.ALL, "", "", "alex", "two");
        ChatEntry radio = entry(ChatEntry.Role.RADIO, "12:00", ChatEntry.Level.ALL, "", "", "alex", "two");
        assertThat(ChatMessageRow.canGroup(server, server)).isFalse();
        assertThat(ChatMessageRow.canGroup(radio, radio)).isFalse();

        ChatEntry blankTime = entry(ChatEntry.Role.PLAYER, " ", ChatEntry.Level.ALL, "", "", "alex", "two");
        assertThat(ChatMessageRow.canGroup(blankTime, blankTime)).isFalse();
    }

    @Test
    void logGroupsRowsAndRestoresHeaderAfterHistoryTrim(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setShowTime(true);
        settings.setGroupMessages(true);
        settings.setHistoryLimit(3);
        ChatLogPanel log = new ChatLogPanel(List.of(), settings);

        log.addMessage(player("one"));
        log.addMessage(player("two"));

        assertThat(headers(log)).containsExactly(true, false);
        assertThat(rows(log).get(1).children().getFirst().isVisible()).isFalse();
        assertThat(spans(rows(log).get(1))).anyMatch(span -> span.text().contains("two"));
        assertThat(spans(rows(log).get(1))).noneMatch(span -> span.text().contains("alex"));

        settings.setGroupMessages(false);
        assertThat(headers(log)).containsExactly(true, true);
        assertThat(rows(log).get(1).children().getFirst().isVisible()).isTrue();

        settings.setGroupMessages(true);
        log.addMessage(player("three"));
        log.addMessage(player("four"));

        assertThat(log.messages()).hasSize(3);
        assertThat(headers(log)).containsExactly(true, false, false);
    }

    @Test
    void overlayKeepsGroupingWhenPrefixIsDropped(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setShowTime(true);
        settings.setGroupMessages(true);
        settings.setHistoryLimit(3);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);

        ChatEntry first = player("one");
        ChatEntry second = player("two");
        ChatEntry third = player("three");
        overlay.showMessages(List.of(first, second, third), area, 5);
        List<ChatMessageRow> initial = rows(overlay);
        assertThat(headers(overlay)).containsExactly(true, false, false);

        overlay.showMessages(List.of(second, third, player("four")), area, 5);
        List<ChatMessageRow> updated = rows(overlay);

        assertThat(updated).hasSize(3);
        assertThat(updated.get(0)).isSameAs(initial.get(1));
        assertThat(updated.get(1)).isSameAs(initial.get(2));
        assertThat(headers(overlay)).containsExactly(true, false, false);
    }

    @Test
    void messageSpacingUpdatesGapInBothPanels(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setMessageSpacing(7);
        ChatLogPanel log = new ChatLogPanel(List.of(player("one"), player("two")), settings);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        overlay.showMessages(List.of(player("one"), player("two")), area, 5);

        assertThat(gap(log)).isEqualTo(7f);
        assertThat(gap(overlay)).isEqualTo(7f);

        List<ChatMessageRow> logRows = rows(log);
        settings.setMessageSpacing(2);

        assertThat(gap(log)).isEqualTo(2f);
        assertThat(gap(overlay)).isEqualTo(2f);
        assertThat(rows(log)).containsExactlyElementsOf(logRows);
    }

    private static ChatEntry player(String text) {
        return entry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL, "", "", "alex", text);
    }

    private static ChatEntry entry(ChatEntry.Role role, String time, ChatEntry.Level level,
                                  String prefix, String suffix, String author, String text) {
        return new ChatEntry(role, time, level, prefix, suffix, author, text);
    }

    private static List<ChatMessageRow> rows(ScrollPanel panel) {
        return panel.content().children().stream().skip(1).map(ChatMessageRow.class::cast).toList();
    }

    private static List<Boolean> headers(ScrollPanel panel) {
        return rows(panel).stream().map(MessageGroupingTest::showsHeader).toList();
    }

    private static boolean showsHeader(ChatMessageRow row) {
        return spans(row).stream().anyMatch(span -> span.text().contains("12:00"));
    }

    private static List<RichLabel.Span> spans(ChatMessageRow row) {
        return ((RichLabel) row.children().get(1)).spans();
    }

    private static float gap(ScrollPanel panel) {
        return ((VBox) panel.content()).gap();
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
