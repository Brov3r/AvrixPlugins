package com.avrix.api.permissions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.SchedulerRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.ServerWorldDatabase;
import zombie.network.chat.ChatServer;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PermissionsLifecycleTest {
    private static final String WORLD = "permissions-lifecycle";
    private static final String USER = "Survivor";
    private static final String STEAM_ID = "76561198000000123";
    private static final Instant EXPIRED = Instant.ofEpochMilli(1);

    @TempDir
    Path directory;

    private Connection database;
    private boolean previousServer;
    private String previousWorld;
    private ServerWorldDatabase previousWorldDatabase;
    private List<Role> previousRoles;
    private List<IsoPlayer> previousPlayers;

    @BeforeEach
    void setUp() throws Exception {
        previousServer = GameServer.server;
        previousWorld = Core.gameSaveWorld;
        previousWorldDatabase = ServerWorldDatabase.instance;
        previousRoles = List.copyOf(Roles.getRoles());
        previousPlayers = List.copyOf(GameServer.Players);
        PermissionsManager.shutdown();
        GameServer.server = true;
        GameServer.Players.clear();
        Core.gameSaveWorld = WORLD;
        Roles.getRoles().clear();
        database = openDatabase();
        execute("""
                CREATE TABLE role (
                    id INTEGER PRIMARY KEY, name TEXT UNIQUE, description TEXT, colorR REAL, colorG REAL, colorB REAL
                )
                """);
        execute("""
                CREATE TABLE whitelist (
                    id INTEGER PRIMARY KEY, username TEXT, steamid TEXT, world TEXT, role INTEGER NOT NULL
                )
                """);
        execute("INSERT INTO role (id, name) VALUES (1, 'user'), (2, 'visitor'), (3, 'member')");
        execute("INSERT INTO whitelist VALUES (1, 'Survivor', '76561198000000123', 'permissions-lifecycle', 1)");
        loadRoles();
        startPermissions();
    }

    @AfterEach
    void tearDown() throws SQLException {
        try {
            PermissionsManager.shutdown();
            if (database != null) {
                database.close();
            }
        } finally {
            GameServer.server = previousServer;
            Core.gameSaveWorld = previousWorld;
            ServerWorldDatabase.instance = previousWorldDatabase;
            GameServer.Players.clear();
            GameServer.Players.addAll(previousPlayers);
            Roles.getRoles().clear();
            Roles.getRoles().addAll(previousRoles);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void permanentAssignmentClearsTemporaryRoleAcrossRestart(boolean online) throws Exception {
        assertThat(PermissionsManager.assignTemporaryRole(STEAM_ID, "visitor", Instant.now().plusSeconds(600), "user"))
                .isTrue();
        if (online) {
            IsoPlayer player = player(Roles.getRole("visitor"));
            GameServer.Players.add(player);
            assertThat(PermissionsManager.assignRole(player, "member")).isTrue();
            assertThat(player.getRole().getName()).isEqualTo("member");
        } else {
            assertThat(PermissionsManager.assignRole(USER, "member")).isTrue();
        }
        assertThat(readInt("SELECT COUNT(*) FROM player_temporary_roles")).isZero();
        reopenDatabase();
        PermissionsManager.checkAllExpiredRoles();
        assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(3);
    }

    @Test
    void startupDiscardsStaleTemporaryRoleEvenWhenItsDeadlineHasPassed() throws Exception {
        assertThat(PermissionsManager.assignTemporaryRole(USER, "visitor", Instant.now().plusSeconds(600), "user"))
                .isTrue();
        execute("UPDATE whitelist SET role = 3 WHERE id = 1");
        execute("UPDATE player_temporary_roles SET expiration = 1");

        reopenDatabase();

        assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(3);
        assertThat(readInt("SELECT COUNT(*) FROM player_temporary_roles")).isZero();
    }

    @Test
    void expiryRunsOnAnEmptyServerTick() throws Exception {
        assertThat(PermissionsManager.assignTemporaryRole(USER, "visitor", Instant.now().plusSeconds(600), "user"))
                .isTrue();
        expireTrackedRole();

        SchedulerRuntime.gameTick();

        assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(1);
        assertThat(readInt("SELECT COUNT(*) FROM player_temporary_roles")).isZero();
    }

    @Test
    void failedTemporaryRoleWriteRollsBackWhitelistAndKeepsThePreviousAssignment() throws Exception {
        assertThat(PermissionsManager.assignTemporaryRole(USER, "visitor", Instant.now().plusSeconds(600), "user"))
                .isTrue();
        execute("""
                CREATE TRIGGER reject_member_role BEFORE INSERT ON player_temporary_roles
                WHEN NEW.role = 'member'
                BEGIN SELECT RAISE(ABORT, 'fixture rejects member role'); END
                """);

        assertThat(PermissionsManager.assignTemporaryRole(STEAM_ID, "member", Instant.now().plusSeconds(600), "user"))
                .isFalse();
        assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(2);
        assertThat(readInt("SELECT COUNT(*) FROM player_temporary_roles WHERE role = 'visitor'")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void firstServerTickAfterReopenOnlyRevertsTheCurrentTemporaryRole(boolean stale) throws Exception {
        reopenDatabase();
        assertThat(PermissionsManager.assignTemporaryRole(USER, "visitor", Instant.now().plusSeconds(600), "user"))
                .isTrue();
        Role applied = Roles.getRole(stale ? "member" : "visitor");
        IsoPlayer player = player(applied);
        GameServer.Players.add(player);
        if (stale) {
            execute("UPDATE whitelist SET role = 3 WHERE id = 1");
        }
        expireTrackedRole();
        List<Role> assignments = new ArrayList<>();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.PLAYER_ROLE_ASSIGNED)
            void onRoleAssigned(IsoPlayer target, Role oldRole, Role newRole) {
                if (target == player && oldRole == applied) {
                    assignments.add(newRole);
                }
            }
        };
        EventManager.register(listener);
        try {
            SchedulerRuntime.gameTick();
            PermissionsManager.checkAllExpiredRoles();
        } finally {
            EventManager.unregister(listener);
        }
        assertThat(readInt("SELECT COUNT(*) FROM player_temporary_roles")).isZero();
        assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(stale ? 3 : 1);
        assertThat(player.getRole().getName()).isEqualTo(stale ? "member" : "user");
        if (stale) {
            assertThat(assignments).isEmpty();
        } else {
            assertThat(assignments).containsExactly(Roles.getRole("user"));
        }
    }

    @Test
    void removingYamlGrantsAndRolesAcrossRestartPreservesIndependentAssignments() throws Exception {
        ServerWorldDatabase nativeDatabase = mock(ServerWorldDatabase.class);
        ServerWorldDatabase.instance = nativeDatabase;
        doAnswer(invocation -> {
            Role role = invocation.getArgument(0);
            if (role.getId() <= 0) {
                try (PreparedStatement insert = database.prepareStatement(
                        "INSERT INTO role (name) VALUES (?) RETURNING id")) {
                    insert.setString(1, role.getName());
                    try (ResultSet row = insert.executeQuery()) {
                        assertThat(row.next()).isTrue();
                        role.setId(row.getInt(1));
                    }
                }
            }
            return null;
        }).when(nativeDatabase).saveRole(any(Role.class));
        doAnswer(invocation -> {
            Role role = invocation.getArgument(0);
            execute("DELETE FROM role WHERE id = " + role.getId());
            assertThat(DatabasePermissionsHelper.deleteCustomRoleData(database, role.getId())).isTrue();
            return null;
        }).when(nativeDatabase).removeRole(any(Role.class), any(Role.class));

        Path config = directory.resolve("permissions.yml");
        Files.writeString(config, """
                groups:
                  from_yaml: {}
                  member: {}
                users:
                  Survivor:
                    permissions: [permission.yaml, permission.shared]
                """);
        assertThat(PermissionsManager.grantPermissionToPlayer(USER, "permission.shared")).isTrue();
        assertThat(PermissionsManager.assignRole(USER, "member")).isTrue();
        assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
        assertThat(PermissionsManager.getPlayerPermissions(USER)).containsExactlyInAnyOrder(
                "permission.yaml", "permission.shared");
        assertThat(readInt("SELECT COUNT(*) FROM player_permissions")).isEqualTo(1);

        Files.writeString(config, "groups: {}\nusers: {}\n");
        reopenDatabase();
        assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
        assertThat(Roles.getRole("from_yaml")).isNull();
        assertThat(Roles.getRole("member")).isNotNull();
        assertThat(readInt("SELECT COUNT(*) FROM role WHERE name = 'from_yaml'")).isZero();
        assertThat(PermissionsManager.getPlayerPermissions(USER)).containsExactly("permission.shared");
        assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(3);
    }

    @Test
    void reloadOnlyPublishesChangesToEffectiveDirectGrants() throws Exception {
        assertThat(PermissionsManager.grantPermissionToPlayer(USER, "permission.shared")).isTrue();
        Path config = directory.resolve("permissions.yml");
        Files.writeString(config, "users: {Survivor: {permissions: [permission.yaml, permission.shared]}}\n");
        List<String> events = new ArrayList<>();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.PERMISSION_GRANTED)
            void onGrant(String identifier, String node, Instant expiration) {
                events.add("grant " + node);
            }

            @SubscribeEvent(AvrixEvents.PERMISSION_REVOKED)
            void onRevoke(String identifier, String node) {
                events.add("revoke " + node);
            }
        };
        EventManager.register(listener);
        try {
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
            Files.writeString(config, "users: {}\n");
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
        } finally {
            EventManager.unregister(listener);
        }
        assertThat(events).containsExactly("grant permission.yaml", "revoke permission.yaml");
        assertThat(PermissionsManager.getPlayerPermissions(USER)).containsExactly("permission.shared");
    }

    @Test
    void loginSynchronizesAdminChatInBothDirectionsWithoutPersistingYamlBinding() throws Exception {
        Path config = directory.resolve("permissions.yml");
        Role user = Roles.getRole("user");
        Role moderator = Roles.getRole("member");
        moderator.addCapability(Capability.AdminChat);
        IsoPlayer player = player(user);
        when(player.getOnlineID()).thenReturn((short) 42);
        UdpConnection connection = mock(UdpConnection.class);
        AtomicReference<Role> connectionRole = new AtomicReference<>(user);
        when(connection.getRole()).thenAnswer(invocation -> connectionRole.get());
        doAnswer(invocation -> {
            connectionRole.set(invocation.getArgument(0));
            return null;
        }).when(connection).setRole(any(Role.class));
        ChatServer chat = mock(ChatServer.class);
        Field instance = accessibleField(ChatServer.class, "instance");
        Field inited = accessibleField(ChatServer.class, "inited");
        Object previous = instance.get(null);
        boolean wasInited = inited.getBoolean(null);
        try {
            instance.set(null, chat);
            inited.setBoolean(null, true);
            Files.writeString(config, "users: {Survivor: {group: member}}\n");
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
            PermissionsManager.syncPlayerLoginRole(player, connection);
            PermissionsManager.syncPlayerLoginRole(player, connection);

            Files.writeString(config, "users: {Survivor: {group: user}}\n");
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
            PermissionsManager.syncPlayerLoginRole(player, connection);
            InOrder order = inOrder(chat);
            order.verify(chat).joinAdminChat((short) 42);
            order.verify(chat).leaveAdminChat((short) 42);
            order.verifyNoMoreInteractions();
            assertThat(player.getRole()).isSameAs(user);
            assertThat(readInt("SELECT role FROM whitelist WHERE id = 1")).isEqualTo(1);
        } finally {
            inited.setBoolean(null, wasInited);
            instance.set(null, previous);
        }
    }

    private Connection openDatabase() throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("permissions.db"));
    }

    private void startPermissions() {
        DatabasePermissionsHelper.initDatabaseSchema(database);
        PermissionsManager.loadDatabasePlayerPermissions(database);
        PermissionsManager.loadDatabaseTemporaryRoles(database);
    }

    private void reopenDatabase() throws Exception {
        PermissionsManager.shutdown();
        database.close();
        database = openDatabase();
        GameServer.Players.clear();
        loadRoles();
        startPermissions();
    }

    private void loadRoles() throws SQLException {
        Roles.getRoles().clear();
        try (Statement stat = database.createStatement();
                ResultSet rows = stat.executeQuery("SELECT id, name FROM role ORDER BY id")) {
            while (rows.next()) {
                ExtendedRole role = new ExtendedRole(rows.getString("name"));
                role.setId(rows.getInt("id"));
                Roles.getRoles().add(role);
            }
        }
    }

    private IsoPlayer player(Role initialRole) {
        IsoPlayer player = mock(IsoPlayer.class);
        AtomicReference<Role> role = new AtomicReference<>(initialRole);
        when(player.getUsername()).thenReturn(USER);
        when(player.getSteamID()).thenReturn(Long.parseLong(STEAM_ID));
        when(player.getRole()).thenAnswer(invocation -> role.get());
        doAnswer(invocation -> {
            role.set(invocation.getArgument(0));
            return null;
        }).when(player).setRole(any(Role.class));
        return player;
    }

    @SuppressWarnings("unchecked")
    private void expireTrackedRole() throws Exception {
        execute("UPDATE player_temporary_roles SET expiration = 1");
        Field field = accessibleField(PermissionsManager.class, "TEMPORARY_USER_ROLES");
        Map<String, TemporaryRoleEntry> temporaryRoles = (Map<String, TemporaryRoleEntry>) field.get(null);
        temporaryRoles.replaceAll((key, entry) ->
                new TemporaryRoleEntry(entry.roleName(), EXPIRED, entry.fallbackRole()));
    }

    private void execute(String sql) throws SQLException {
        try (Statement stat = database.createStatement()) {
            stat.executeUpdate(sql);
        }
    }

    private int readInt(String sql) throws SQLException {
        try (Statement stat = database.createStatement(); ResultSet row = stat.executeQuery(sql)) {
            assertThat(row.next()).isTrue();
            return row.getInt(1);
        }
    }

    private static Field accessibleField(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
