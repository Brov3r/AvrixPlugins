package com.avrix.api.regions;

import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Covers conflicts between temporary and saved regions, including pending saves abandoned while the
 * shared storage worker is held.
 */
class RegionConflictTest {

    private static final long TIMEOUT_SECONDS = 20L;
    private static final String WORLD = "world";
    private static final String STORAGE = "avrix-storage";

    @TempDir
    Path directory;

    private final List<PluginData> plugins = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (PluginData plugin : plugins) {
            Databases.closeAll(plugin);
        }
        Regions.shutdown();
    }

    @Test
    void temporaryKeyThatMatchesStoredRegionFailsLoadWithoutPartialMerge() throws Exception {
        PluginData plugin = plugin("conflict-plugin", "conflict");
        Region first = region(WORLD, "first", 1, 0, 0, 0, 10, 10, 0);
        Region second = region(WORLD, "second", 2, 0, 0, 0, 10, 10, 0);
        Region temporary = region(WORLD, "second", 7, 20, 20, 0, 30, 30, 0);

        await(Regions.saveAsync(plugin, first));
        await(Regions.saveAsync(plugin, second));

        Regions.closeAll(plugin);
        assertThat(Regions.all(plugin, WORLD)).isEmpty();

        Regions.register(plugin, temporary);

        assertThatThrownBy(() -> await(Regions.loadAsync(plugin, WORLD)))
                .isInstanceOf(ExecutionException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class);

        assertThat(Regions.all(plugin, WORLD)).containsExactly(temporary);
        assertThat(Regions.get(plugin, WORLD, "first")).isEmpty();
        assertThat(Regions.get(plugin, WORLD, "second")).contains(temporary);

        assertThatThrownBy(() -> await(Regions.saveAsync(plugin, temporary)))
                .isInstanceOf(ExecutionException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class);

        assertThat(Regions.unregister(plugin, WORLD, "second")).isTrue();
        assertThat(await(Regions.loadAsync(plugin, WORLD))).containsExactlyInAnyOrder(first, second);
        assertThat(Regions.all(plugin, WORLD)).containsExactlyInAnyOrder(first, second);
        assertThat(Regions.get(plugin, WORLD, "second")).contains(second);

        assertThatThrownBy(() -> Regions.register(plugin, first))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("saved");
    }

    @Test
    void closeAllWhileTheStorageWorkerIsHeldFailsPendingSavesAndLeavesCachesEmpty() throws Exception {
        PluginData plugin = plugin("blocked-plugin", "blocked");
        Region first = region(WORLD, "first", 1, 0, 0, 0, 10, 10, 0);
        Region second = region(WORLD, "second", 2, 0, 0, 0, 10, 10, 0);
        Region temporary = region(WORLD, "first", 9, 50, 50, 0, 60, 60, 0);
        CountDownLatch workerHeld = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);

        assertThat(await(Regions.loadAsync(plugin, WORLD))).isEmpty();
        SqliteDatabase store = Databases.open(plugin, STORAGE);
        try {
            CompletableFuture<Void> holding = store.submit(connection -> {
                workerHeld.countDown();
                await(releaseWorker, "The storage worker was never released");
                return null;
            });
            await(workerHeld, "The storage worker never started");

            CompletableFuture<Void> firstSave = Regions.saveAsync(plugin, first);
            assertThatThrownBy(() -> Regions.register(plugin, temporary))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("cannot be temporary");

            CompletableFuture<Void> secondSave = Regions.saveAsync(plugin, second);
            assertThat(firstSave.isDone()).isFalse();
            assertThat(secondSave.isDone()).isFalse();

            Regions.closeAll(plugin);
            assertDetachedFailure(firstSave);
            assertDetachedFailure(secondSave);

            releaseWorker.countDown();
            await(holding);
            assertThat(await(store.existsAsync("SELECT 1"))).isTrue();

            assertThat(Regions.all(plugin, WORLD)).isEmpty();
            assertThat(Regions.get(plugin, WORLD, "first")).isEmpty();
            assertThat(Regions.get(plugin, WORLD, "second")).isEmpty();
        } finally {
            releaseWorker.countDown();
        }
    }

    private PluginData plugin(String id, String directoryName) {
        PluginData plugin = pluginData(id, createDirectory(directoryName));
        plugins.add(plugin);
        return plugin;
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

    private static Region region(String world, String id, int priority,
            float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return new Region(world, id, new Cuboid(minX, minY, minZ, maxX, maxY, maxZ), priority);
    }

    private static void assertDetachedFailure(CompletableFuture<?> future) {
        assertThatThrownBy(() -> future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    private static void await(CountDownLatch latch, String failure) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException(failure);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure, exception);
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
