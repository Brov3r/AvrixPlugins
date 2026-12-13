package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.graphics.Color;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.control.RichLabel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MentionHistoryTest {
    private static final Color ACCENT = Color.hex("#FFC857");
    private final Rect area = new Rect(0, 0, 220, 80);

    @Test
    void logHighlightsWholeNicknamesIgnoringCaseAndAtSign(@TempDir Path temp) {
        ChatLogPanel log = new ChatLogPanel(List.of(), settings(temp));

        log.addMessage(entry("hi @bOb, BoB; mail bob@example.com, not Bobby"),
                ChatMentions.forPlayers(List.of("Bob")));

        assertThat(String.join("", accents(spans(rows(log).getFirst())))).isEqualTo("@bObBoB");
    }

    @Test
    void logKeepsOneSnapshotPerRowWhenTextIsIdentical(@TempDir Path temp) {
        ChatLogPanel log = new ChatLogPanel(List.of(), settings(temp));
        ChatEntry text = entry("ping Bob and Carol");

        log.addMessage(text, ChatMentions.forPlayers(List.of("Bob")));
        log.addMessage(text, ChatMentions.forPlayers(List.of("Carol")));

        assertThat(rows(log)).hasSize(2);
        assertThat(log.mentionsAt(0)).isNotSameAs(log.mentionsAt(1));
        assertThat(accents(spans(rows(log).get(0)))).containsExactly("Bob");
        assertThat(accents(spans(rows(log).get(1)))).containsExactly("Carol");
    }

    @Test
    void overlayKeepsRowSnapshotsAfterLogTrimsItsHead(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(2);
        ChatLogPanel log = new ChatLogPanel(List.of(), settings);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);

        log.addMessage(entry("ping Bob"), ChatMentions.forPlayers(List.of("Bob")));
        log.addMessage(entry("ping Carol"), ChatMentions.forPlayers(List.of("Carol")));
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> initial = rows(overlay);
        assertThat(accents(spans(initial.get(0)))).containsExactly("Bob");
        assertThat(accents(spans(initial.get(1)))).containsExactly("Carol");

        log.addMessage(entry("ping Dave"), ChatMentions.forPlayers(List.of("Dave")));
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> updated = rows(overlay);

        assertThat(updated).hasSize(2);
        assertThat(updated.get(0)).isSameAs(initial.get(1));
        assertThat(accents(spans(updated.get(0)))).containsExactly("Carol");
        assertThat(accents(spans(updated.get(1)))).containsExactly("Dave");
    }

    @Test
    void overlayRebuildsRowWhenSameTextUsesAnotherSnapshot(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        ChatEntry text = entry("hi Bob and Carol");

        ChatLogPanel bobLog = new ChatLogPanel(List.of(), settings);
        bobLog.addMessage(text, ChatMentions.forPlayers(List.of("Bob")));
        overlay.showLog(bobLog, area, 5);
        ChatMessageRow bobRow = rows(overlay).getFirst();
        assertThat(accents(spans(bobRow))).containsExactly("Bob");

        ChatLogPanel carolLog = new ChatLogPanel(List.of(), settings);
        carolLog.addMessage(text, ChatMentions.forPlayers(List.of("Carol")));
        overlay.showLog(carolLog, area, 5);
        ChatMessageRow carolRow = rows(overlay).getFirst();

        assertThat(carolRow).isNotSameAs(bobRow);
        assertThat(accents(spans(carolRow))).containsExactly("Carol");
    }

    private static ChatEntry entry(String text) {
        return new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL, "", "", "alex", text);
    }

    private static List<ChatMessageRow> rows(ScrollPanel panel) {
        return panel.content().children().stream().skip(1).map(ChatMessageRow.class::cast).toList();
    }

    private static List<RichLabel.Span> spans(ChatMessageRow row) {
        return ((RichLabel) row.children().get(1)).spans();
    }

    private static List<String> accents(List<RichLabel.Span> spans) {
        return spans.stream()
                .filter(span -> ACCENT.equals(span.color()))
                .map(RichLabel.Span::text)
                .toList();
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
