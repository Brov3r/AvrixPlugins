package io.github.brov3r.chatx.ui;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.widget.Widget;
import com.lixui.widget.control.NumberStepper;
import com.lixui.widget.control.Slider;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.message.ChatHistoryOverlay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatSettingsPanelTest {

    @Test
    void steppersMatchTheSettingsRanges(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatSettingsPanel panel = new ChatSettingsPanel(settings);
        List<NumberStepper> steppers = new ArrayList<>();
        collect(panel.content(), steppers);

        assertThat(steppers).hasSize(5);
        assertStepper(steppers.get(0), 10, 100, 5);
        assertStepper(steppers.get(1), 0, 100, 5);
        assertStepper(steppers.get(2), 20, ChatDisplaySettings.MAX_HISTORY_LIMIT, 10);
        assertStepper(steppers.get(3), 1, 30, 1);
        assertStepper(steppers.get(4), 10, 100, 5);
    }

    @Test
    void historyLimitAppliesTypedValueOnlyAfterSubmit(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatSettingsPanel panel = new ChatSettingsPanel(settings);
        List<NumberStepper> steppers = new ArrayList<>();
        collect(panel.content(), steppers);
        ChatSettingsPanel.HistoryLimitStepper stepper =
                (ChatSettingsPanel.HistoryLimitStepper) steppers.get(2);

        ChatHistoryOverlay overlay = new ChatHistoryOverlay(settings);
        List<ChatEntry> messages = new ArrayList<>();
        for (int index = 0; index < 100; index++) {
            messages.add(new ChatEntry(ChatEntry.Role.SERVER, "12:00", ChatEntry.Level.ALL,
                    "", "", "", "message " + index));
        }
        overlay.showMessages(messages, new Rect(0, 0, 200, 80), 5);

        for (String draft : List.of("1", "10", "100", "1000")) {
            stepper.setText(draft);
            assertThat(settings.historyLimit())
                    .isEqualTo(ChatDisplaySettings.DEFAULT_HISTORY_LIMIT);
            assertThat(renderedRows(overlay)).isEqualTo(100);
        }

        settings.setShowTime(!settings.showTime());
        assertThat(stepper.text()).isEqualTo("1000");
        assertThat(settings.historyLimit())
                .isEqualTo(ChatDisplaySettings.DEFAULT_HISTORY_LIMIT);
        assertThat(renderedRows(overlay)).isEqualTo(100);

        stepper.onSubmitted();
        assertThat(settings.historyLimit()).isEqualTo(1000);
        assertThat(renderedRows(overlay)).isEqualTo(100);

        stepper.setValue(30);
        assertThat(settings.historyLimit()).isEqualTo(30);
        assertThat(renderedRows(overlay)).isEqualTo(30);
    }

    @Test
    void messageSpacingSliderUpdatesSettingsInBothDirections(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatSettingsPanel panel = new ChatSettingsPanel(settings);
        List<Slider> sliders = new ArrayList<>();
        collectSliders(panel.content(), sliders);

        assertThat(sliders).hasSize(1);
        Slider slider = sliders.getFirst();
        assertThat(slider.value()).isEqualTo((float) settings.messageSpacing());

        slider.setValue(ChatDisplaySettings.MAX_MESSAGE_SPACING);
        assertThat(slider.value()).isEqualTo((float) ChatDisplaySettings.MAX_MESSAGE_SPACING);
        assertThat(settings.messageSpacing()).isEqualTo(ChatDisplaySettings.MAX_MESSAGE_SPACING);

        slider.setValue(0);
        assertThat(slider.value()).isZero();
        assertThat(settings.messageSpacing()).isZero();

        settings.setMessageSpacing(ChatDisplaySettings.DEFAULT_MESSAGE_SPACING);
        assertThat(slider.value()).isEqualTo((float) ChatDisplaySettings.DEFAULT_MESSAGE_SPACING);
    }

    @Test
    void opacitySteppersKeepTypedDraftAndApplyLiveValues(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatSettingsPanel panel = new ChatSettingsPanel(settings);
        List<NumberStepper> steppers = new ArrayList<>();
        collect(panel.content(), steppers);
        NumberStepper opacity = steppers.get(0);
        NumberStepper historyOpacity = steppers.get(4);

        opacity.setText("5");
        historyOpacity.setText("5");
        assertThat(opacity.text()).isEqualTo("5");
        assertThat(historyOpacity.text()).isEqualTo("5");

        opacity.setText("50");
        historyOpacity.setText("50");
        assertThat(opacity.text()).isEqualTo("50");
        assertThat(historyOpacity.text()).isEqualTo("50");
        assertThat(settings.opacity()).isEqualTo(0.5f);
        assertThat(settings.historyOpacity()).isEqualTo(0.5f);

        settings.setOpacity(0.2f);
        settings.setHistoryOpacity(0.3f);
        assertThat(opacity.text()).isEqualTo("20");
        assertThat(historyOpacity.text()).isEqualTo("30");
        assertThat(opacity.value()).isEqualTo(20);
        assertThat(historyOpacity.value()).isEqualTo(30);
    }

    private static void collectSliders(Widget widget, List<Slider> sliders) {
        if (widget instanceof Slider slider) {
            sliders.add(slider);
        }
        for (Widget child : widget.children()) {
            collectSliders(child, sliders);
        }
    }

    private static int renderedRows(ChatHistoryOverlay overlay) {
        // The history body keeps a bottom spacer as its first child.
        return overlay.content().children().size() - 1;
    }

    private static void assertStepper(NumberStepper stepper, double minimum, double maximum, double step) {
        assertThat(stepper.minimum()).isEqualTo(minimum);
        assertThat(stepper.maximum()).isEqualTo(maximum);
        assertThat(stepper.step()).isEqualTo(step);
    }

    private static void collect(Widget widget, List<NumberStepper> steppers) {
        if (widget instanceof NumberStepper stepper) {
            steppers.add(stepper);
        }
        for (Widget child : widget.children()) {
            collect(child, steppers);
        }
    }
}
