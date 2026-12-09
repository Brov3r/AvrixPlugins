package io.github.brov3r.chatx.settings;

import com.avrix.api.config.Config;
import com.lixui.graphics.Color;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ChatDisplaySettingsTest {

    @Test
    void colorListenersObserveTheNewValue(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        AtomicReference<Color> observed = new AtomicReference<>();
        settings.addListener(() -> observed.set(settings.roleColor(ChatEntry.Role.PLAYER)));

        Color player = Color.hex("#112233");
        settings.setPlayerColor(player);
        assertThat(observed.get()).isEqualTo(player);

        settings.addListener(() -> observed.set(settings.roleColor(ChatEntry.Role.ADMIN)));
        Color admin = Color.hex("#223344");
        settings.setAdminColor(admin);
        assertThat(observed.get()).isEqualTo(admin);

        settings.addListener(() -> observed.set(settings.roleColor(ChatEntry.Role.SERVER)));
        Color server = Color.hex("#334455");
        settings.setServerColor(server);
        assertThat(observed.get()).isEqualTo(server);

        settings.addListener(() -> observed.set(settings.timeColor()));
        Color time = Color.hex("#445566");
        settings.setTimeColor(time);
        assertThat(observed.get()).isEqualTo(time);

        settings.addListener(() -> observed.set(settings.textColor()));
        Color text = Color.hex("#556677");
        settings.setTextColor(text);
        assertThat(observed.get()).isEqualTo(text);

        settings.addListener(() -> observed.set(settings.levelColor(ChatEntry.Level.SAY)));
        Color level = Color.hex("#667788");
        settings.setLevelColor(ChatEntry.Level.SAY, level);
        assertThat(observed.get()).isEqualTo(level);
    }

    @Test
    void changesStayDirtyUntilSaveWritesTheFile(@TempDir Path temp) {
        Path file = temp.resolve("chat.yml");
        ChatDisplaySettings settings = new ChatDisplaySettings(
                new Config<>(file, ChatXConfig.class).load());
        assertThat(settings.isDirty()).isFalse();

        settings.setShowTime(false);
        assertThat(settings.isDirty()).isTrue();

        settings.save();
        assertThat(settings.isDirty()).isFalse();
        ChatXConfig persisted = new Config<>(file, ChatXConfig.class).load().get();
        assertThat(persisted.showTime).isFalse();
    }

    @Test
    void historyLimitIsClampedToTheSupportedRange(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setHistoryLimit(0);
        assertThat(settings.historyLimit()).isEqualTo(1);
        settings.setHistoryLimit(100_000);
        assertThat(settings.historyLimit()).isEqualTo(ChatDisplaySettings.MAX_HISTORY_LIMIT);

        ChatXConfig config = new ChatXConfig();
        config.historyLimit = 100_000;
        Config<ChatXConfig> loaded = new Config<>(temp.resolve("stored.yml"), ChatXConfig.class).load();
        loaded.set(config);
        assertThat(new ChatDisplaySettings(loaded).historyLimit())
                .isEqualTo(ChatDisplaySettings.MAX_HISTORY_LIMIT);
    }

    @Test
    void opacitySettingsAcceptTheAdvertisedTenPercentMinimum(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setOpacity(0.01f);
        settings.setHistoryOpacity(0.01f);
        assertThat(settings.opacity()).isEqualTo(0.1f);
        assertThat(settings.historyOpacity()).isEqualTo(0.1f);
        assertThat(ChatDisplaySettings.MIN_OPACITY_PERCENT).isEqualTo(10);
        assertThat(ChatDisplaySettings.MIN_HISTORY_OPACITY_PERCENT).isEqualTo(10);
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
