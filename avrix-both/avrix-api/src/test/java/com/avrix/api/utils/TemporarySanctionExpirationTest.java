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
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;
import zombie.network.ServerWorldDatabase;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TemporarySanctionExpirationTest {

    private static final String PLUGINS_ROOT = "avrix.plugins.root";
    private static final String USERNAME = "survivor";
    private static final String IP = "203.0.113.10";
    private static final String STEAM_ID = "76561198000000001";
    private static final String PRIVATE_REASON = "private moderation note";
    private static final Key USER = new Key(Kind.USER, USERNAME);
    private static final Key MUTE = new Key(Kind.MUTE, USERNAME);
    private static final Entry EXPIRED = new Entry(Instant.EPOCH, PRIVATE_REASON);

    @TempDir
    Path directory;

    private String previousRoot;
    private String previousName;
    private String previousWorld;
    private boolean previousServer;
    private UdpEngine previousEngine;
    private Path stateFile;
    private final ExpirationListener listener = new ExpirationListener();

    @BeforeEach
    void setUp() {
        TemporaryModerationUtils.shutdown();
        previousRoot = System.getProperty(PLUGINS_ROOT);
        previousName = GameServer.serverName;
        previousWorld = Core.gameSaveWorld();
        previousServer = GameServer.server;
        previousEngine = GameServer.udpEngine;
        System.setProperty(PLUGINS_ROOT, directory.resolve("plugins").toString());
        GameServer.serverName = "expiration-test";
        Core.gameSaveWorld("expiration-world");
        GameServer.server = true;
        GameServer.udpEngine = null;
        stateFile = TemporaryModerationUtils.stateFile();
        EventManager.register(this, listener);
    }

    @AfterEach
    void tearDown() {
        EventManager.unregisterAll(this);
        TemporaryModerationUtils.shutdown();
        GameServer.serverName = previousName;
        Core.gameSaveWorld(previousWorld);
        GameServer.server = previousServer;
        GameServer.udpEngine = previousEngine;
        if (previousRoot == null) {
            System.clearProperty(PLUGINS_ROOT);
        } else {
            System.setProperty(PLUGINS_ROOT, previousRoot);
        }
    }

    @Test
    void startupPublishesEachPersistedExpirationOnTheTickWithoutHoldingTheModerationMonitor() throws IOException {
        Key activeKey = new Key(Kind.USER, "active");
        Entry active = new Entry(Instant.now().plus(Duration.ofHours(1)), "");
        TemporarySanctionStore.write(stateFile, Map.of(
                USER, EXPIRED, MUTE, EXPIRED, new Key(Kind.IP, IP), EXPIRED,
                new Key(Kind.STEAM, STEAM_ID), EXPIRED, activeKey, active));
        TemporaryModerationUtils.startServer();
        assertThat(listener.observed).isEmpty();

        Instant before = Instant.now();
        SchedulerRuntime.gameTick();
        Instant after = Instant.now();

        List<TemporarySanctionExpired> events = listener.observed.stream().map(Observation::event).toList();
        assertThat(events).extracting(TemporarySanctionExpired::kind).containsExactlyInAnyOrder(
                TemporarySanctionExpired.Kind.USERNAME_BAN, TemporarySanctionExpired.Kind.IP_BAN,
                TemporarySanctionExpired.Kind.STEAM_ID_BAN, TemporarySanctionExpired.Kind.CHAT_MUTE);
        assertThat(events).extracting(TemporarySanctionExpired::expiresAt).containsOnly(EXPIRED.expiresAt());
        assertThat(events).extracting(TemporarySanctionExpired::processedAt)
                .allSatisfy(processed -> assertThat(processed).isBetween(before, after));
        assertThat(events).filteredOn(event -> event.kind() == TemporarySanctionExpired.Kind.IP_BAN)
                .singleElement().satisfies(event -> assertThat(event.targetId()).matches("ip:[0-9a-f]{64}"));
        assertThat(events).filteredOn(event -> event.kind() != TemporarySanctionExpired.Kind.IP_BAN)
                .extracting(TemporarySanctionExpired::targetId).containsExactlyInAnyOrder(USERNAME, USERNAME, STEAM_ID);
        assertThat(events.toString()).doesNotContain(IP, PRIVATE_REASON);
        assertThat(listener.observed).allSatisfy(observation -> {
            assertThat(observation.thread()).isSameAs(Thread.currentThread());
            assertThat(observation.monitorHeld()).isFalse();
            assertThat(observation.remaining()).containsExactlyEntriesOf(Map.of(activeKey, active));
        });
        SchedulerRuntime.gameTick();
        assertThat(listener.observed).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eitherLoginHookRetriesFailedCleanupWithoutPublishingTwice(boolean slotLogin) throws IOException {
        TemporarySanctionStore.write(stateFile, Map.of(USER, EXPIRED, MUTE, EXPIRED));
        TemporaryModerationUtils.startServer();
        Path backup = directory.resolve("committed.properties");
        Files.move(stateFile, backup);
        Files.createDirectory(stateFile);

        SchedulerRuntime.gameTick();
        assertThat(listener.observed).isEmpty();
        assertThat(TemporarySanctionStore.read(backup)).containsOnlyKeys(USER, MUTE);
        Files.delete(stateFile);
        Files.move(backup, stateFile);

        UdpConnection connection = mock(UdpConnection.class);
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(USERNAME);
        connection.players = new IsoPlayer[]{player, null, null, null};
        if (slotLogin) {
            TemporaryModerationUtils.onSlotsChanged(connection);
            TemporaryModerationUtils.onSlotsChanged(connection);
        } else {
            assertThat(TemporaryModerationUtils.admissionRejection(connection, USERNAME)).isEmpty();
            assertThat(TemporaryModerationUtils.admissionRejection(connection, USERNAME)).isEmpty();
        }
        assertThat(listener.observed).isEmpty();

        SchedulerRuntime.gameTick();

        assertThat(listener.observed).extracting(observation -> observation.event().kind())
                .containsExactlyInAnyOrder(TemporarySanctionExpired.Kind.USERNAME_BAN,
                        TemporarySanctionExpired.Kind.CHAT_MUTE);
        assertThat(TemporarySanctionStore.read(stateFile)).isEmpty();
        TemporaryModerationUtils.admissionRejection(connection, USERNAME);
        TemporaryModerationUtils.onSlotsChanged(connection);
        SchedulerRuntime.gameTick();
        assertThat(listener.observed).hasSize(2);
    }

    @Test
    void manualRemovalAndRenewalBeforeCleanupDoNotPublishExpiration() throws Exception {
        Key renewed = new Key(Kind.USER, "renewed");
        TemporarySanctionStore.write(stateFile, Map.of(USER, EXPIRED, MUTE, EXPIRED, renewed, EXPIRED));
        TemporaryModerationUtils.startServer();

        assertThat(TemporaryModerationUtils.unbanPlayer(USERNAME).success()).isTrue();
        assertThat(TemporaryModerationUtils.unmutePlayer(USERNAME)).isTrue();
        ServerWorldDatabase previousDatabase = ServerWorldDatabase.instance;
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE whitelist (id INTEGER, username TEXT, world TEXT, role INTEGER)");
            ServerWorldDatabase isolatedDatabase = new ServerWorldDatabase();
            Field field = ServerWorldDatabase.class.getDeclaredField("conn");
            field.setAccessible(true);
            field.set(isolatedDatabase, connection);
            ServerWorldDatabase.instance = isolatedDatabase;
            assertThat(TemporaryModerationUtils.banPlayer("Renewed", "", Duration.ofHours(1)).success()).isTrue();
            SchedulerRuntime.gameTick();
        } finally {
            ServerWorldDatabase.instance = previousDatabase;
        }

        assertThat(listener.observed).isEmpty();
        assertThat(TemporarySanctionStore.read(stateFile)).containsOnlyKeys(renewed);
    }

    @Test
    void legacyUnscopedRecordsDoNotTriggerExpirationInTheCurrentWorld() throws IOException {
        Path legacy = stateFile.resolveSibling("temporary-moderation.properties");
        Files.createDirectories(legacy.getParent());
        String oldState = "ban.0.target=Survivor\nban.0.expires=1970-01-01T00:00:00Z\n";
        Files.writeString(legacy, oldState);

        TemporaryModerationUtils.startServer();
        SchedulerRuntime.gameTick();

        assertThat(listener.observed).isEmpty();
        assertThat(Files.readString(legacy)).isEqualTo(oldState);
        assertThat(stateFile).doesNotExist();
    }

    @Test
    void expirationWithoutSubscribersIsStillPersistedAndIsNotReplayed() throws IOException {
        EventManager.unregisterAll(this);
        TemporarySanctionStore.write(stateFile, Map.of(USER, EXPIRED));
        TemporaryModerationUtils.startServer();
        SchedulerRuntime.gameTick();
        assertThat(TemporarySanctionStore.read(stateFile)).isEmpty();

        TemporaryModerationUtils.shutdown();
        EventManager.register(this, listener);
        TemporaryModerationUtils.startServer();
        SchedulerRuntime.gameTick();

        assertThat(listener.observed).isEmpty();
    }

    private final class ExpirationListener {
        private final List<Observation> observed = new ArrayList<>();

        @SubscribeEvent(AvrixEvents.TEMPORARY_SANCTION_EXPIRED)
        private void onExpiration(TemporarySanctionExpired event) throws IOException {
            observed.add(new Observation(event, Thread.currentThread(), Thread.holdsLock(TemporaryModerationUtils.class),
                    TemporarySanctionStore.read(stateFile)));
        }
    }

    private record Observation(
            TemporarySanctionExpired event,
            Thread thread,
            boolean monitorHeld,
            Map<Key, Entry> remaining
    ) {
    }
}
