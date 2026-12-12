package com.avrix.api.utils;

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
import zombie.core.Core;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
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

    @BeforeEach
    void setUp() {
        TemporaryModerationUtils.shutdown();
        previousRoot = System.getProperty(PLUGINS_ROOT);
        previousWorld = Core.gameSaveWorld;
        previousServer = GameServer.server;
        previousEngine = GameServer.udpEngine;
        System.setProperty(PLUGINS_ROOT, directory.resolve("plugins").toString());
        Core.gameSaveWorld = "mute-regression";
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
        Core.gameSaveWorld = previousWorld;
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

    private void capturePackets() {
        AtomicReference<ByteBuffer> inProgress = new AtomicReference<>();
        when(connection.startPacket()).thenAnswer(invocation -> {
            ByteBuffer bytes = ByteBuffer.allocate(256);
            inProgress.set(bytes);
            return new ByteBufferWriter(bytes);
        });
        doAnswer(invocation -> {
            ByteBuffer bytes = inProgress.get();
            int muteOffset = bytes.position() - (1 + 3 * Float.BYTES + 2);
            wire.add(new WireMute(bytes.getShort(3), bytes.get(muteOffset) != 0));
            return null;
        }).when(connection).endPacket(anyInt(), anyInt(), anyByte());
    }

    private static IsoPlayer player(String username, short onlineId) {
        IsoPlayer player = mock(IsoPlayer.class);
        AtomicBoolean permanent = new AtomicBoolean();
        when(player.getUsername()).thenReturn(username);
        when(player.isAllChatMuted()).thenAnswer(invocation -> permanent.get());
        doAnswer(invocation -> {
            permanent.set(invocation.getArgument(0));
            return null;
        }).when(player).setAllChatMuted(anyBoolean());
        when(player.createPlayerStats(any(ByteBufferWriter.class), anyString())).thenAnswer(invocation -> {
            ByteBufferWriter stats = invocation.getArgument(0);
            stats.putShort(onlineId);
            stats.putUTF(invocation.getArgument(1));
            stats.putUTF(username);
            stats.putUTF("Prénom");
            stats.putUTF("Surname");
            stats.putUTF("base:unemployed");
            stats.putBoolean(true);
            stats.putUTF("[tag]");
            stats.putBoolean(permanent.get());
            stats.putFloat(0.1f);
            stats.putFloat(0.2f);
            stats.putFloat(0.3f);
            stats.putBoolean(false);
            stats.putBoolean(false);
            return stats;
        });
        return player;
    }

    private record WireMute(short playerId, boolean muted) {
    }
}
