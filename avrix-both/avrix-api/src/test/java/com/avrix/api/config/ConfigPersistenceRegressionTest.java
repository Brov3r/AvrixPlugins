package com.avrix.api.config;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class ConfigPersistenceRegressionTest {
    @Test
    void mergesIndependentEditsAndKeepsUnknownYamlAndComments(@TempDir Path temp) throws Exception {
        Path file = Files.writeString(temp.resolve("config.yml"), """
                # Header without a separating blank line
                title: Before
                limit: 5
                entries:
                - name: First
                  # Keep this annotation
                  extra: custom
                additional: retained
                """);
        Config<Settings> config = new Config<>(file, Settings.class).load();
        var live = config.node();
        var additional = live.node("additional");
        live.node("title").raw("Edited in YAML");
        live.node("limit").comment("Keep the limit comment");

        config.updateAndGet(current -> new Settings(current.title(), 10, List.of(
                new Entry("First"), new Entry("Second"))));
        assertThat(config.node()).isSameAs(live);
        assertThat(config.get().title()).isEqualTo("Before");
        additional.raw("Edited after the model update");
        config.updateAndGet(current -> new Settings(current.title(), current.limit(), List.of(
                new Entry("Renamed"), new Entry("Second"))));
        config.reload();

        assertThat(config.get()).isEqualTo(new Settings("Edited in YAML", 10,
                List.of(new Entry("Renamed"), new Entry("Second"))));
        assertThat(config.node().node("entries", 0, "extra").getString()).isEqualTo("custom");
        assertThat(config.node().node("additional").getString()).isEqualTo("Edited after the model update");
        assertThat(Files.readString(file)).containsOnlyOnce("# Header without a separating blank line")
                .contains("# Keep this annotation", "# Keep the limit comment");
    }

    @Test
    void savesAConsumerMutationAlongsideANodeEdit(@TempDir Path temp) throws Exception {
        Path file = Files.writeString(temp.resolve("config.yml"), "title: Old\nlimit: 5\n");
        Config<MutableSettings> config = new Config<>(file, MutableSettings.class).load();
        config.node().node("title").raw("Edited in YAML");
        config.update(settings -> settings.limit++);
        assertThat(config.get().title).isEqualTo("Old");

        config.reload();
        assertThat(config.get().title).isEqualTo("Edited in YAML");
        assertThat(config.get().limit).isEqualTo(6);
    }

    @Test
    void conflictingValueEditsFailAndCanBeReconciled(@TempDir Path temp) throws Exception {
        Path file = Files.writeString(temp.resolve("config.yml"), "title: Original\nlimit: 5\n");
        Config<Settings> config = new Config<>(file, Settings.class).load();
        config.node().node("limit").raw(20);
        config.save();

        assertThatThrownBy(() -> config.updateAndGet(old -> new Settings(old.title(), 30, old.entries())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("limit");
        assertThat(Files.readString(file)).contains("limit: 20");
        assertThat(config.get().limit()).isEqualTo(5);
        assertThat(config.node().node("limit").getInt()).isEqualTo(20);

        config.updateAndGet(old -> new Settings(old.title(), 20, old.entries()));
        config.reload();
        assertThat(config.get().limit()).isEqualTo(20);
    }

    @Test
    void writeFailureDoesNotPublishModelOrNodeAndCanBeRetried(@TempDir Path temp) throws Exception {
        Path file = Files.writeString(temp.resolve("config.yml"), "title: Old\nlimit: 7\n");
        Config<Settings> config = new Config<>(file, Settings.class).load();
        Settings original = config.get();
        var originalNode = config.node();
        Files.delete(file);
        Files.createDirectory(file);
        Files.writeString(file.resolve("obstruction"), "stop replacement");

        assertThatThrownBy(() -> config.updateAndGet(old -> new Settings("New", 8, old.entries())))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("Failed to save");
        assertThat(config.get()).isSameAs(original);
        assertThat(config.node()).isSameAs(originalNode);
        assertThat(originalNode.node("limit").getInt()).isEqualTo(7);

        Files.delete(file.resolve("obstruction"));
        Files.delete(file);
        config.updateAndGet(old -> new Settings("New", 8, old.entries()));
        config.reload();
        assertThat(config.get()).isEqualTo(new Settings("New", 8, original.entries()));
    }

    @Test
    void reloadNotifiesOnlyAfterSuccessfulCommitAndUnlock(@TempDir Path temp) throws Exception {
        String oldRoot = System.getProperty("avrix.plugins.root");
        System.setProperty("avrix.plugins.root", temp.toString());
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn("settings-plugin");
        when(data.getPluginFile()).thenReturn(Optional.empty());
        try (var reader = Executors.newSingleThreadExecutor()) {
            Path file = ConfigManager.resolvePath(data.id(), "nested/options.yml");
            Files.createDirectories(file.getParent());
            Files.writeString(file, "title: Before\nlimit: 5\n");
            List<String> notifications = new ArrayList<>();
            Thread caller = Thread.currentThread();
            Object listener = new Object() {
                @SubscribeEvent(AvrixEvents.PLUGIN_CONFIG_RELOADED)
                void reload(String pluginId, String relativePath) throws Exception {
                    if (Thread.currentThread() == caller) {
                        Settings read = reader.submit(() -> ConfigManager.get(pluginId, relativePath, Settings.class)
                                .get()).get(5, TimeUnit.SECONDS);
                        notifications.add(pluginId + ":" + relativePath + ":" + read.title());
                    }
                }
            };
            EventManager.register(listener);
            try {
                Config<Settings> config = ConfigManager.load(data, "nested/options.yml", Settings.class);
                assertThat(ConfigManager.load(data, "nested/./options.yml", Settings.class)).isSameAs(config);
                config.save();
                Files.delete(file);
                assertThatThrownBy(config::reload).isInstanceOf(RuntimeException.class);
                assertThat(config.get().title()).isEqualTo("Before");
                assertThat(config.node().node("title").getString()).isEqualTo("Before");
                assertThat(notifications).isEmpty();

                Files.writeString(file, "title: After\nlimit: 8\n");
                ConfigManager.reloadAll();
                assertThat(notifications).containsExactly("settings-plugin:nested/options.yml:After");
            } finally {
                EventManager.unregister(listener);
                ConfigManager.unload(data);
            }
        } finally {
            if (oldRoot == null) {
                System.clearProperty("avrix.plugins.root");
            } else {
                System.setProperty("avrix.plugins.root", oldRoot);
            }
        }
    }

    @Test
    void savesAPathWithNoParent(@TempDir Path temp) throws Exception {
        try (var fileSystem = FileSystems.newFileSystem(temp.resolve("files.zip"), Map.of("create", "true"))) {
            Path file = fileSystem.getPath("config.yml");
            assertThat(file.getParent()).isNull();
            Files.writeString(file, "title: Before\nlimit: 5\n");
            Config<Settings> config = new Config<>(file, Settings.class).load();
            config.updateAndGet(old -> new Settings(old.title(), 6, old.entries()));
            config.reload();
            assertThat(config.get().limit()).isEqualTo(6);
        }
    }

    /**
     * Typed settings used alongside an editable YAML tree.
     */
    @ConfigSerializable
    public record Settings(String title, int limit, List<Entry> entries) {
    }

    /**
     * The plugin maps only the name in each entry.
     */
    @ConfigSerializable
    public record Entry(String name) {
    }

    /**
     * Mutable settings for testing in-place consumer updates.
     */
    @ConfigSerializable
    public static final class MutableSettings {
        private String title;
        private int limit;
    }
}
