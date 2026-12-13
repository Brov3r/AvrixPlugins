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

class LogSyncTest {
    private static final Color ACCENT = Color.hex("#FFC857");
    private final Rect area = new Rect(0, 0, 220, 80);

    @Test
    void syncReusesSurvivingRowWhenLimitPushesOutHead(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(2);
        ChatLogPanel log = new ChatLogPanel(List.of(), settings);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        ChatMentions bob = ChatMentions.forPlayers(List.of("Bob"));

        log.addMessage(entry("hi Bob"), bob);
        log.addMessage(entry("hi Bob"), bob);
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> initial = rows(overlay);
        assertThat(initial).hasSize(2);

        log.addMessage(entry("hi Bob"), bob);
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> updated = rows(overlay);

        assertThat(updated).hasSize(2);
        assertThat(updated.get(0)).isSameAs(initial.get(1));
        assertThat(updated.get(1)).isNotSameAs(initial.get(0));
        assertThat(updated.get(1)).isNotSameAs(initial.get(1));
        assertThat(accents(updated.get(0))).containsExactly("Bob");
        assertThat(accents(updated.get(1))).containsExactly("Bob");
    }

    @Test
    void clearExcludesReuseOfMatchingRows(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        ChatLogPanel log = new ChatLogPanel(List.of(), settings);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        ChatMentions bob = ChatMentions.forPlayers(List.of("Bob"));
        ChatEntry first = entry("hi Bob");
        ChatEntry second = entry("ping Bob");

        log.addMessage(first, bob);
        log.addMessage(second, bob);
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> before = rows(overlay);
        assertThat(before).hasSize(2);

        log.clear();
        log.addMessage(first, bob);
        log.addMessage(second, bob);
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> after = rows(overlay);

        assertThat(after).hasSize(2);
        assertThat(after).doesNotContainAnyElementsOf(before);
        assertThat(accents(after.get(0))).containsExactly("Bob");
        assertThat(accents(after.get(1))).containsExactly("Bob");
    }

    @Test
    void syncAppendsMessagesAddedBetweenCallsAndKeepsSnapshots(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(3);
        ChatLogPanel log = new ChatLogPanel(List.of(), settings);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        ChatEntry text = entry("hi Bob and Carol");
        ChatMentions bob = ChatMentions.forPlayers(List.of("Bob"));
        ChatMentions carol = ChatMentions.forPlayers(List.of("Carol"));
        ChatMentions dave = ChatMentions.forPlayers(List.of("Dave"));

        log.addMessage(text, bob);
        overlay.showLog(log, area, 5);
        ChatMessageRow first = rows(overlay).getFirst();

        log.addMessage(text, carol);
        log.addMessage(text, dave);
        overlay.showLog(log, area, 5);
        List<ChatMessageRow> synced = rows(overlay);

        assertThat(synced).hasSize(3);
        assertThat(synced.get(0)).isSameAs(first);
        assertThat(accents(synced.get(0))).containsExactly("Bob");
        assertThat(accents(synced.get(1))).containsExactly("Carol");
        assertThat(accents(synced.get(2))).isEmpty();

        overlay.showMessages(List.of(text), area, 5);
        List<ChatMessageRow> explicit = rows(overlay);
        assertThat(explicit).hasSize(1);
        assertThat(accents(explicit.getFirst())).isEmpty();

        overlay.showLog(log, area, 5);
        List<ChatMessageRow> restored = rows(overlay);
        assertThat(restored).hasSize(3);
        assertThat(accents(restored.get(0))).containsExactly("Bob");
        assertThat(accents(restored.get(1))).containsExactly("Carol");
        assertThat(accents(restored.get(2))).isEmpty();
    }

    private static ChatEntry entry(String text) {
        return new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL, "", "", "alex", text);
    }

    private static List<ChatMessageRow> rows(ScrollPanel panel) {
        return panel.content().children().stream().skip(1).map(ChatMessageRow.class::cast).toList();
    }

    private static List<String> accents(ChatMessageRow row) {
        RichLabel label = (RichLabel) row.children().get(1);
        return label.spans().stream()
                .filter(span -> ACCENT.equals(span.color()))
                .map(RichLabel.Span::text)
                .toList();
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
