package com.avrix.api.data;

import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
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

class ManagedDataCloseTest {

    private static final long TIMEOUT_SECONDS = 20;
    private static final String STORE = "avrix-storage";

    @TempDir
    Path directory;

    @Test
    void closeAllFlushesPersistentDataBeforeClosingTheManagedStore() throws Exception {
        PluginData plugin = pluginData("flush-plugin", createDirectory("flush"));

        try {
            PersistentData server = await(Data.loadServerAsync(plugin));
            server.set("n", 42);

            Databases.closeAll(plugin);

            assertThat(await(Data.loadServerAsync(plugin)).getInt("n", 0)).isEqualTo(42);
        } finally {
            Databases.shutdown();
        }
    }

    @Test
    void closeAllFromTheStoreWorkerDrainsAfterTheCallback() throws Exception {
        PluginData plugin = pluginData("worker-plugin", createDirectory("worker"));

        try {
            PersistentData server = await(Data.loadServerAsync(plugin));
            server.set("n", 42);
            SqliteDatabase store = Databases.open(plugin, STORE);

            await(store.submit(connection -> {
                Databases.closeAll(plugin);
                return null;
            }));
            await(store.closeAsync());

            assertThat(store.isOpen()).isFalse();
            assertThat(await(Data.loadServerAsync(plugin)).getInt("n", 0)).isEqualTo(42);
        } finally {
            Databases.shutdown();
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

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
