package io.github.brov3r.chatx.ui;

import com.avrix.api.config.Config;
import com.lixui.widget.Widget;
import com.lixui.widget.control.NumberStepper;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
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

        assertThat(steppers).anySatisfy(stepper -> assertThat(stepper.minimum()).isEqualTo(10));
        assertThat(steppers).anySatisfy(
                stepper -> assertThat(stepper.maximum()).isEqualTo(ChatDisplaySettings.MAX_HISTORY_LIMIT));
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
