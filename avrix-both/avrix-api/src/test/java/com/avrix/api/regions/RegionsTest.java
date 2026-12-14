package com.avrix.api.regions;

import com.avrix.api.data.Data;
import com.avrix.api.data.PersistentData;
import com.avrix.api.database.Databases;
import com.avrix.api.scheduler.PersistentScheduler;
import com.avrix.api.scheduler.PersistentTask;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration coverage for the region cache, its spatial queries and saved region storage.
 */
class RegionsTest {

    private static final long TIMEOUT_SECONDS = 20L;
    private static final String WORLD = "world";
    private static final Instant TASK_TIME = Instant.parse("2030-01-01T00:00:00Z");

    @TempDir
    Path directory;

    private final List<PluginData> plugins = new ArrayList<>();
    private String previousWorld;

    @BeforeEach
    void rememberWorld() {
        previousWorld = Core.gameSaveWorld();
    }

    @AfterEach
    void tearDown() {
        Core.gameSaveWorld(previousWorld);
        for (PluginData plugin : plugins) {
            Databases.closeAll(plugin);
        }
        Regions.shutdown();
    }

    @Test
    void cacheQueriesAreIsolatedByPluginAndWorld() {
        PluginData alpha = plugin("alpha-plugin", "alpha");
        PluginData beta = plugin("beta-plugin", "beta");
        Region alphaWorld = region(WORLD, "zone", 1, 0, 0, 0, 10, 10, 0);
        Region alphaOther = region("other", "zone", 2, 0, 0, 0, 10, 10, 0);
        Region betaWorld = region(WORLD, "zone", 3, 0, 0, 0, 10, 10, 0);

        Regions.register(alpha, alphaWorld);
        Regions.register(alpha, alphaOther);
        Regions.register(beta, betaWorld);

        assertThat(Regions.get(alpha, WORLD, "zone")).contains(alphaWorld);
        assertThat(Regions.get(alpha, "other", "zone")).contains(alphaOther);
        assertThat(Regions.get(beta, WORLD, "zone")).contains(betaWorld);
        assertThat(Regions.get(beta, "other", "zone")).isEmpty();
        assertThat(Regions.all(alpha, WORLD)).containsExactly(alphaWorld);
        assertThat(Regions.all(beta, WORLD)).containsExactly(betaWorld);
    }

