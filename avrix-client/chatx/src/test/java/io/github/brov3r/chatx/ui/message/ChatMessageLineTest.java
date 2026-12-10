package io.github.brov3r.chatx.ui.message;

import com.avrix.api.config.Config;
import com.lixui.graphics.Color;
import com.lixui.widget.control.RichLabel;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ChatMessageLineTest {

    @Test
    void opacityChangesReuseParsedRuns(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", "Alice", "<RGB:1,0,0>hello");
        ChatMessageLine line = new ChatMessageLine(message, settings);
        int parsed = line.parseCount();
        RichLabel label = (RichLabel) line.widget();
        float alpha = label.spans().getLast().color().a();

        line.setOpacity(0.4f);

        assertThat(line.parseCount()).isEqualTo(parsed);
        assertThat(label.spans().getLast().color().a()).isLessThan(alpha);
    }

    @Test
    void refreshingRunsReparsesTheMarkup(@TempDir Path temp) {
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", "Alice", "hello");
        ChatMessageLine line = new ChatMessageLine(message, settings);
        RichLabel label = (RichLabel) line.widget();
        int parsed = line.parseCount();

        Color updatedText = Color.hex("#00FF00");
        settings.setTextColor(updatedText);
        line.refresh(null);

        assertThat(line.parseCount()).isEqualTo(parsed + 1);
        assertThat(label.spans().getLast().text()).isEqualTo("hello");
        assertThat(label.spans().getLast().color()).isEqualTo(updatedText);
    }
}
