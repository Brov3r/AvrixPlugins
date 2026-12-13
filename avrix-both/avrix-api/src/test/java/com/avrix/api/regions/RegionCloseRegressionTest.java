package com.avrix.api.regions;

import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Regression coverage for closing a region owner while lifecycle events are published and while
 * queued storage operations are abandoned.
 */
class RegionCloseRegressionTest {

    private static final long TIMEOUT_SECONDS = 20L;
    private static final long CALLBACK_TIMEOUT_SECONDS = 5L;
    private static final String WORLD = "close-regression-world";
    private static final String STORAGE = "avrix-storage";
    private static final String FIRST_ID = "first";

    @TempDir
    Path directory;

    private final List<PluginData> plugins = new ArrayList<>();

    private Recorder recorder;
    private String previousWorld;

    @BeforeEach
    void setUp() {
        previousWorld = Core.gameSaveWorld;
        Core.gameSaveWorld = null;
        recorder = new Recorder();
        EventManager.register(recorder);
    }

    @AfterEach
    void tearDown() {
        EventManager.unregister(recorder);
        Core.gameSaveWorld = previousWorld;
        for (PluginData plugin : plugins) {
            Regions.closeAll(plugin);
            RegionTracker.close(plugin);
            Databases.closeAll(plugin);
        }
        Regions.shutdown();
    }

    @Test
    void createdListenerClosingAndReopeningOwnerDropsSecondCreationAndStalePresence() {
        PluginData owner = plugin("lifecycle-plugin", "lifecycle");
        Region first = region("first", 1);
        Region second = region("second", 2);
        Region reopened = region("reopened", 3);
        IsoPlayer player = player(5f, 5f, 0f);

        Regions.register(owner, first);
        Regions.register(owner, second);
        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactlyInAnyOrder("enter:first", "enter:second");
        recorder.clearPresence();

        recorder.onFirstCreated = () -> {
            Regions.closeAll(owner);
            Regions.register(owner, reopened);
        };

        RegionTracker.tick();

        assertThat(recorder.lifecycle).containsExactly("created:first");
        assertThat(Regions.all(owner, WORLD)).containsExactly(reopened);

        recorder.clearLifecycle();
        recorder.onFirstCreated = null;
        RegionTracker.tick();

        assertThat(recorder.lifecycle).containsExactly("created:reopened");

        RegionTracker.sample(WORLD, List.of(player));

        assertThat(recorder.presence).containsExactly("enter:reopened");
    }

    @Test
    void abandoningQueuedOperationsFailsEveryFutureWithoutBlockingLaterCallbacks() throws Exception {
        PluginData owner = plugin("queued-plugin", "queued");
        CountDownLatch workerHeld = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        CountDownLatch secondQueuedFailed = new CountDownLatch(1);
        CountDownLatch firstQueuedCallback = new CountDownLatch(1);
        AtomicBoolean sawSecondQueuedFailure = new AtomicBoolean();

        assertThat(await(Regions.loadAsync(owner, WORLD))).isEmpty();
        SqliteDatabase store = Databases.open(owner, STORAGE);
        CompletableFuture<Void> holding = store.submit(connection -> {
            workerHeld.countDown();
            await(releaseWorker, "The storage worker was never released");
            return null;
        });

        try {
            await(workerHeld, "The storage worker never started");

            CompletableFuture<Void> runningSave = Regions.saveAsync(owner, region("running", 1));
            CompletableFuture<Void> firstQueuedSave = Regions.saveAsync(owner, region("first-queued", 2));
            CompletableFuture<Void> secondQueuedSave = Regions.saveAsync(owner, region("second-queued", 3));

            secondQueuedSave.whenComplete((value, failure) -> secondQueuedFailed.countDown());
            firstQueuedSave.whenComplete((value, failure) -> {
                try {
                    sawSecondQueuedFailure.set(
                            secondQueuedFailed.await(CALLBACK_TIMEOUT_SECONDS, TimeUnit.SECONDS));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    firstQueuedCallback.countDown();
                }
            });

            assertThat(runningSave.isDone()).isFalse();
            assertThat(firstQueuedSave.isDone()).isFalse();
            assertThat(secondQueuedSave.isDone()).isFalse();

            Thread closer = Thread.ofVirtual()
                    .name("region-close-regression")
                    .start(() -> Regions.closeAll(owner));
            closer.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));

            assertThat(closer.isAlive()).isFalse();
            assertThat(firstQueuedCallback.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(sawSecondQueuedFailure.get()).isTrue();
            assertThat(secondQueuedFailed.getCount()).isZero();

            assertDetachedFailure(runningSave);
            assertDetachedFailure(firstQueuedSave);
            assertDetachedFailure(secondQueuedSave);
            assertThat(Regions.all(owner, WORLD)).isEmpty();
        } finally {
            releaseWorker.countDown();
        }

        await(holding);
        assertThat(await(store.existsAsync("SELECT 1"))).isTrue();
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

    private static Region region(String id, int priority) {
        return new Region(WORLD, id,
                new Cuboid(0f, 0f, 0f, 10f, 10f, 10f), priority);
    }

    private static IsoPlayer player(float x, float y, float z) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getX()).thenReturn(x);
        when(player.getY()).thenReturn(y);
        when(player.getZ()).thenReturn(z);
        return player;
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

    /**
     * Collects region lifecycle and presence notices and allows the created listener to close and
     * reopen its owner.
     */
    private static final class Recorder {

        private final List<String> lifecycle = new ArrayList<>();
        private final List<String> presence = new ArrayList<>();
        private Runnable onFirstCreated;

        @SubscribeEvent(AvrixEvents.REGION_CREATED)
        void onCreated(PluginData plugin, Region region) {
            lifecycle.add("created:" + region.id());
            if (onFirstCreated != null && FIRST_ID.equals(region.id())) {
                onFirstCreated.run();
            }
        }

        @SubscribeEvent(AvrixEvents.REGION_ENTER)
        void onEnter(PluginData plugin, Region region, IsoPlayer player) {
            presence.add("enter:" + region.id());
        }

        @SubscribeEvent(AvrixEvents.REGION_LEAVE)
        void onLeave(PluginData plugin, Region region, IsoPlayer player) {
            presence.add("leave:" + region.id());
        }

        private void clearLifecycle() {
            lifecycle.clear();
        }

        private void clearPresence() {
            presence.clear();
        }
    }
}
