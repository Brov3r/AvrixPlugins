package io.github.brov3r.chatx.settings;

import com.avrix.api.config.Config;
import com.lixui.graphics.Color;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class ChatDisplaySettingsTest {

    @Test
    void colorListenersObserveTheNewValue(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);

        Color player = Color.hex("#112233");
        assertNotified(settings, () -> settings.roleColor(ChatEntry.Role.PLAYER),
                () -> settings.setPlayerColor(player), player);

        Color admin = Color.hex("#223344");
        assertNotified(settings, () -> settings.roleColor(ChatEntry.Role.ADMIN),
                () -> settings.setAdminColor(admin), admin);

        Color server = Color.hex("#334455");
        assertNotified(settings, () -> settings.roleColor(ChatEntry.Role.SERVER),
                () -> settings.setServerColor(server), server);

        Color time = Color.hex("#445566");
        assertNotified(settings, settings::timeColor, () -> settings.setTimeColor(time), time);

        Color text = Color.hex("#556677");
        assertNotified(settings, settings::textColor, () -> settings.setTextColor(text), text);

        Color level = Color.hex("#667788");
        assertNotified(settings, () -> settings.levelColor(ChatEntry.Level.SAY),
                () -> settings.setLevelColor(ChatEntry.Level.SAY, level), level);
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
    }

    private static void assertNotified(
            ChatDisplaySettings settings, Supplier<Color> current, Runnable change, Color expected) {
        AtomicReference<Color> observed = new AtomicReference<>();
        Runnable listener = () -> observed.set(current.get());
        settings.addListener(listener);
        try {
            change.run();
            assertThat(observed.get()).isEqualTo(expected);
        } finally {
            settings.removeListener(listener);
        }
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
