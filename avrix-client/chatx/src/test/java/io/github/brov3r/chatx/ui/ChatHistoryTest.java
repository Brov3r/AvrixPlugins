package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.message.ChatHistoryOverlay;
import io.github.brov3r.chatx.ui.message.ChatLogPanel;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.Widget;
import com.lixui.widget.container.ScrollPanel;
import io.github.brov3r.chatx.config.ChatXConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ChatHistoryTest {
    private final ChatEntry message = new ChatEntry(ChatEntry.Role.SERVER, "12:00",
            ChatEntry.Level.ALL, "", "", "", "hello");
    private final Rect area = new Rect(0, 0, 200, 80);

    @Test
    void tabStripReservesSpaceOnlyWhileMultipleRoomsExist(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        ChatTabPanel panel = new ChatTabPanel(List.of("message.svg", "shield.svg"));
        ChatLogPanel main = new ChatLogPanel(List.of(), settings);
        panel.addIconTab("Main", main, 0);
        panel.layout(area);
        assertThat(main.bounds()).isEqualTo(area);
        var admin = panel.addIconTab("Admin", new ChatLogPanel(List.of(), settings), 1);
        panel.layout(area);
        float stripHeight = panel.children().getFirst().bounds().height();
        assertThat(main.bounds().y()).isCloseTo(stripHeight, within(0.01f));
        assertThat(main.bounds().height()).isCloseTo(area.height() - stripHeight, within(0.01f));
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
        assertThat(log.scrollY()).isCloseTo(bottom + 40, within(0.01f));
        log.setScroll(0, 15);
        log.addMessage(message);
        log.layout(smaller);
        assertThat(log.scrollY()).isCloseTo(15, within(0.01f));
    }

    @Test
    void closedHistoryIsTransparentToInputAndIncomingMessagesRestartItsTimer(@TempDir Path temp) {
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

    @Test
    void incrementalUpdatesReuseRowsWithinTheHistoryLimit(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(3);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        ChatEntry first = message("first");
        ChatEntry second = message("second");
        ChatEntry third = message("third");
        ChatEntry fourth = message("fourth");
        overlay.showMessages(List.of(first, second, third), area, 5);
        List<Widget> before = rows(overlay);
        overlay.showMessages(List.of(second, third, fourth), area, 5);
        List<Widget> after = rows(overlay);
        assertThat(after).hasSize(3);
        assertThat(after.get(0)).isSameAs(before.get(1));
        assertThat(after.get(1)).isSameAs(before.get(2));
        assertThat(after.get(2)).isNotIn(before);
    }

    @Test
    void historyLimitDropsOldestRows(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(2);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);

        overlay.showMessages(List.of(message("first"), message("second"), message("third")), area, 5);

        assertThat(rows(overlay)).hasSize(2);
    }

    @Test
    void clearingTheOverlayRemovesEveryRenderedRow(@TempDir Path temp) {
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings(temp));
        overlay.showMessages(List.of(message("one"), message("two")), area, 5);
        overlay.clear();
        assertThat(rows(overlay)).isEmpty();
    }

    @Test
    void logKeepsHiddenRadioRowsWithinHistoryLimit(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(3);
        ChatLogPanel log = new ChatLogPanel(List.of(radio("first"), message("second")), settings);

        settings.setShowRadio(false);
        log.addMessage(radio("third"));

        List<Widget> stored = rows(log);
        assertThat(stored).hasSize(3);
        assertThat(log.messages()).hasSize(3);
        assertThat(stored.get(0).isVisible()).isFalse();
        assertThat(stored.get(1).isVisible()).isTrue();
        assertThat(stored.get(2).isVisible()).isFalse();

        settings.setShowRadio(true);
        assertThat(rows(log)).containsExactlyElementsOf(stored);
        assertThat(rows(log)).allMatch(Widget::isVisible);
    }

    @Test
    void overlayKeepsHiddenRadioRowsWithinHistoryLimit(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(3);
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        ChatEntry first = radio("first");
        ChatEntry second = message("second");
        ChatEntry third = radio("third");

        overlay.showMessages(List.of(first, second), area, 5);
        settings.setShowRadio(false);
        overlay.showMessages(List.of(first, second, third), area, 5);

        List<Widget> stored = rows(overlay);
        assertThat(stored).hasSize(3);
        assertThat(stored.get(0).isVisible()).isFalse();
        assertThat(stored.get(1).isVisible()).isTrue();
        assertThat(stored.get(2).isVisible()).isFalse();

        settings.setShowRadio(true);
        assertThat(rows(overlay)).containsExactlyElementsOf(stored);
        assertThat(rows(overlay)).allMatch(Widget::isVisible);
    }

    @Test
    void hiddenOverlaySkipsRowReflow(@TempDir Path temp) {
        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings(temp));
        overlay.showMessages(List.of(message("one")), area, 5);
        overlay.layout(area);
        float width = overlay.content().size().width();
        overlay.hide();
        overlay.layout(new Rect(0, 0, 400, 200));
        assertThat(overlay.content().size().width()).isEqualTo(width);
    }

    private static ChatEntry message(String text) {
        return new ChatEntry(ChatEntry.Role.SERVER, "12:00", ChatEntry.Level.ALL, "", "", "", text);
    }

    private static ChatEntry radio(String text) {
        return new ChatEntry(ChatEntry.Role.RADIO, "12:00", ChatEntry.Level.ALL, "", "", "", text);
    }

    private static List<Widget> rows(ScrollPanel panel) {
        List<Widget> children = panel.content().children();
        return List.copyOf(children.subList(1, children.size()));
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
