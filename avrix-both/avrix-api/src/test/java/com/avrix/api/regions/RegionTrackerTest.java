package com.avrix.api.regions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies lifecycle publication and player membership tracking of {@link RegionTracker}.
 */
@DisplayName("RegionTracker")
class RegionTrackerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegionTrackerTest.class);
    private static final String WORLD = "region-tracker-world";
    private static final String OTHER_WORLD = "region-tracker-other-world";
    private static final float CELL = 100f;
    private static final float HALF = 10f;
    private static final int COLUMNS = 100;
    private static final int PLAYER_COUNT = 500;
    private static final int REGION_COUNT = 10_000;
    private static final int TARGET_OFFSET = 1;

    private PluginData owner;
    private Recorder recorder;

    @BeforeEach
    void setUp() {
        owner = mock(PluginData.class);
        recorder = new Recorder();
        EventManager.register(recorder);
    }

    @AfterEach
    void tearDown() {
        EventManager.unregister(recorder);
        Regions.closeAll(owner);
        RegionTracker.close(owner);
    }

    @Test
    @DisplayName("publishes created, changed and removed lifecycle events on separate ticks")
    void publishesLifecycleEvents() {
        Region created = region("town", 0, 1);
        RegionTracker.changed(owner, null, created);
        RegionTracker.tick();
        assertThat(recorder.lifecycle).containsExactly("created:town");

        recorder.clearLifecycle();
        Region updated = new Region(WORLD, "town", created.shape(), 9, Map.of("label", "market"));
        RegionTracker.changed(owner, created, updated);
        RegionTracker.tick();
        assertThat(recorder.lifecycle).containsExactly("changed:town");

        recorder.clearLifecycle();
        RegionTracker.changed(owner, updated, null);
        RegionTracker.tick();
        assertThat(recorder.lifecycle).containsExactly("removed:town");
    }

    @Test
    @DisplayName("publishes the removal queued by a created listener on the next tick")
    void publishesRemovalQueuedByCreatedListener() {
        Regions.register(owner, region("town", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        recorder.onCreated = () -> Regions.unregister(owner, WORLD, "town");
        RegionTracker.tick();
        assertThat(recorder.lifecycle).containsExactly("created:town");

        recorder.onCreated = null;
        recorder.clearLifecycle();
        RegionTracker.sample(WORLD, List.of(player));
        RegionTracker.tick();

        assertThat(recorder.lifecycle).containsExactly("removed:town");
    }

    @Test
    @DisplayName("drops queued lifecycle events on unload without publishing them")
    void dropsQueuedEventsOnUnload() {
        RegionTracker.changed(owner, null, region("town", 0, 1));

        RegionTracker.close(owner);
        RegionTracker.tick();

        assertThat(recorder.lifecycle).isEmpty();
    }

    @Test
    @DisplayName("publishes enter once and leave after the player leaves the region")
    void tracksPlayerTransitions() {
        Regions.register(owner, region("town", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);

        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("enter:town");

        RegionTracker.sample(WORLD, List.of(player));
        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("enter:town");

        moveTo(player, centerOf(TARGET_OFFSET), centerOfY(TARGET_OFFSET), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("enter:town", "leave:town");
    }

    @Test
    @DisplayName("publishes leave before enter when the world changes")
    void publishesLeaveBeforeEnterOnWorldChange() {
        Regions.register(owner, region(WORLD, "home", 0, 1));
        Regions.register(owner, region(OTHER_WORLD, "away", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);

        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        RegionTracker.sample(OTHER_WORLD, List.of(player));

        assertThat(recorder.presence).containsExactly("leave:home", "enter:away");
    }

    @Test
    @DisplayName("publishes leave when a tracked player disconnects")
    void publishesLeaveOnDisconnect() {
        Regions.register(owner, region("town", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);

        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        RegionTracker.sample(WORLD, List.of());

        assertThat(recorder.presence).containsExactly("leave:town");
    }

    @Test
    @DisplayName("keeps membership when the same region identifier is registered again")
    void keepsMembershipWhenDefinitionChanges() {
        Region before = region("town", 0, 1);
        Regions.register(owner, before);
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        Region after = new Region(WORLD, "town", before.shape(), 9, Map.of("label", "market"));
        Regions.register(owner, after);
        RegionTracker.sample(WORLD, List.of(player));

        assertThat(recorder.presence).isEmpty();
    }

    @Test
    @DisplayName("applies a region registered by an enter listener on the next sample")
    void appliesReentrantRegistration() {
        Regions.register(owner, region("core", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        recorder.onEnter = () -> Regions.register(owner, wideRegion("outer", 0, 2));

        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("enter:core");

        recorder.onEnter = null;
        recorder.clearPresence();
        RegionTracker.sample(WORLD, List.of(player));

        assertThat(recorder.presence).containsExactly("enter:outer");
    }

    @Test
    @DisplayName("publishes leave for a stationary player when their region is unregistered")
    void publishesLeaveWhenRegionIsRemoved() {
        Regions.register(owner, region("town", 0, 1));
        Regions.register(owner, region("field", 1, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        Regions.unregister(owner, WORLD, "town");
        RegionTracker.sample(WORLD, List.of(player));
        RegionTracker.sample(WORLD, List.of(player));

        assertThat(recorder.presence).containsExactly("leave:town");
    }

    @Test
    @DisplayName("publishes leave when the last region is unregistered and enter after re-registration")
    void publishesLeaveWhenLastRegionIsRemoved() {
        Regions.register(owner, region("town", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        Regions.unregister(owner, WORLD, "town");
        RegionTracker.sample(WORLD, List.of(player));
        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("leave:town");

        recorder.clearPresence();
        Regions.register(owner, region("town", 0, 1));
        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("enter:town");
    }

    @Test
    @DisplayName("forgets presence when the owner is closed without publishing late leaves")
    void forgetsPresenceWhenOwnerIsClosed() {
        Regions.register(owner, region("town", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        recorder.clearPresence();

        Regions.closeAll(owner);
        RegionTracker.tick();
        RegionTracker.sample(WORLD, List.of(player));

        assertThat(recorder.presence).isEmpty();
    }

    @Test
    @DisplayName("drops presence while no enter or leave listener is registered")
    void dropsPresenceWithoutPresenceListeners() {
        Regions.register(owner, region("town", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        RegionTracker.sample(WORLD, List.of(player));
        assertThat(recorder.presence).containsExactly("enter:town");

        EventManager.unregister(recorder);
        try {
            RegionTracker.tick();
        } finally {
            EventManager.register(recorder);
        }
        recorder.clearPresence();

        RegionTracker.sample(WORLD, List.of(player));

        assertThat(recorder.presence).containsExactly("enter:town");
    }

    @Test
    @DisplayName("reads each player position once per sample pass")
    void readsPositionsOncePerSample() {
        PluginData other = mock(PluginData.class);
        Regions.register(owner, region("first", 0, 1));
        Regions.register(other, region("second", 0, 1));
        IsoPlayer player = player(centerOf(0), centerOfY(0), 0f);
        try {
            clearInvocations(player);
            RegionTracker.sample(WORLD, List.of(player));

            assertThat(recorder.presence).containsExactlyInAnyOrder("enter:first", "enter:second");
            verify(player, times(1)).getX();
            verify(player, times(1)).getY();
            verify(player, times(1)).getZ();
        } finally {
            Regions.closeAll(other);
        }
    }

    @Test
    @DisplayName("tracks a large registry without re-sampling stationary players")
    void tracksLargeRegistry() {
        for (int index = 0; index < REGION_COUNT; index++) {
            Regions.register(owner, region("region-" + index, index, 0));
        }
        List<IsoPlayer> players = new ArrayList<>(PLAYER_COUNT);
        for (int index = 0; index < PLAYER_COUNT; index++) {
            players.add(player(centerOf(index), centerOfY(index), 0f));
        }

        RegionTracker.sample(WORLD, players);
        assertThat(recorder.presence).hasSize(PLAYER_COUNT);
        assertThat(recorder.presence.getFirst()).isEqualTo("enter:region-0");

        recorder.clearPresence();
        long stationaryStart = System.nanoTime();
        RegionTracker.sample(WORLD, players);
        long stationaryNanos = System.nanoTime() - stationaryStart;
        assertThat(recorder.presence).isEmpty();

        for (int index = 0; index < PLAYER_COUNT; index++) {
            int target = index + TARGET_OFFSET;
            moveTo(players.get(index), centerOf(target), centerOfY(target), 0f);
        }
        recorder.clearPresence();
        long movedStart = System.nanoTime();
        RegionTracker.sample(WORLD, players);
        long movedNanos = System.nanoTime() - movedStart;

        assertThat(recorder.presence).hasSize(PLAYER_COUNT * 2);
        for (int index = 0; index < PLAYER_COUNT; index++) {
            assertThat(recorder.presence.get(index * 2)).isEqualTo("leave:region-" + index);
            assertThat(recorder.presence.get(index * 2 + 1)).isEqualTo("enter:region-" + (index + TARGET_OFFSET));
        }
        LOGGER.info("REGION_SAMPLE players={} regions={} stationaryUs={} movedUs={}",
                PLAYER_COUNT, REGION_COUNT, stationaryNanos / 1_000, movedNanos / 1_000);
    }

    private static Region region(String id, int cell, int priority) {
        return region(WORLD, id, cell, priority);
    }

    private static Region region(String world, String id, int cell, int priority) {
        float x = centerOf(cell);
        float y = centerOfY(cell);
        return new Region(world, id, new Cuboid(x - HALF, y - HALF, -HALF, x + HALF, y + HALF, HALF), priority);
    }

    private static Region wideRegion(String id, int cell, int priority) {
        float x = centerOf(cell);
        float y = centerOfY(cell);
        return new Region(WORLD, id, new Cuboid(x - 40f, y - 40f, -40f, x + 40f, y + 40f, 40f), priority);
    }

    private static float centerOf(int cell) {
        return (cell % COLUMNS) * CELL + CELL / 2f;
    }

    private static float centerOfY(int cell) {
        return (cell / COLUMNS) * CELL + CELL / 2f;
    }

    private static IsoPlayer player(float x, float y, float z) {
        IsoPlayer player = mock(IsoPlayer.class);
        moveTo(player, x, y, z);
        return player;
    }

    private static void moveTo(IsoPlayer player, float x, float y, float z) {
        when(player.getX()).thenReturn(x);
        when(player.getY()).thenReturn(y);
        when(player.getZ()).thenReturn(z);
    }

    /**
     * Collects lifecycle and presence events for the assertions of one test.
     */
    private static final class Recorder {
        private final List<String> lifecycle = new ArrayList<>();
        private final List<String> presence = new ArrayList<>();
        private Runnable onCreated;
        private Runnable onEnter;

        @SubscribeEvent(AvrixEvents.REGION_CREATED)
        void onCreated(PluginData plugin, Region region) {
            lifecycle.add("created:" + region.id());
            if (onCreated != null) {
                onCreated.run();
            }
        }

        @SubscribeEvent(AvrixEvents.REGION_CHANGED)
        void onChanged(PluginData plugin, Region before, Region after) {
            lifecycle.add("changed:" + after.id());
        }

        @SubscribeEvent(AvrixEvents.REGION_REMOVED)
        void onRemoved(PluginData plugin, Region region) {
            lifecycle.add("removed:" + region.id());
        }

        @SubscribeEvent(AvrixEvents.REGION_ENTER)
        void onEnter(PluginData plugin, Region region, IsoPlayer player) {
            presence.add("enter:" + region.id());
            if (onEnter != null) {
                onEnter.run();
            }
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
