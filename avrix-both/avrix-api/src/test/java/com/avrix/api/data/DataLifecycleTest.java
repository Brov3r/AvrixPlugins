package com.avrix.api.data;

import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.ServerSavePhaseEvent;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that persistent data installs exactly one shared save listener and flushes on save start.
 */
class DataLifecycleTest {

    private static final String STORAGE_DATABASE = "avrix-storage";
    private static final String EXISTS_ROW_SQL = "SELECT 1 FROM persistent_data";
    private static final String VALUE_KEY = "lifecycle";
    private static final int FIRST_VALUE = 11;
    private static final int SECOND_VALUE = 22;
    private static final long TIMEOUT_SECONDS = 20;

    @TempDir
    Path directory;

    @Test
    void sharesOneSaveListenerUntilTheLastPluginClosesAndFlushesOnSaveStart() throws Exception {
        PluginData first = pluginData("first-plugin", createDirectory("first"));
        PluginData second = pluginData("second-plugin", createDirectory("second"));
        int baseline = EventManager.getSubscriberCount(AvrixEvents.SERVER_SAVE_PHASE);

        try {
            PersistentData firstData = await(Data.loadServerAsync(first));
            assertThat(EventManager.getSubscriberCount(AvrixEvents.SERVER_SAVE_PHASE))
                    .isEqualTo(baseline + 1);

            PersistentData secondData = await(Data.loadServerAsync(second));
            assertThat(EventManager.getSubscriberCount(AvrixEvents.SERVER_SAVE_PHASE))
                    .isEqualTo(baseline + 1);

            assertThat(await(Data.loadServerAsync(first))).isSameAs(firstData);
            assertThat(await(Data.loadServerAsync(second))).isSameAs(secondData);
            assertThat(EventManager.getSubscriberCount(AvrixEvents.SERVER_SAVE_PHASE))
                    .isEqualTo(baseline + 1);

            firstData.set(VALUE_KEY, FIRST_VALUE);
            secondData.set(VALUE_KEY, SECOND_VALUE);
            assertThat(firstData.getInt(VALUE_KEY, -1)).isEqualTo(FIRST_VALUE);
            assertThat(secondData.getInt(VALUE_KEY, -1)).isEqualTo(SECOND_VALUE);

            EventManager.publish(AvrixEvents.SERVER_SAVE_PHASE,
                    new ServerSavePhaseEvent(ServerSavePhaseEvent.Phase.STARTED, false, 0L));

            SqliteDatabase firstDatabase = Databases.open(first, STORAGE_DATABASE);
            SqliteDatabase secondDatabase = Databases.open(second, STORAGE_DATABASE);
            assertThat(await(firstDatabase.existsAsync(EXISTS_ROW_SQL))).isTrue();
            assertThat(await(secondDatabase.existsAsync(EXISTS_ROW_SQL))).isTrue();

            await(Data.closeAsync(first));
            Databases.closeAll(first);
            assertThat(EventManager.getSubscriberCount(AvrixEvents.SERVER_SAVE_PHASE))
                    .isEqualTo(baseline + 1);

            await(Data.closeAsync(second));
            Databases.closeAll(second);
            assertThat(EventManager.getSubscriberCount(AvrixEvents.SERVER_SAVE_PHASE))
                    .isEqualTo(baseline);
        } finally {
            try {
                close(first);
            } finally {
                close(second);
            }
        }
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(directory.resolve(name));
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create test data directory " + name, exception);
        }
    }

    private static PluginData pluginData(String id, Path dataDirectory) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getDataDirectory()).thenReturn(Optional.of(dataDirectory));
        return data;
    }

    private static void close(PluginData plugin) throws Exception {
        try {
            await(Data.closeAsync(plugin));
        } finally {
            Databases.closeAll(plugin);
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
