package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.message.ChatHistoryOverlay;
import io.github.brov3r.chatx.ui.message.ChatLogPanel;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.widget.FrameInfo;
import io.github.brov3r.chatx.config.ChatXConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatHistoryTest {
    private final ChatEntry message = new ChatEntry(ChatEntry.Role.SERVER, "12:00",
            ChatEntry.Level.ALL, "", "", "", "hello");
    private final Rect area = new Rect(0, 0, 200, 80);

    @Test
    void tabStripReservesSpaceOnlyWhileMultipleRoomsExist(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        ChatTabPanel panel = new ChatTabPanel(settings, List.of("message.svg", "shield.svg"));
        ChatLogPanel main = new ChatLogPanel(List.of(), settings);
        panel.addIconTab("Main", main, 0);
        panel.layout(area);
        assertThat(main.bounds()).isEqualTo(area);
        var admin = panel.addIconTab("Admin", new ChatLogPanel(List.of(), settings), 1);
        panel.layout(area);
        assertThat(main.bounds().y()).isGreaterThan(0);
        panel.removeTab(admin);
        panel.layout(area);
        assertThat(main.bounds()).isEqualTo(area);
    }

    @Test
    void followsNewRowsAndResizesUnlessReadingOlderMessages(@TempDir Path temp) {
        ChatLogPanel log = new ChatLogPanel(Collections.nCopies(12, message), settings(temp));
        log.layout(area);
        float bottom = log.scrollY();
        assertThat(bottom).isPositive();
        log.addMessage(message);
        log.layout(area);
        assertThat(log.scrollY()).isGreaterThan(bottom);
        bottom = log.scrollY();
        Rect smaller = new Rect(0, 0, 200, 40);
        log.layout(smaller);
        assertThat(log.scrollY()).isEqualTo(bottom + 40);
        log.setScroll(0, 15);
        log.addMessage(message);
        log.layout(smaller);
        assertThat(log.scrollY()).isEqualTo(15);
    }

    @Test
    void closedHistoryIsTransparentAndIncomingMessagesRestartItsTimer(@TempDir Path temp) {
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings(temp));
        overlay.showMessages(List.of(message), area, 2);
        assertThat(overlay.surfaceStyle()).isNull();
        assertThat(overlay.hitTest(1, 1)).isNull();
        overlay.onUpdate(new FrameInfo(1.9f, 1.9, 1));
        overlay.showMessages(List.of(message, message), area, 2);
        overlay.onUpdate(new FrameInfo(1, 2.9, 2));
        assertThat(overlay.isVisible()).isTrue();
        overlay.onUpdate(new FrameInfo(1, 3.9, 3));
        assertThat(overlay.isVisible()).isFalse();
        overlay.showMessages(List.of(message), area, 2);
        assertThat(overlay.isVisible()).isTrue();
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
