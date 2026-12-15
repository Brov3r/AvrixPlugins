package com.avrix.api.utils;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.SchedulerRuntime;
import com.avrix.api.utils.TemporarySanctionStore.Entry;
import com.avrix.api.utils.TemporarySanctionStore.Key;
import com.avrix.api.utils.TemporarySanctionStore.Kind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import zombie.characters.IsoPlayer;
import zombie.characters.SurvivorDesc;
import zombie.core.Core;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.core.textures.ColorInfo;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.scripting.objects.CharacterProfession;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ModerationMuteLifecycleTest {

    private static final String PLUGINS_ROOT = "avrix.plugins.root";
    private static final long GUID = 67L;
    private static final Key ALICE_MUTE = new Key(Kind.MUTE, "alice");

    @TempDir
    Path directory;

    private String previousRoot;
    private String previousWorld;
    private boolean previousServer;
    private UdpEngine previousEngine;
    private IsoPlayer alice;
    private IsoPlayer bob;
    private UdpConnection connection;
    private final AtomicBoolean connectionMuted = new AtomicBoolean();
    private final List<WireMute> wire = new ArrayList<>();
    private final List<Byte> wireFlags = new ArrayList<>();
    private final ModerationListener listener = new ModerationListener();

    @BeforeEach
    void setUp() {
        TemporaryModerationUtils.shutdown();
        previousRoot = System.getProperty(PLUGINS_ROOT);
        previousWorld = Core.gameSaveWorld();
        previousServer = GameServer.server;
        previousEngine = GameServer.udpEngine;
        System.setProperty(PLUGINS_ROOT, directory.resolve("plugins").toString());
        Core.gameSaveWorld("mute-regression");
        GameServer.server = true;

        alice = player("Alice", (short) 1);
        bob = player("Bob", (short) 2);
        connection = mock(UdpConnection.class);
        connection.players = new IsoPlayer[]{alice, bob, null, null};
        UdpEngine engine = mock(UdpEngine.class);
        when(engine.getActiveConnection(GUID)).thenReturn(connection);
        GameServer.udpEngine = engine;
        GameServer.PlayerToAddressMap.put(alice, GUID);
        GameServer.PlayerToAddressMap.put(bob, GUID);
        when(connection.isAllChatMuted()).thenAnswer(invocation -> connectionMuted.get());
        doAnswer(invocation -> {
            connectionMuted.set(invocation.getArgument(0));
            return null;
        }).when(connection).setAllChatMuted(anyBoolean());
        capturePackets();
    }

    @AfterEach
    void tearDown() {
        TemporaryModerationUtils.shutdown();
        GameServer.PlayerToAddressMap.remove(alice);
        GameServer.PlayerToAddressMap.remove(bob);
        GameServer.udpEngine = previousEngine;
        GameServer.server = previousServer;
        Core.gameSaveWorld(previousWorld);
        if (previousRoot == null) {
            System.clearProperty(PLUGINS_ROOT);
        } else {
            System.setProperty(PLUGINS_ROOT, previousRoot);
        }
    }

    @Test
    void leavingPermanentlyMutedSlotReleasesItsUnmutedPeerAndUpdatesTheClient() {
        TemporaryModerationUtils.startServer();
        assertThat(ModerationActionUtils.mutePlayer(alice)).isTrue();
        assertThat(alice.isAllChatMuted()).isTrue();
        assertThat(bob.isAllChatMuted()).isFalse();
        assertThat(ModerationActionUtils.isMuted(bob)).isTrue();
        assertThat(wire).containsExactly(new WireMute((short) 1, true));

        wire.clear();
        GameServer.PlayerToAddressMap.remove(alice);
        connection.players[0] = null;
        TemporaryModerationUtils.onSlotsChanged(connection);

        assertThat(ModerationActionUtils.isMuted(bob)).isFalse();
        assertThat(alice.isAllChatMuted()).isTrue();
        assertThat(wire).containsExactly(new WireMute((short) 2, false));
    }

    @Test
    void shutdownRestoresTheTemporaryClientSlotWithoutClearingAnotherSlotsPermanentMute() {
        TemporaryModerationUtils.startServer();
        assertThat(TemporaryModerationUtils.mutePlayer(alice, Duration.ofHours(1))).isTrue();
        assertThat(alice.isAllChatMuted()).isFalse();
        assertThat(wire).containsExactly(new WireMute((short) 1, true));
        assertThat(ModerationActionUtils.mutePlayer(bob)).isTrue();
        wire.clear();

        TemporaryModerationUtils.shutdown();

        assertThat(connectionMuted).isTrue();
        assertThat(alice.isAllChatMuted()).isFalse();
        assertThat(bob.isAllChatMuted()).isTrue();
        assertThat(wire).containsExactly(new WireMute((short) 1, false), new WireMute((short) 2, true));
    }

    @Test
    void removalOfAvrixMutePreservesAnExistingConnectionOnlyMute() {
        connectionMuted.set(true);
        TemporaryModerationUtils.startServer();
        assertThat(ModerationActionUtils.mutePlayer(alice)).isTrue();
        connection.players[0] = null;
        GameServer.PlayerToAddressMap.remove(alice);
        TemporaryModerationUtils.onSlotsChanged(connection);
        TemporaryModerationUtils.shutdown();

        assertThat(connectionMuted).isTrue();
        assertThat(bob.isAllChatMuted()).isFalse();
    }

    @Test
    void reconnectReappliesTheTemporaryMuteAndExpirationReleasesTheConnection() {
        TemporaryModerationUtils.startServer();
        assertThat(TemporaryModerationUtils.mutePlayer(alice, Duration.ofHours(1))).isTrue();
        connection.players[0] = null;
        GameServer.PlayerToAddressMap.remove(alice);
        TemporaryModerationUtils.onSlotsChanged(connection);
        assertThat(connectionMuted).isFalse();
        assertThat(TemporaryModerationUtils.isTemporarilyMuted("Alice")).isTrue();

        wire.clear();
        connection.players[0] = alice;
        GameServer.PlayerToAddressMap.put(alice, GUID);
        TemporaryModerationUtils.onSlotsChanged(connection);
        assertThat(ModerationActionUtils.isMuted(bob)).isTrue();
        assertThat(wire).containsExactly(new WireMute((short) 1, true));

        TemporaryModerationUtils.processExpired(Instant.now().plus(Duration.ofHours(2)));

        assertThat(ModerationActionUtils.isMuted(bob)).isFalse();
        assertThat(alice.isAllChatMuted()).isFalse();
        assertThat(wire).containsExactly(new WireMute((short) 1, true), new WireMute((short) 1, false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRenewalThatExpiresDuringStorageLeavesThePriorMuteIntact(boolean duringReplacement) throws IOException {
        Instant now = Instant.now();
        Entry previous = new Entry(now.plus(Duration.ofHours(1)), "");
        Path stateFile = TemporaryModerationUtils.stateFile();
        TemporarySanctionStore.write(stateFile, Map.of(ALICE_MUTE, previous));
        TemporaryModerationUtils.startServer();
        TemporaryModerationUtils.onSlotsChanged(connection);
        wire.clear();
        Instant deadline = now.plusSeconds(1);
        ArrayDeque<Instant> clock = new ArrayDeque<>();
        clock.add(now);
        if (duringReplacement) {
            clock.add(now);
        }
        clock.add(deadline);

        assertThat(TemporaryModerationUtils.mutePlayer(alice, Duration.ofSeconds(1), clock::removeFirst)).isFalse();

        assertThat(TemporarySanctionStore.read(stateFile)).containsExactlyEntriesOf(Map.of(ALICE_MUTE, previous));
        assertThat(TemporaryModerationUtils.getMuteExpiration("Alice")).contains(previous.expiresAt());
        assertThat(connectionMuted).isTrue();
        assertThat(wire).isEmpty();
    }

    @Test
    void muteSyncOverridesOnlyTheMuteFlagInSerializedPlayerStats() {
        when(alice.isShowTag()).thenReturn(true);
        when(alice.isFactionPvp()).thenReturn(true);

        assertThat(ModerationActionUtils.syncPlayerStats(alice, connection, true)).isTrue();
        assertThat(wire).containsExactly(new WireMute((short) 1, true));
        assertThat(wireFlags).containsExactly((byte) (1 | 2 | 4));

        wire.clear();
        wireFlags.clear();
        assertThat(ModerationActionUtils.syncPlayerStats(alice, connection, false)).isTrue();
        assertThat(wire).containsExactly(new WireMute((short) 1, false));
        assertThat(wireFlags).containsExactly((byte) (2 | 4));
    }

    @Test
    void clientQueryAggregatesPerPlayerMuteFlagsAcrossLocalPlayers() {
        IsoPlayer first = mock(IsoPlayer.class);
        IsoPlayer second = mock(IsoPlayer.class);
        when(first.isLocalPlayer()).thenReturn(true);
        when(second.isLocalPlayer()).thenReturn(true);
        when(first.isAllChatMuted()).thenReturn(false);
        when(second.isAllChatMuted()).thenReturn(true);

        IsoPlayer[] previousPlayers = IsoPlayer.players.clone();
        int previousCount = IsoPlayer.numPlayers;
        boolean previousClient = GameClient.client;
        UdpConnection previousConnection = GameClient.connection;
        try {
            IsoPlayer.players[0] = first;
            IsoPlayer.players[1] = second;
            IsoPlayer.players[2] = null;
            IsoPlayer.players[3] = null;
            IsoPlayer.numPlayers = 2;
            GameServer.server = false;
            GameClient.client = true;
            GameClient.connection = connection;

            assertThat(ModerationActionUtils.isMuted(first)).isTrue();
            assertThat(ModerationActionUtils.isMuted(second)).isTrue();

            when(second.isAllChatMuted()).thenReturn(false);
            assertThat(ModerationActionUtils.isMuted(first)).isFalse();
        } finally {
            GameServer.server = true;
            GameClient.client = previousClient;
            GameClient.connection = previousConnection;
            System.arraycopy(previousPlayers, 0, IsoPlayer.players, 0, IsoPlayer.players.length);
            IsoPlayer.numPlayers = previousCount;
        }
    }

    @Test
    void muteAndUnmuteTransitionsPublishOneDeferredEventPerStateChangeWithoutLocks() {
        TemporaryModerationUtils.startServer();
        try {
            EventManager.register(this, listener);
            assertThat(ModerationActionUtils.mutePlayer(alice)).isTrue();
            assertThat(alice.isAllChatMuted()).isTrue();
            assertThat(ModerationActionUtils.mutePlayer(alice)).isTrue();
            assertThat(TemporaryModerationUtils.mutePlayer(bob, Duration.ofHours(1))).isTrue();
            Optional<Instant> bobDeadline = TemporaryModerationUtils.getMuteExpiration("Bob");
            assertThat(bobDeadline).isPresent();
            assertThat(ModerationActionUtils.unmutePlayer(alice)).isTrue();
            assertThat(alice.isAllChatMuted()).isFalse();
            assertThat(connectionMuted).isTrue();
            assertThat(TemporaryModerationUtils.unmutePlayer(bob)).isTrue();
            assertThat(TemporaryModerationUtils.unmutePlayer(bob)).isFalse();
            assertThat(connectionMuted).isFalse();
            assertThat(listener.observed).isEmpty();

            SchedulerRuntime.gameTick();

            assertThat(listener.observed)
                    .extracting(observation -> observation.muted(),
                            observation -> observation.event().target(),
                            observation -> observation.event().targetId(),
                            observation -> observation.event().expiresAt())
                    .containsExactly(
                            tuple(true, ModerationEvent.Target.USERNAME, "alice", Optional.empty()),
                            tuple(true, ModerationEvent.Target.USERNAME, "bob", bobDeadline),
                            tuple(false, ModerationEvent.Target.USERNAME, "alice", Optional.empty()),
                            tuple(false, ModerationEvent.Target.USERNAME, "bob", bobDeadline));
            assertThat(listener.observed).allSatisfy(observation -> {
                assertThat(observation.thread()).isSameAs(Thread.currentThread());
                assertThat(observation.moderationMonitorHeld()).isFalse();
                assertThat(observation.actionMonitorHeld()).isFalse();
            });
            SchedulerRuntime.gameTick();
            assertThat(listener.observed).hasSize(4);
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    private void capturePackets() {
        AtomicReference<ByteBuffer> inProgress = new AtomicReference<>();
        when(connection.startPacket()).thenAnswer(invocation -> {
            ByteBuffer bytes = ByteBuffer.allocate(256);
            inProgress.set(bytes);
            return new ByteBufferWriter(bytes);
        });
        doAnswer(invocation -> {
            ByteBuffer bytes = inProgress.get();
            ByteBufferReader reader = new ByteBufferReader(
                    bytes.duplicate().limit(bytes.position()).position(3));
            short playerId = reader.getShort();
            for (int field = 0; field < 5; field++) {
                reader.getUTF();
            }
            byte flags = reader.getByte();
            reader.getInt();
            wire.add(new WireMute(playerId, (flags & 1) != 0));
            wireFlags.add(flags);
            return null;
        }).when(connection).endPacket(anyInt(), anyInt(), anyByte());
    }

    private static IsoPlayer player(String username, short onlineId) {
        IsoPlayer player = mock(IsoPlayer.class);
        AtomicBoolean permanent = new AtomicBoolean();
        SurvivorDesc descriptor = mock(SurvivorDesc.class);
        CharacterProfession profession = mock(CharacterProfession.class);
        when(profession.toString()).thenReturn("base:unemployed");
        when(descriptor.getForename()).thenReturn("Prénom");
        when(descriptor.getSurname()).thenReturn("Surname");
        when(descriptor.getCharacterProfession()).thenReturn(profession);
        when(player.getUsername()).thenReturn(username);
        when(player.getOnlineID()).thenReturn(onlineId);
        when(player.getDisplayName()).thenReturn(username);
        when(player.getDescriptor()).thenReturn(descriptor);
        when(player.getTagPrefix()).thenReturn("[tag]");
        when(player.getTagColor()).thenReturn(new ColorInfo());
        when(player.isShowTag()).thenReturn(true);
        when(player.isFactionPvp()).thenReturn(false);
        when(player.isAllChatMuted()).thenAnswer(invocation -> permanent.get());
        doAnswer(invocation -> {
            permanent.set(invocation.getArgument(0));
            return null;
        }).when(player).setAllChatMuted(anyBoolean());
        return player;
    }

    private final class ModerationListener {
        private final List<Observation> observed = new ArrayList<>();

        @SubscribeEvent(AvrixEvents.PLAYER_MUTED)
        private void onPlayerMuted(ModerationEvent event) {
            observed.add(observe(true, event));
        }

        @SubscribeEvent(AvrixEvents.PLAYER_UNMUTED)
        private void onPlayerUnmuted(ModerationEvent event) {
            observed.add(observe(false, event));
        }

        private Observation observe(boolean muted, ModerationEvent event) {
            return new Observation(muted, event, Thread.currentThread(),
                    Thread.holdsLock(TemporaryModerationUtils.class),
                    Thread.holdsLock(ModerationActionUtils.class));
        }
    }

    private record Observation(
            boolean muted,
            ModerationEvent event,
            Thread thread,
            boolean moderationMonitorHeld,
            boolean actionMonitorHeld
    ) {
    }

    private record WireMute(short playerId, boolean muted) {
    }
}
