package com.avrix.api.data;

import com.avrix.api.database.Databases;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataTest {

    private static final long TIMEOUT_SECONDS = 20;

    @TempDir
    Path directory;

    @Test
    void sharesServerAndCustomHandlesThroughTheCache() throws Exception {
        PluginData plugin = pluginData("cached-plugin", createDirectory("cached"));

        try {
            PersistentData server = await(Data.loadServerAsync(plugin));
            PersistentData custom = await(Data.loadCustomAsync(plugin, "economy", "global"));

            assertThat(Data.server(plugin)).isSameAs(server);
            assertThat(Data.custom(plugin, "economy", "global")).isSameAs(custom);
            assertThat(custom).isNotSameAs(server);
            assertThatThrownBy(() -> Data.custom(plugin, "economy", "missing"))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            close(plugin);
        }
    }

    @Test
    void isolatesCustomScopesAndServerData() throws Exception {
        PluginData plugin = pluginData("scopes-plugin", createDirectory("scopes"));

        try {
            PersistentData server = await(Data.loadServerAsync(plugin));
            PersistentData alphaOne = await(Data.loadCustomAsync(plugin, "alpha", "one"));
            PersistentData betaOne = await(Data.loadCustomAsync(plugin, "beta", "one"));
            PersistentData alphaTwo = await(Data.loadCustomAsync(plugin, "alpha", "two"));

            server.set("value", 0);
            alphaOne.set("value", 1);
            betaOne.set("value", 2);
            alphaTwo.set("value", 3);

            assertThat(server.getInt("value", -1)).isEqualTo(0);
            assertThat(alphaOne.getInt("value", -1)).isEqualTo(1);
            assertThat(betaOne.getInt("value", -1)).isEqualTo(2);
            assertThat(alphaTwo.getInt("value", -1)).isEqualTo(3);
        } finally {
            close(plugin);
        }
    }

    @Test
    void keepsPluginsApartAcrossReopening() throws Exception {
        Path leftDirectory = createDirectory("left");
        Path rightDirectory = createDirectory("right");
        PluginData left = pluginData("left-plugin", leftDirectory);
        PluginData right = pluginData("right-plugin", rightDirectory);
        PluginData reopenedLeft = null;
        PluginData reopenedRight = null;

        try {
            PersistentData leftServer = await(Data.loadServerAsync(left));
            PersistentData rightServer = await(Data.loadServerAsync(right));
            PersistentData leftCustom = await(Data.loadCustomAsync(left, "shared", "id"));
            PersistentData rightCustom = await(Data.loadCustomAsync(right, "shared", "id"));

            leftServer.set("owner", "left");
            rightServer.set("owner", "right");
            leftCustom.set("owner", "left");
            rightCustom.set("owner", "right");

            assertThat(leftServer.getString("owner", "")).isEqualTo("left");
            assertThat(rightServer.getString("owner", "")).isEqualTo("right");
            assertThat(leftCustom.getString("owner", "")).isEqualTo("left");
            assertThat(rightCustom.getString("owner", "")).isEqualTo("right");

            await(Data.closeAsync(left));
            await(Data.closeAsync(right));
            Databases.closeAll(left);
            Databases.closeAll(right);

            reopenedLeft = pluginData("left-plugin", leftDirectory);
            reopenedRight = pluginData("right-plugin", rightDirectory);

            assertThat(await(Data.loadServerAsync(reopenedLeft)).getString("owner", "")).isEqualTo("left");
            assertThat(await(Data.loadServerAsync(reopenedRight)).getString("owner", "")).isEqualTo("right");
            assertThat(await(Data.loadCustomAsync(reopenedLeft, "shared", "id")).getString("owner", ""))
                    .isEqualTo("left");
            assertThat(await(Data.loadCustomAsync(reopenedRight, "shared", "id")).getString("owner", ""))
                    .isEqualTo("right");
        } finally {
            close(reopenedLeft, reopenedRight, left, right);
        }
    }

    @Test
    void closeAsyncFlushesPendingWritesBeforeTheDatabasesClose() throws Exception {
        Path pluginDirectory = createDirectory("flush");
        PluginData plugin = pluginData("flush-plugin", pluginDirectory);
        PluginData reopened = null;

        try {
            PersistentData server = await(Data.loadServerAsync(plugin));
            PersistentData custom = await(Data.loadCustomAsync(plugin, "economy", "global"));

            server.set("seed", 7L);
            custom.set("balance", 100L);
            custom.setAsync("note", "saved");
            custom.incrementAsync("balance", 25L);

            await(Data.closeAsync(plugin));
            Databases.closeAll(plugin);

            reopened = pluginData("flush-plugin", pluginDirectory);
            PersistentData reopenedServer = await(Data.loadServerAsync(reopened));
            PersistentData reopenedCustom = await(Data.loadCustomAsync(reopened, "economy", "global"));

            assertThat(reopenedServer.getLong("seed", -1L)).isEqualTo(7L);
            assertThat(reopenedCustom.getLong("balance", -1L)).isEqualTo(125L);
            assertThat(reopenedCustom.getString("note", "")).isEqualTo("saved");
        } finally {
            close(reopened, plugin);
        }
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(directory.resolve(name));
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create test data directory " + name, exception);
        }
    }

    private static void close(PluginData... plugins) throws Exception {
        try {
            for (PluginData plugin : plugins) {
                if (plugin != null) {
                    await(Data.closeAsync(plugin));
                }
            }
        } finally {
            Databases.shutdown();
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
