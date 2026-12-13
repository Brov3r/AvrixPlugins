package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.control.RichLabel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class VisibleFadeTest {
    private final Rect area = new Rect(0, 0, 200, 80);

    @Test
    void rowDrawAppliesFadeOnlyToDrawnRowsAndRestoresAfterRestart(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setShowTime(true);
        settings.setHistoryOpacity(0.5f);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        List<ChatEntry> messages = List.of(message("one"), message("two"));
        overlay.showMessages(messages, area, 2f);

        List<ChatMessageRow> rows = rows(overlay);
        float firstBefore = alpha(rows.get(0));
        float secondBefore = alpha(rows.get(1));

        overlay.onUpdate(new FrameInfo(1.75f, 1.75, 1));

        assertThat(alpha(rows.get(0))).isEqualTo(firstBefore);
        assertThat(alpha(rows.get(1))).isEqualTo(secondBefore);

        rows.get(0).onDraw(null, FrameInfo.ZERO);

        float base = settings.timeColor().a();
        assertThat(alpha(rows.get(0)))
                .isCloseTo(base * 0.5f * settings.historyOpacity(), within(0.001f));
        assertThat(alpha(rows.get(1))).isEqualTo(secondBefore);

        overlay.showMessages(messages, area, 2f);
        rows.get(0).onDraw(null, FrameInfo.ZERO);

        assertThat(alpha(rows.get(0)))
                .isCloseTo(base * settings.historyOpacity(), within(0.001f));
    }

    private static ChatEntry message(String text) {
        return new ChatEntry(ChatEntry.Role.SERVER, "12:00", ChatEntry.Level.ALL,
                "", "", "", text);
    }

    private static List<ChatMessageRow> rows(ScrollPanel panel) {
        return panel.content().children().stream().skip(1).map(ChatMessageRow.class::cast).toList();
    }

    private static float alpha(ChatMessageRow row) {
        RichLabel label = (RichLabel) row.children().get(1);
        return label.spans().getFirst().color().a();
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
