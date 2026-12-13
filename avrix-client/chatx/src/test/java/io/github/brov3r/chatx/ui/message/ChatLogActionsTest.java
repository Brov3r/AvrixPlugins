package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.widget.ContextMenuProvider;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.control.RichLabel;
import com.lixui.widget.overlay.ContextMenu;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatLogActionsTest {
    private final Rect area = new Rect(0, 0, 200, 80);

    @Test
    void openLogRowsExposeContextActionsEvenWhenGrouped(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setShowTime(true);
        settings.setGroupMessages(true);
        List<String> replies = new ArrayList<>();
        ChatLogPanel log = new ChatLogPanel(settings, target -> {
            replies.add(target);
        }, () -> true);
        log.addMessage(player("alex", "one"));
        log.addMessage(player("alex", "two"));

        List<ChatMessageRow> logRows = rows(log);
        assertThat(logRows).hasSize(2);
        assertThat(logRows).allMatch(row -> row.contextMenuProvider() != null);
        assertThat(spans(logRows.get(1))).noneMatch(span -> span.text().contains("12:00"));

        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        overlay.showMessages(List.of(player("alex", "one"), player("alex", "two")), area, 5);
        assertThat(rows(overlay)).hasSize(2);
        assertThat(rows(overlay)).allMatch(row -> row.contextMenuProvider() == null);
        assertThat(replies).isEmpty();
    }

    @Test
    void contextMenuReplyActionInvokesTheReplyConsumer(@TempDir Path temp) {
        List<String> replies = new ArrayList<>();
        ChatLogPanel log = new ChatLogPanel(settings(temp), replies::add, () -> true);
        log.addMessage(player("alex", "hello"));
        ChatMessageRow row = rows(log).getFirst();
        ContextMenuProvider provider = row.contextMenuProvider();
        assertThat(provider).isNotNull();

        ContextMenu menu = (ContextMenu) provider.menuFor(row, 4, 4);

        assertThat(menu).isNotNull();
        assertThat(menu.items()).isNotEmpty();
        assertThat(menu.items().getLast().isEnabled()).isTrue();
        menu.items().getLast().action().run();
        assertThat(replies).containsExactly("alex");
    }

    @Test
    void legacyConstructorDisablesTheReplyAction(@TempDir Path temp) {
        ChatLogPanel log = new ChatLogPanel(List.of(player("alex", "hello")), settings(temp));
        ChatMessageRow row = rows(log).getFirst();
        ContextMenu menu = (ContextMenu) row.contextMenuProvider().menuFor(row, 4, 4);

        assertThat(menu.items().getLast().isEnabled()).isFalse();
    }

    private static ChatEntry player(String author, String text) {
        return new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL,
                "", "", author, text);
    }

    private static List<ChatMessageRow> rows(ScrollPanel panel) {
        return panel.content().children().stream().skip(1).map(ChatMessageRow.class::cast).toList();
    }

    private static List<RichLabel.Span> spans(ChatMessageRow row) {
        return ((RichLabel) row.children().get(1)).spans();
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
