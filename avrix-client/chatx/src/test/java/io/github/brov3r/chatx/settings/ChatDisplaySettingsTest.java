package io.github.brov3r.chatx.settings;

import com.avrix.api.config.Config;
import com.lixui.geometry.Rect;
import com.lixui.graphics.Color;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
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
    void oldConfigWithoutNewKeysLoadsDefaultsSafely(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("chat.yml");
        Files.writeString(file, "showTime: false\n");

        ChatDisplaySettings settings = new ChatDisplaySettings(new Config<>(file, ChatXConfig.class).load());

        assertThat(settings.showTime()).isFalse();
        assertThat(settings.showTitleBar()).isTrue();
        assertThat(settings.groupMessages()).isFalse();
        assertThat(settings.mentionSound()).isTrue();
        assertThat(settings.messageSpacing()).isEqualTo(ChatDisplaySettings.DEFAULT_MESSAGE_SPACING);
        assertThat(settings.windowBounds()).isEqualTo(Rect.EMPTY);
    }

    @Test
    void changedOptionsAndGeometryPersistAndReload(@TempDir Path temp) {
        Path file = temp.resolve("chat.yml");
        ChatDisplaySettings settings = new ChatDisplaySettings(new Config<>(file, ChatXConfig.class).load());
        settings.setShowTitleBar(false);
        settings.setGroupMessages(true);
        settings.setMentionSound(false);
        settings.setMessageSpacing(7);
        settings.setWindowBounds(new Rect(10.4f, 20.6f, 300.5f, 200.4f));
        settings.save();

        ChatXConfig persisted = new Config<>(file, ChatXConfig.class).load().get();
        assertThat(persisted.showTitleBar).isFalse();
        assertThat(persisted.groupMessages).isTrue();
        assertThat(persisted.mentionSound).isFalse();
        assertThat(persisted.messageSpacing).isEqualTo(7);
        assertThat(persisted.windowX).isEqualTo(10);
        assertThat(persisted.windowY).isEqualTo(21);
        assertThat(persisted.windowWidth).isEqualTo(301);
        assertThat(persisted.windowHeight).isEqualTo(200);

        ChatDisplaySettings reloaded = new ChatDisplaySettings(new Config<>(file, ChatXConfig.class).load());
        assertThat(reloaded.showTitleBar()).isFalse();
        assertThat(reloaded.groupMessages()).isTrue();
        assertThat(reloaded.mentionSound()).isFalse();
        assertThat(reloaded.messageSpacing()).isEqualTo(7);
        assertThat(reloaded.windowBounds()).isEqualTo(new Rect(10, 21, 301, 200));
    }

    @Test
    void messageSpacingIsClampedToTheSupportedRange(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        settings.setMessageSpacing(-1);
        assertThat(settings.messageSpacing()).isZero();
        settings.setMessageSpacing(ChatDisplaySettings.MAX_MESSAGE_SPACING + 1);
        assertThat(settings.messageSpacing()).isEqualTo(ChatDisplaySettings.MAX_MESSAGE_SPACING);

        ChatXConfig low = new ChatXConfig();
        low.messageSpacing = -5;
        Config<ChatXConfig> lowConfig = new Config<>(temp.resolve("low.yml"), ChatXConfig.class).load();
        lowConfig.set(low);
        assertThat(new ChatDisplaySettings(lowConfig).messageSpacing()).isZero();

        ChatXConfig high = new ChatXConfig();
        high.messageSpacing = 100;
        Config<ChatXConfig> highConfig = new Config<>(temp.resolve("high.yml"), ChatXConfig.class).load();
        highConfig.set(high);
        assertThat(new ChatDisplaySettings(highConfig).messageSpacing())
                .isEqualTo(ChatDisplaySettings.MAX_MESSAGE_SPACING);
    }

    @Test
    void windowBoundsChangesDoNotNotifyDisplayListeners(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        AtomicInteger notifications = new AtomicInteger();
        settings.addListener(notifications::incrementAndGet);

        settings.setWindowBounds(Rect.EMPTY);
        assertThat(settings.isDirty()).isFalse();

        settings.setWindowBounds(new Rect(5.4f, 6.6f, 320.5f, 240.5f));
        assertThat(settings.windowBounds()).isEqualTo(new Rect(5, 7, 321, 241));
        assertThat(settings.isDirty()).isTrue();
        assertThat(notifications).hasValue(0);

        settings.save();
        settings.setWindowBounds(new Rect(5, 7, 321, 241));
        assertThat(settings.isDirty()).isFalse();
        assertThat(notifications).hasValue(0);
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
