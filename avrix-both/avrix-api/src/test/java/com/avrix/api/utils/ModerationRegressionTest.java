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
import org.mockito.MockedStatic;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;
import zombie.network.ServerWorldDatabase;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModerationRegressionTest {

    private static final String PLUGINS_ROOT = "avrix.plugins.root";
    private static final String USERNAME = "Survivor";
    private static final String IP = "203.0.113.10";
    private static final String PRIVATE_REASON = "private moderation note";
    private static final Key USER = new Key(Kind.USER, "survivor");
    private static final Key MUTE = new Key(Kind.MUTE, "survivor");

    @TempDir
    Path directory;

    private String previousPluginsRoot;
    private String previousServerName;
    private String previousWorld;
    private boolean previousServer;
    private UdpEngine previousEngine;
    private ServerWorldDatabase previousDatabase;
    private Connection database;
    private final ModerationListener listener = new ModerationListener();

    @BeforeEach
    void setUp() throws Exception {
        TemporaryModerationUtils.shutdown();
        previousPluginsRoot = System.getProperty(PLUGINS_ROOT);
        previousServerName = GameServer.serverName;
        previousWorld = Core.gameSaveWorld();
        previousServer = GameServer.server;
        previousEngine = GameServer.udpEngine;
        previousDatabase = ServerWorldDatabase.instance;

        System.setProperty(PLUGINS_ROOT, directory.resolve("plugins").toString());
        GameServer.serverName = "moderation-test";
        Core.gameSaveWorld("test-world");
        GameServer.server = true;
        GameServer.udpEngine = null;
        database = DriverManager.getConnection("jdbc:sqlite::memory:");
        ServerWorldDatabase.instance = new ServerWorldDatabase();
        Field connection = ServerWorldDatabase.class.getDeclaredField("conn");
        connection.setAccessible(true);
        connection.set(ServerWorldDatabase.instance, database);
        execute("CREATE TABLE whitelist (id INTEGER PRIMARY KEY, username TEXT, world TEXT,"
                + " role INTEGER, steamid TEXT, ownerid TEXT)");
        execute("CREATE TABLE bannedip (ip TEXT, username TEXT, reason TEXT)");
        execute("CREATE TABLE bannedid (steamid TEXT, reason TEXT)");
    }

    @AfterEach
    void tearDown() throws Exception {
        TemporaryModerationUtils.shutdown();
        Core.gameSaveWorld(previousWorld);
        GameServer.serverName = previousServerName;
        GameServer.server = previousServer;
        GameServer.udpEngine = previousEngine;
        ServerWorldDatabase.instance = previousDatabase;
        if (previousPluginsRoot == null) {
            System.clearProperty(PLUGINS_ROOT);
        } else {
            System.setProperty(PLUGINS_ROOT, previousPluginsRoot);
        }
        if (database != null) {
            database.close();
        }
    }

    @Test
    void loadsBansBeforeAdmissionAndExpiresThemOnAnEmptyServerTick() throws Exception {
        Path state = TemporaryModerationUtils.stateFile();
        Key expired = new Key(Kind.USER, "expired");
        Entry active = new Entry(Instant.now().plus(Duration.ofHours(1)), "Active ban");
        TemporarySanctionStore.write(state, Map.of(
                USER, active, expired, new Entry(Instant.EPOCH, "Past ban")));
        TemporaryModerationUtils.startServer();

        UdpConnection connection = mock(UdpConnection.class);
        assertThat(TemporaryModerationUtils.admissionRejection(connection, USERNAME)).contains("Active ban");
        assertThat(TemporaryModerationUtils.admissionRejection(connection, "Expired")).isEmpty();
        SchedulerRuntime.gameTick();
        assertThat(TemporarySanctionStore.read(state)).containsExactlyEntriesOf(Map.of(USER, active));
    }

    @Test
    void stoppedTaskDoesNotRewritePersistedState() throws Exception {
        Path state = TemporaryModerationUtils.stateFile();
        Entry expired = new Entry(Instant.EPOCH, "Past ban");
        TemporarySanctionStore.write(state, Map.of(USER, expired));
        TemporaryModerationUtils.startServer();

        TemporaryModerationUtils.shutdown();
        SchedulerRuntime.gameTick();

        assertThat(TemporarySanctionStore.read(state)).containsExactlyEntriesOf(Map.of(USER, expired));
    }

    @Test
    void appliesOnlyTheRenewedDeadlineAndKeepsIndependentVanillaSanctions() throws Exception {
        TemporaryModerationUtils.startServer();
        assertThat(TemporaryModerationUtils.banPlayer(USERNAME, "Initial", Duration.ofMinutes(1)).success()).isTrue();
        TemporaryModerationUtils.enqueueExpired(Instant.now().plus(Duration.ofHours(1)));
        assertThat(TemporaryModerationUtils.banPlayer(USERNAME, "Renewed", Duration.ofHours(2)).success()).isTrue();
        execute("INSERT INTO whitelist (username, world, role) VALUES ('Survivor', 'test-world', 42)");
        execute("INSERT INTO bannedid VALUES ('76561198000000001', 'Independent ban')");
        execute("INSERT INTO bannedip VALUES ('203.0.113.10', 'Survivor', 'Independent ban')");

        TemporaryModerationUtils.processPendingTasks();
        UdpConnection connection = mock(UdpConnection.class);
        assertThat(TemporaryModerationUtils.admissionRejection(connection, USERNAME)).contains("Renewed");
        TemporaryModerationUtils.processExpired(Instant.now().plus(Duration.ofHours(3)));

        assertThat(TemporaryModerationUtils.admissionRejection(connection, USERNAME)).isEmpty();
        assertThat(selectInt("SELECT role FROM whitelist WHERE username = 'Survivor'")).isEqualTo(42);
        assertThat(selectInt("SELECT count(*) FROM bannedid")).isEqualTo(1);
        assertThat(selectInt("SELECT count(*) FROM bannedip")).isEqualTo(1);
    }

    @Test
    void rejectsNewSanctionWhenTheFileCannotBeReplaced() throws Exception {
        TemporaryModerationUtils.startServer();
        Path state = TemporaryModerationUtils.stateFile();
        Files.createDirectories(state);

        assertThat(TemporaryModerationUtils.banPlayer(USERNAME, "", Duration.ofHours(1)).success()).isFalse();

        assertThat(TemporaryModerationUtils.admissionRejection(mock(UdpConnection.class), USERNAME)).isEmpty();
        assertThat(Files.isDirectory(state)).isTrue();
        assertThat(selectInt("SELECT count(*) FROM whitelist")).isZero();
    }

    @Test
    void doesNotReplaceAnUnreadableStateFileWithEmptyState() throws Exception {
        Path state = TemporaryModerationUtils.stateFile();
        Files.createDirectories(state.getParent());
        String damaged = "version=1\ncount=1\n0.kind=USER\n0.target=survivor\n";
        Files.writeString(state, damaged);

        TemporaryModerationUtils.startServer();
        SchedulerRuntime.gameTick();

        assertThat(TemporaryModerationUtils.banPlayer(USERNAME, "", Duration.ofHours(1)).success()).isFalse();
        assertThat(Files.readString(state)).isEqualTo(damaged);
    }

    @Test
    void leavesLegacyEntriesUntouchedEvenWhenTheyHaveExpired() throws Exception {
        Path legacy = directory.resolve("plugins").resolve("avrix-api").resolve("temporary-moderation.properties");
        Files.createDirectories(legacy.getParent());
        String oldState = "ban.0.target=Survivor\nban.0.expires=1970-01-01T00:00:00Z\n";
        Files.writeString(legacy, oldState);
        execute("INSERT INTO whitelist (username, world, role) VALUES ('Survivor', 'test-world', 42)");

        TemporaryModerationUtils.startServer();
        SchedulerRuntime.gameTick();

        assertThat(TemporaryModerationUtils.unbanPlayer(USERNAME).success()).isFalse();
        assertThat(Files.readString(legacy)).isEqualTo(oldState);
        assertThat(selectInt("SELECT role FROM whitelist WHERE username = 'Survivor'")).isEqualTo(42);
    }

    @Test
    void expiringOneLocalSlotsMuteKeepsTheOtherSlotsPermanentMute() throws Exception {
        Path state = TemporaryModerationUtils.stateFile();
        TemporarySanctionStore.write(state, Map.of(MUTE, new Entry(Instant.now().plus(Duration.ofHours(1)), "")));
        TemporaryModerationUtils.startServer();
        IsoPlayer temporary = mock(IsoPlayer.class);
        IsoPlayer permanent = mock(IsoPlayer.class);
        when(temporary.getUsername()).thenReturn(USERNAME);
        when(permanent.getUsername()).thenReturn("OtherPlayer");
        UdpConnection connection = mock(UdpConnection.class);
        connection.players = new IsoPlayer[]{temporary, permanent, null, null};
        AtomicBoolean connectionMuted = new AtomicBoolean();
        when(connection.isAllChatMuted()).thenAnswer(invocation -> connectionMuted.get());
        doAnswer(invocation -> {
            connectionMuted.set(invocation.getArgument(0));
            return null;
        }).when(connection).setAllChatMuted(anyBoolean());

        TemporaryModerationUtils.onSlotsChanged(connection);
        assertThat(connectionMuted).isTrue();
        when(permanent.isAllChatMuted()).thenReturn(true);
        TemporaryModerationUtils.processExpired(Instant.now().plus(Duration.ofHours(2)));
        TemporaryModerationUtils.onSlotsChanged(connection);

        assertThat(connectionMuted).isTrue();
        assertThat(ModerationActionUtils.isMuted(temporary)).isFalse();
        verify(permanent, never()).setAllChatMuted(anyBoolean());
        verify(temporary, never()).setAllChatMuted(anyBoolean());
    }

    @Test
    void reasonsDoNotDetermineSuccessAndAddressUnbanLeavesAccountIpBan() throws Exception {
        execute("INSERT INTO bannedip VALUES ('203.0.113.10', 'Survivor', 'Independent ban')");

        assertThat(ModerationActionUtils.banIp(IP, "Player not found in Steam mode").success()).isTrue();
        assertThat(ModerationActionUtils.unbanIp(IP).success()).isTrue();
        assertThat(ModerationActionUtils.unbanIp(IP).success()).isFalse();

        assertThat(selectInt("SELECT count(*) FROM bannedip WHERE username = 'Survivor'")).isEqualTo(1);
    }

    @Test
    void publishesPermanentIpChangesOnceAfterTickWithOpaqueAlias() throws Exception {
        EventManager.register(this, listener);
        try {
            assertThat(ModerationActionUtils.banIp(IP, PRIVATE_REASON).success()).isTrue();
            assertThat(ModerationActionUtils.banIp(IP, PRIVATE_REASON).success()).isFalse();
            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();

            assertThat(ModerationActionUtils.unbanIp(IP).success()).isTrue();
            assertThat(ModerationActionUtils.unbanIp(IP).success()).isFalse();
            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();

            SchedulerRuntime.gameTick();

            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).hasSize(1);
            ModerationEvent ban = listener.banned.get(0);
            ModerationEvent unban = listener.unbanned.get(0);
            assertThat(ban.target()).isEqualTo(ModerationEvent.Target.IP);
            assertThat(unban.target()).isEqualTo(ModerationEvent.Target.IP);
            assertThat(ban.targetId()).matches("ip:[0-9a-f]{64}");
            assertThat(unban.targetId()).isEqualTo(ban.targetId());
            assertThat(ban.expiresAt()).isEmpty();
            assertThat(unban.expiresAt()).isEmpty();
            assertThat(ban.toString()).doesNotContain(IP, PRIVATE_REASON);
            assertThat(unban.toString()).doesNotContain(IP, PRIVATE_REASON);
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void publishesTemporaryUsernameChangesAndManualRemovalButNotExpiry() throws Exception {
        EventManager.register(this, listener);
        try {
            TemporaryModerationUtils.startServer();
            assertThat(TemporaryModerationUtils.banPlayer(USERNAME, "Initial", Duration.ofHours(1)).success()).isTrue();
            Instant firstExpiration = TemporaryModerationUtils.getBanExpiration(USERNAME).orElseThrow();
            assertThat(TemporaryModerationUtils.banPlayer(USERNAME, "Renewed", Duration.ofHours(3)).success()).isTrue();
            Instant latestExpiration = TemporaryModerationUtils.getBanExpiration(USERNAME).orElseThrow();
            assertThat(latestExpiration).isAfter(firstExpiration);
            assertThat(TemporaryModerationUtils.unbanPlayer(USERNAME).success()).isTrue();

            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();
            SchedulerRuntime.gameTick();

            assertThat(listener.banned).hasSize(2);
            assertThat(listener.banned).allSatisfy(event -> {
                assertThat(event.target()).isEqualTo(ModerationEvent.Target.USERNAME);
                assertThat(event.targetId()).isEqualTo("survivor");
            });
            assertThat(listener.banned).extracting(ModerationEvent::expiresAt)
                    .containsExactlyInAnyOrder(Optional.of(firstExpiration), Optional.of(latestExpiration));
            assertThat(listener.unbanned).hasSize(1);
            ModerationEvent removal = listener.unbanned.get(0);
            assertThat(removal.target()).isEqualTo(ModerationEvent.Target.USERNAME);
            assertThat(removal.targetId()).isEqualTo("survivor");
            assertThat(removal.expiresAt()).contains(latestExpiration);

            assertThat(TemporaryModerationUtils.banPlayer("OtherPlayer", "Other", Duration.ofHours(2)).success())
                    .isTrue();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(3);
            TemporaryModerationUtils.processExpired(Instant.now().plus(Duration.ofHours(5)));
            SchedulerRuntime.gameTick();

            assertThat(listener.unbanned).hasSize(1);
            assertThat(listener.unbanned.get(0).targetId()).isEqualTo("survivor");
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void publishesNoModerationEventWhenTemporaryWriteFails() throws Exception {
        EventManager.register(this, listener);
        try {
            TemporaryModerationUtils.startServer();
            Path state = TemporaryModerationUtils.stateFile();
            Files.createDirectories(state);

            TemporaryModerationUtils.banPlayer(USERNAME, "", Duration.ofHours(1));
            SchedulerRuntime.gameTick();

            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void observesOfflineUsernameBanOnceAndUnbanInCurrentWorld() throws Exception {
        EventManager.register(this, listener);
        try {
            Role bannedRole = mock(Role.class);
            when(bannedRole.getId()).thenReturn(42);
            try (MockedStatic<Roles> roles = mockStatic(Roles.class)) {
                roles.when(Roles::getDefaultForBanned).thenReturn(bannedRole);

                sql("INSERT INTO whitelist (username, world, role) VALUES ('Survivor', 'other-world', 42)");
                String banResult = VanillaBanObservation.observe(ModerationEvent.Target.USERNAME, USERNAME, true,
                        () -> sql("INSERT INTO whitelist (username, world, role)"
                                + " VALUES ('Survivor', 'test-world', 42)"));
                assertThat(banResult).isEmpty();

                String duplicate = VanillaBanObservation.observe(ModerationEvent.Target.USERNAME, USERNAME, true,
                        () -> "Banned Survivor");
                assertThat(duplicate).isEqualTo("Banned Survivor");

                String unbanResult = VanillaBanObservation.observe(ModerationEvent.Target.USERNAME, USERNAME, false,
                        () -> sql("UPDATE whitelist SET role = 0"
                                + " WHERE username = 'Survivor' AND world = 'test-world'"));
                assertThat(unbanResult).isEmpty();
                assertThat(listener.banned).isEmpty();
                assertThat(listener.unbanned).isEmpty();
                SchedulerRuntime.gameTick();

                assertThat(listener.banned).hasSize(1);
                assertThat(listener.unbanned).hasSize(1);
                assertThat(listener.banned.get(0)).isEqualTo(new ModerationEvent(
                        ModerationEvent.Target.USERNAME, "survivor", Optional.empty()));
                assertThat(listener.unbanned.get(0)).isEqualTo(new ModerationEvent(
                        ModerationEvent.Target.USERNAME, "survivor", Optional.empty()));
                assertThat(selectInt("SELECT count(*) FROM whitelist"
                        + " WHERE username = 'Survivor' AND world = 'other-world' AND role = 42")).isEqualTo(1);
            }
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void observesCompoundAccountIpChangesOnceAcrossMultipleRows() throws Exception {
        EventManager.register(this, listener);
        try {
            String banResult = VanillaBanObservation.observe(ModerationEvent.Target.ACCOUNT_IP, USERNAME, true,
                    () -> sql("INSERT INTO bannedip (ip, username, reason) VALUES"
                            + " ('203.0.113.10', 'Survivor', ''), ('203.0.113.11', 'Survivor', '')"));
            assertThat(banResult).isEmpty();
            assertThat(listener.banned).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).isEmpty();
            assertThat(listener.banned.get(0)).isEqualTo(new ModerationEvent(
                    ModerationEvent.Target.ACCOUNT_IP, "survivor", Optional.empty()));

            String unbanResult = VanillaBanObservation.observe(ModerationEvent.Target.ACCOUNT_IP, USERNAME, false,
                    () -> sql("DELETE FROM bannedip WHERE username = 'Survivor'"));
            assertThat(unbanResult).isEmpty();
            assertThat(listener.unbanned).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).hasSize(1);
            assertThat(listener.unbanned.get(0)).isEqualTo(new ModerationEvent(
                    ModerationEvent.Target.ACCOUNT_IP, "survivor", Optional.empty()));
            assertThat(selectInt("SELECT count(*) FROM bannedip")).isZero();
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void observesSteamIdChangesWithCanonicalId() throws Exception {
        String steamId = "76561198000000001";
        EventManager.register(this, listener);
        try {
            String banResult = VanillaBanObservation.observe(ModerationEvent.Target.STEAM_ID, steamId, true,
                    () -> sql("INSERT INTO bannedid VALUES ('" + steamId + "', 'note')"));
            assertThat(banResult).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).isEmpty();
            assertThat(listener.banned.get(0)).isEqualTo(new ModerationEvent(
                    ModerationEvent.Target.STEAM_ID, steamId, Optional.empty()));

            String unbanResult = VanillaBanObservation.observe(ModerationEvent.Target.STEAM_ID, steamId, false,
                    () -> sql("DELETE FROM bannedid WHERE steamid = '" + steamId + "'"));
            assertThat(unbanResult).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).hasSize(1);
            assertThat(listener.unbanned.get(0)).isEqualTo(new ModerationEvent(
                    ModerationEvent.Target.STEAM_ID, steamId, Optional.empty()));
            assertThat(selectInt("SELECT count(*) FROM bannedid")).isZero();

            VanillaBanObservation.observe(ModerationEvent.Target.STEAM_ID, steamId, false, () -> "No ban");
            SchedulerRuntime.gameTick();
            assertThat(listener.unbanned).hasSize(1);
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void observesNoIpEventWithoutRowChangeOrOnOperationFailureButPublishesSuccess() throws Exception {
        EventManager.register(this, listener);
        try {
            AtomicInteger calls = new AtomicInteger();
            String unchanged = VanillaBanObservation.observe(ModerationEvent.Target.IP, IP, true, () -> {
                calls.incrementAndGet();
                return "unchanged";
            });
            assertThat(unchanged).isEqualTo("unchanged");
            assertThat(calls.get()).isEqualTo(1);

            IllegalStateException failure = new IllegalStateException("native failure");
            assertThatThrownBy(() -> VanillaBanObservation.observe(ModerationEvent.Target.IP, IP, true, () -> {
                calls.incrementAndGet();
                throw failure;
            })).isSameAs(failure);
            assertThat(calls.get()).isEqualTo(2);
            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();

            String result = VanillaBanObservation.observe(ModerationEvent.Target.IP, IP, true,
                    () -> sql("INSERT INTO bannedip VALUES ('203.0.113.10', '', 'note')"));
            assertThat(result).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).isEmpty();
            assertThat(listener.banned.get(0).target()).isEqualTo(ModerationEvent.Target.IP);
            assertThat(listener.banned.get(0).targetId()).matches("ip:[0-9a-f]{64}");
            assertThat(listener.banned.get(0).expiresAt()).isEmpty();
            assertThat(listener.banned.get(0).toString()).doesNotContain(IP);
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void ignoresForeignWriterChangesAndPartialFailuresForIpObservation() throws Exception {
        EventManager.register(this, listener);
        try {
            String denied = VanillaBanObservation.observe(ModerationEvent.Target.IP, IP, true, () -> {
                CompletableFuture.runAsync(
                        () -> sql("INSERT INTO bannedip VALUES ('203.0.113.10', '', 'other writer')")).join();
                return "denied";
            });
            assertThat(denied).isEqualTo("denied");
            assertThat(selectInt("SELECT count(*) FROM bannedip WHERE ip = '203.0.113.10'")).isEqualTo(1);
            assertThat(listener.banned).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).isEmpty();
            assertThat(listener.unbanned).isEmpty();

            IllegalStateException failure = new IllegalStateException("partial native failure");
            assertThatThrownBy(() -> VanillaBanObservation.observe(ModerationEvent.Target.IP, IP, false, () -> {
                sql("DELETE FROM bannedip WHERE ip = '203.0.113.10'");
                throw failure;
            })).isSameAs(failure);
            assertThat(selectInt("SELECT count(*) FROM bannedip WHERE ip = '203.0.113.10'")).isZero();
            assertThat(listener.unbanned).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.unbanned).isEmpty();
            assertThat(listener.banned).isEmpty();

            String result = VanillaBanObservation.observe(ModerationEvent.Target.IP, IP, true,
                    () -> sql("INSERT INTO bannedip VALUES ('203.0.113.10', '', 'normal')"));
            assertThat(result).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).isEmpty();
            ModerationEvent ban = listener.banned.get(0);
            assertThat(ban.target()).isEqualTo(ModerationEvent.Target.IP);
            assertThat(ban.targetId()).matches("ip:[0-9a-f]{64}");
            assertThat(ban.expiresAt()).isEmpty();
            SchedulerRuntime.gameTick();
            assertThat(listener.banned).hasSize(1);
            assertThat(listener.unbanned).isEmpty();
        } finally {
            EventManager.unregisterAll(this);
        }
    }

    @Test
    void cancelsTheOwnersPacketWhenPlayerStatsSerializationFails() {
        UdpConnection owner = mock(UdpConnection.class);
        IsoPlayer target = mock(IsoPlayer.class);
        ByteBufferWriter writer = new ByteBufferWriter(ByteBuffer.allocate(16));
        when(owner.startPacket()).thenReturn(writer);
        when(target.getDescriptor()).thenThrow(new IllegalStateException("Cannot serialize stats"));

        ModerationActionUtils.syncPlayerStats(target, owner);

        verify(owner).cancelPacket();
        verify(owner, never()).endPacket(anyInt(), anyInt(), anyByte());
    }

    private final class ModerationListener {
        private final List<ModerationEvent> banned = new ArrayList<>();
        private final List<ModerationEvent> unbanned = new ArrayList<>();

        @SubscribeEvent(AvrixEvents.PLAYER_BANNED)
        private void onBanned(ModerationEvent event) {
            banned.add(event);
        }

        @SubscribeEvent(AvrixEvents.PLAYER_UNBANNED)
        private void onUnbanned(ModerationEvent event) {
            unbanned.add(event);
        }
    }

    private String sql(String sqlText) {
        try {
            execute(sqlText);
            return "";
        } catch (Exception ex) {
            throw new AssertionError("Could not execute test SQL", ex);
        }
    }

    private void execute(String sql) throws Exception {
        try (Statement statement = database.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private int selectInt(String sql) throws Exception {
        try (Statement statement = database.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }
}
