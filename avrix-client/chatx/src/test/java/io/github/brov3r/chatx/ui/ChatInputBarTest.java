package io.github.brov3r.chatx.ui;

import com.lixui.geometry.Rect;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.control.Button;
import com.lixui.widget.control.Label;
import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.widget.ChatLevelSelector;
import io.github.brov3r.chatx.ui.widget.SoundInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatInputBarTest {
    private static final float MAX_ROW_HEIGHT = 200;

    @Test
    void minimumWidthKeepsControlsInOneRow() {
        BarFixture row = layout(ChatEntry.Level.ALL);

        assertThat(row.recipient().isVisible()).isFalse();
        assertThat(row.composer().bounds().width()).isPositive();
        assertThat(row.composer().bounds().width()).isGreaterThanOrEqualTo(80);

        assertSameRow(row.level(), row.composer());
        assertSameRow(row.composer(), row.send());
        assertSameRow(row.send(), row.settings());
        assertThat(row.settings().bounds().right()).isLessThanOrEqualTo(row.grip().bounds().x());
        for (Widget control : row.controls()) {
            assertInside(row.bar(), control);
        }
    }

    @Test
    void whisperRecipientSitsAboveTheComposer() {
        BarFixture row = layout(ChatEntry.Level.WHISPER);

        assertThat(row.recipient().isVisible()).isTrue();
        assertThat(row.composer().bounds().width()).isPositive();
        assertThat(row.composer().bounds().width()).isGreaterThanOrEqualTo(80);
        assertThat(row.recipient().bounds().intersect(row.composer().bounds()).isEmpty()).isTrue();
        assertThat(row.recipient().bounds().bottom()).isLessThanOrEqualTo(row.level().bounds().y());
        assertThat(row.recipient().bounds().x()).isLessThanOrEqualTo(row.composer().bounds().x());
        assertThat(row.recipient().bounds().right()).isGreaterThanOrEqualTo(row.composer().bounds().right());

        assertSameRow(row.level(), row.composer());
        assertSameRow(row.composer(), row.send());
        assertSameRow(row.send(), row.settings());
        assertThat(row.settings().bounds().right()).isLessThanOrEqualTo(row.grip().bounds().x());
        for (Widget control : row.controls()) {
            assertInside(row.bar(), control);
        }
    }

    @Test
    void slowModeCountdownUsesCeiledSeconds() {
        BarFixture row = create(ChatEntry.Level.ALL);
        Label label = slowModeLabel(row);
        long now = 10_000;

        row.bar().updateSlowMode(now + 1001, now);
        assertThat(label.isVisible()).isTrue();
        assertThat(label.text()).isEqualTo(slowModeText(2));

        row.bar().updateSlowMode(now + 1000, now);
        assertThat(label.text()).isEqualTo(slowModeText(1));

        row.bar().updateSlowMode(now + 1, now);
        assertThat(label.isVisible()).isTrue();
        assertThat(label.text()).isEqualTo(slowModeText(1));

        row.bar().updateSlowMode(now, now);
        assertThat(label.isVisible()).isFalse();
    }

    @Test
    void slowModeRowDisappearsWithoutReservingSpace() {
        long now = 20_000;
        for (ChatEntry.Level level : List.of(ChatEntry.Level.ALL, ChatEntry.Level.WHISPER)) {
            BarFixture row = layout(level);
            Label label = slowModeLabel(row);
            float hiddenHeight = row.bar().bounds().height();

            assertThat(label.isVisible()).isFalse();
            assertThat(label.bounds().isEmpty()).isTrue();

            row.bar().updateSlowMode(now + 1000, now);
            relayout(row.bar());

            assertThat(label.isVisible()).isTrue();
            assertThat(label.bounds().height()).isEqualTo(18);
            assertThat(row.bar().bounds().height()).isEqualTo(hiddenHeight + 18 + 4);
            assertThat(label.bounds().bottom()).isLessThanOrEqualTo(row.composer().bounds().y());
            assertThat(label.bounds().intersect(row.composer().bounds()).isEmpty()).isTrue();
            if (level == ChatEntry.Level.WHISPER) {
                assertThat(row.recipient().bounds().bottom()).isLessThanOrEqualTo(label.bounds().y());
                assertThat(row.recipient().bounds().intersect(label.bounds()).isEmpty()).isTrue();
            }
            assertSameRow(row.level(), row.composer());
            assertSameRow(row.composer(), row.send());
            assertSameRow(row.send(), row.settings());
            assertThat(row.settings().bounds().right()).isLessThanOrEqualTo(row.grip().bounds().x());
            assertInside(row.bar(), label);

            row.bar().updateSlowMode(now + 1000, now + 1000);
            relayout(row.bar());

            assertThat(label.isVisible()).isFalse();
            assertThat(label.bounds().isEmpty()).isTrue();
            assertThat(row.bar().bounds().height()).isEqualTo(hiddenHeight);
        }
    }

    @Test
    void narrowWidthKeepsSettingsInsideAndClearOfGrip() {
        BarFixture row = create(ChatEntry.Level.ALL);
        float width = ChatInputBar.MINIMUM_WIDTH - 100;
        float height = row.bar().measure(LayoutConstraints.loose(width, MAX_ROW_HEIGHT)).height();
        row.bar().layout(new Rect(0, 0, width, height));

        assertInside(row.bar(), row.settings());
        assertThat(row.settings().bounds().right()).isLessThanOrEqualTo(row.grip().bounds().x());
    }

    private static BarFixture layout(ChatEntry.Level level) {
        BarFixture row = create(level);
        relayout(row.bar());
        return row;
    }

    private static BarFixture create(ChatEntry.Level level) {
        ChatLevelSelector selector = new ChatLevelSelector();
        selector.setLevel(level);
        Widget recipient = new Button("recipient");
        Widget composer = new SoundInput();
        Widget send = new Button("send");
        Widget settings = new Button("settings");
        Widget grip = new Button("grip");
        ChatInputBar bar = new ChatInputBar(selector, recipient, composer, send, settings, grip);
        return new BarFixture(bar, selector, recipient, composer, send, settings, grip);
    }

    private static void relayout(ChatInputBar bar) {
        float height = bar.measure(LayoutConstraints.loose(ChatInputBar.MINIMUM_WIDTH, MAX_ROW_HEIGHT)).height();
        bar.layout(new Rect(0, 0, ChatInputBar.MINIMUM_WIDTH, height));
    }

    private static Label slowModeLabel(BarFixture row) {
        return row.bar().children().stream()
                .filter(Label.class::isInstance)
                .map(Label.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private static String slowModeText(long seconds) {
        return ChatLocale.tr("composer.slowMode") + ": " + seconds;
    }

    private static void assertSameRow(Widget left, Widget right) {
        assertThat(left.bounds().right()).isLessThanOrEqualTo(right.bounds().x());
        assertThat(left.bounds().y()).isEqualTo(right.bounds().y());
        assertThat(left.bounds().height()).isEqualTo(right.bounds().height());
    }

    private static void assertInside(ChatInputBar bar, Widget widget) {
        assertThat(widget.bounds().x()).isGreaterThanOrEqualTo(0);
        assertThat(widget.bounds().y()).isGreaterThanOrEqualTo(0);
        assertThat(widget.bounds().right()).isLessThanOrEqualTo(bar.bounds().width());
        assertThat(widget.bounds().bottom()).isLessThanOrEqualTo(bar.bounds().height());
    }

    private record BarFixture(ChatInputBar bar, ChatLevelSelector level, Widget recipient, Widget composer,
                              Widget send, Widget settings, Widget grip) {
        private List<Widget> controls() {
            return List.of(level, recipient, composer, send, settings, grip);
        }
    }
}