    @Test
    void queriesFilterByShapeOrderByPriorityAndAcceptPlayerCoordinates() {
        Core.gameSaveWorld(WORLD);
        PluginData plugin = plugin("query-plugin", "query");
        Region low = region(WORLD, "low", 1, 0, 0, 0, 10, 10, 0);
        Region high = region(WORLD, "high", 10, 4, 4, 0, 6, 6, 0);
        Region far = region(WORLD, "far", 5, 20, 20, 0, 30, 30, 0);

        Regions.register(plugin, low);
        Regions.register(plugin, high);
        Regions.register(plugin, far);

        assertThat(Regions.at(plugin, WORLD, 5, 5, 0)).containsExactly(high, low);
        assertThat(Regions.at(plugin, WORLD, 15, 15, 0)).isEmpty();
        assertThat(Regions.intersecting(plugin, WORLD, new Cuboid(4, 4, 0, 7, 7, 0)))
                .containsExactly(high, low);

        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getX()).thenReturn(5.0f);
        when(player.getY()).thenReturn(5.0f);
        when(player.getZ()).thenReturn(0.0f);
        assertThat(Regions.at(plugin, player)).containsExactly(high, low);
    }

    @Test
    void temporaryRegionsStayInMemoryAndAreNeverRestored() throws Exception {
        PluginData plugin = plugin("temporary-plugin", "temporary");
        Region saved = region(WORLD, "saved", 1, 0, 0, 0, 10, 10, 0);
        Region temporary = region(WORLD, "temporary", 2, 0, 0, 0, 10, 10, 0);

        Regions.register(plugin, temporary);
        await(Regions.saveAsync(plugin, saved));
        assertThat(Regions.unregister(plugin, WORLD, "temporary")).isTrue();
        assertThat(Regions.unregister(plugin, WORLD, "saved")).isFalse();

        Regions.register(plugin, temporary);
        assertThat(await(Regions.removeAsync(plugin, WORLD, "temporary"))).isFalse();
        assertThat(Regions.get(plugin, WORLD, "temporary")).contains(temporary);

        Databases.closeAll(plugin);
        PluginData reopened = plugin("temporary-plugin", "temporary");

        assertThat(await(Regions.loadAsync(reopened, WORLD))).containsExactly(saved);
        assertThat(Regions.get(reopened, WORLD, "temporary")).isEmpty();
        assertThat(Regions.get(reopened, WORLD, "saved")).contains(saved);
    }

    @Test
    void concurrentSavesKeepSubmissionOrderAndPersistedRemovalWins() throws Exception {
        PluginData plugin = plugin("ordered-plugin", "ordered");
        Region first = region(WORLD, "zone", 1, 0, 0, 0, 10, 10, 0);
        Region second = withData(region(WORLD, "zone", 7, 5, 5, 0, 6, 6, 0),
                Map.of("phase", "second"));

        CompletableFuture<Void> firstSave = Regions.saveAsync(plugin, first);
        CompletableFuture<Void> secondSave = Regions.saveAsync(plugin, second);
        await(CompletableFuture.allOf(firstSave, secondSave));

        assertThat(Regions.get(plugin, WORLD, "zone")).contains(second);

        Databases.closeAll(plugin);
        PluginData reopened = plugin("ordered-plugin", "ordered");
        assertThat(await(Regions.loadAsync(reopened, WORLD))).containsExactly(second);

        assertThat(await(Regions.removeAsync(reopened, WORLD, "zone"))).isTrue();
        assertThat(Regions.get(reopened, WORLD, "zone")).isEmpty();

        Databases.closeAll(reopened);
        PluginData afterRemoval = plugin("ordered-plugin", "ordered");
        assertThat(await(Regions.loadAsync(afterRemoval, WORLD))).isEmpty();
    }

    @Test
    void sharesTheStorageFileWithDataAndSchedulerAndDetachesOnCloseAll() throws Exception {
        PluginData plugin = plugin("integration-plugin", "integration");
        Region region = region(WORLD, "zone", 3, 0, 0, 0, 10, 10, 0);
        await(Regions.saveAsync(plugin, region));

        PersistentData data = await(Data.loadServerAsync(plugin));
        data.set("marker", 42);
        PersistentScheduler scheduler = Scheduler.get().persistent(plugin);
        await(scheduler.readyAsync());
        assertThat(await(scheduler.scheduleAsync(
                PersistentTask.once("integration-job", "handler", "", TASK_TIME)))).isTrue();
        await(Data.flushAsync(plugin));

        Databases.closeAll(plugin);

        assertThat(Regions.all(plugin, WORLD)).isEmpty();
        assertThatThrownBy(() -> scheduler.findAsync("integration-job").join())
                .hasCauseInstanceOf(IllegalStateException.class);

        PluginData reopened = plugin("integration-plugin", "integration");
        assertThat(await(Data.loadServerAsync(reopened)).getInt("marker", 0)).isEqualTo(42);
        assertThat(await(Regions.loadAsync(reopened, WORLD))).containsExactly(region);

        PersistentScheduler reopenedScheduler = Scheduler.get().persistent(reopened);
        await(reopenedScheduler.readyAsync());
        assertThat(await(reopenedScheduler.findAsync("integration-job"))).isPresent();
    }

    @Test
    void closeAllAndShutdownDetachMemoryWithoutDeletingSavedRegions() throws Exception {
        PluginData plugin = plugin("detach-plugin", "detach");
        Region saved = region(WORLD, "saved", 1, 0, 0, 0, 10, 10, 0);
        Region temporary = region(WORLD, "temporary", 2, 0, 0, 0, 10, 10, 0);

        await(Regions.saveAsync(plugin, saved));
        Regions.register(plugin, temporary);
        Regions.closeAll(plugin);

        assertThat(Regions.all(plugin, WORLD)).isEmpty();
        assertThat(await(Regions.loadAsync(plugin, WORLD))).containsExactly(saved);
        Regions.shutdown();
        assertThat(Regions.all(plugin, WORLD)).isEmpty();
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

    private static Region withData(Region region, Map<String, Object> data) {
        return new Region(region.world(), region.id(), region.shape(), region.priority(), data);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
