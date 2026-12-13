package io.github.brov3r.chatx.ui;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.message.ChatHistoryOverlay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ChatScrollTest {
    private static final float WHEEL_UP = 1;
    private static final float WHEEL_DOWN = -1;
    private static final float PANEL_WIDTH = 320;
    private static final float PANEL_HEIGHT = 60;

    @Test
    void wheelThatTheChatBodyCannotScrollIsConsumedByTheWindow(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        ChatXWindow window = new ChatXWindow(settings, new ChatSettingsPanel(settings),
                new ChatHistoryOverlay(settings));
        window.setVisible(true);
        window.layout(new Rect(0, 0, WindowPlacement.DEFAULT_WIDTH, WindowPlacement.DEFAULT_HEIGHT));

        assertThat(window.content().bounds().height()).isLessThanOrEqualTo(window.bounds().height());

        // An empty room has no overflow, so ScrollPanel rejects the wheel and only the window can consume it.
        assertThat(window.onPointerScroll(20, 20, 0, WHEEL_DOWN)).isTrue();
        assertThat(window.onPointerScroll(20, 20, 0, WHEEL_UP)).isTrue();
        assertThat(window.scrollY()).isZero();
    }

    @Test
    void settingsPanelConsumesWheelAtBothBoundariesAndScrollsInside(@TempDir Path temp) {
        ChatSettingsPanel panel = new ChatSettingsPanel(settings(temp));
        panel.layout(new Rect(0, 0, PANEL_WIDTH, PANEL_HEIGHT));
        assertThat(panel.content().bounds().height()).isGreaterThan(PANEL_HEIGHT);

        assertThat(panel.onPointerScroll(10, 10, 0, WHEEL_UP)).isTrue();
        assertThat(panel.scrollY()).isZero();

        // The detached panel has no animator, so ScrollPanel applies the wheel target immediately.
        assertThat(panel.onPointerScroll(10, 10, 0, WHEEL_DOWN)).isTrue();
        float scrolled = panel.scrollY();
        assertThat(scrolled).isGreaterThan(0f);

        panel.setScroll(0, Float.MAX_VALUE);
        float bottom = panel.scrollY();
        assertThat(bottom).isGreaterThan(scrolled);

        assertThat(panel.onPointerScroll(10, 10, 0, WHEEL_DOWN)).isTrue();
        assertThat(panel.scrollY()).isEqualTo(bottom);

        assertThat(panel.onPointerScroll(10, 10, 0, WHEEL_UP)).isTrue();
        assertThat(panel.scrollY()).isLessThan(bottom).isGreaterThan(0f);
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
