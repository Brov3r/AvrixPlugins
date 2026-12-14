package com.avrix.api.permissions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.permissions.PermissionEvents.PermissionChange;
import com.avrix.api.permissions.PermissionEvents.Persistence;
import com.avrix.api.permissions.PermissionEvents.PlayerRoleChange;
import com.avrix.api.permissions.PermissionEvents.Reason;
import com.avrix.api.permissions.PermissionEvents.RoleDefinitionsChange;
import com.avrix.api.permissions.PermissionEvents.Source;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Color;
import zombie.core.Core;
import zombie.network.GameServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PermissionEventsTest {
    @TempDir
    Path directory;

    private boolean previousServer;
    private String previousWorld;
    private List<Role> previousRoles;

    @BeforeEach
    void setUp() {
        previousServer = GameServer.server;
        previousWorld = Core.gameSaveWorld();
        previousRoles = List.copyOf(Roles.getRoles());
        PermissionsManager.shutdown();
        GameServer.server = false;
        Core.gameSaveWorld("permission-events");
        Roles.getRoles().clear();
    }

    @AfterEach
    void tearDown() {
        PermissionsManager.shutdown();
        GameServer.server = previousServer;
        Core.gameSaveWorld(previousWorld);
        Roles.getRoles().clear();
        Roles.getRoles().addAll(previousRoles);
    }

    @Test
    void permissionEventsKeepLegacyPositionsAndDescribeEffectiveChanges() {
        EventLog events = new EventLog();
        EventManager.register(events);
        try {
            Instant deadline = Instant.now().plusSeconds(120);
            assertThat(PermissionsManager.grantPermissionToPlayer("Survivor", "Kit.Basic", deadline)).isTrue();
            assertThat(PermissionsManager.grantPermissionToPlayer("Survivor", "Kit.Basic", deadline)).isTrue();
            assertThat(PermissionsManager.grantPermissionToPlayer("Survivor", "Kit.Basic")).isTrue();
            PermissionsManager.clearPlayerPermissions("Survivor");

            assertThat(events.legacyGrantArguments).containsExactly(
                    new LegacyGrant("Survivor", "Kit.Basic", deadline),
                    new LegacyGrant("Survivor", "Kit.Basic", null));
            assertThat(events.permissions).containsExactly(
                    new PermissionChange(Source.API, Reason.TEMPORARY_GRANTED, "survivor", null,
                            PlayerPermission.temporary("kit.basic", deadline), Persistence.RUNTIME_ONLY),
                    new PermissionChange(Source.API, Reason.REPLACED, "survivor",
                            PlayerPermission.temporary("kit.basic", deadline), PlayerPermission.permanent("kit.basic"),
                            Persistence.RUNTIME_ONLY),
                    new PermissionChange(Source.API, Reason.CLEARED, "survivor",
                            PlayerPermission.permanent("kit.basic"), null, Persistence.RUNTIME_ONLY));
        } finally {
            EventManager.unregister(events);
        }
    }

    @Test
    void vanillaRoleEventRequiresConfirmedWriteAndSkipsEchoAndOfflineTargets() throws Exception {
        Role original = new Role("user");
        Role member = new Role("member");
        IsoPlayer player = onlinePlayer(original);
        EventLog events = new EventLog();
        EventManager.register(events);
        try (Connection database = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("native.db"));
                Statement schema = database.createStatement()) {
            schema.execute("CREATE TABLE whitelist (id INTEGER PRIMARY KEY, role TEXT)");
            schema.execute("INSERT INTO whitelist VALUES (1, 'user')");
            try (PreparedStatement write = database.prepareStatement("UPDATE whitelist SET role = ? WHERE id = ?")) {
                PermissionEvents.observeNativeAssignment(player, "operator",
                        () -> changeRole(player, member, write, 2));
                assertThat(events.assignments).isEmpty();
                player.setRole(original);
                PermissionEvents.observeNativeAssignment(player, "operator",
                        () -> changeRole(player, member, write, 1));
                PermissionEvents.observeNativeAssignment(player, "operator",
                        () -> changeRole(player, member, write, 1));
                PermissionEvents.observeNativeAssignment(null, "operator", () -> "offline");
                PermissionEvents.applyProgrammaticRoleUpdate(() -> PermissionEvents.observeNativeAssignment(
                        player, "Avrix", () -> changeRole(player, original, write, 1)));
            }
            assertThat(events.assignments).containsExactly(new PlayerRoleChange(
                    Source.VANILLA, Reason.ASSIGNED, "survivor", "operator", "user", "member", null, null,
                    Persistence.PERSISTED));
        } finally {
            EventManager.unregister(events);
        }
    }

    @Test
    void failedAssignmentDoesNotPublishEvenWhenTheTargetIsOnline() throws Exception {
        GameServer.server = true;
        Role original = new Role("user");
        original.setId(1);
        Role member = new Role("member");
        member.setId(2);
        Roles.getRoles().addAll(List.of(original, member));
        IsoPlayer player = onlinePlayer(original);
        EventLog events = new EventLog();
        EventManager.register(events);
        try (Connection database = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("rollback.db"));
                Statement schema = database.createStatement()) {
            schema.execute("CREATE TABLE role (id INTEGER PRIMARY KEY, name TEXT)");
            schema.execute("INSERT INTO role VALUES (1, 'user'), (2, 'member')");
            schema.execute("""
                    CREATE TABLE whitelist (
                        username TEXT, steamid TEXT, world TEXT, role INTEGER NOT NULL CHECK (role = 1)
                    )
                    """);
            schema.execute("INSERT INTO whitelist VALUES ('Survivor', '', 'permission-events', 1)");
            DatabasePermissionsHelper.initDatabaseSchema(database);
            PermissionsManager.loadDatabasePlayerPermissions(database);

            assertThat(PermissionsManager.assignRole(player, "member")).isFalse();
            assertThat(player.getRole()).isSameAs(original);
            assertThat(events.assignments).isEmpty();
        } finally {
            EventManager.unregister(events);
        }
    }

    @Test
    void temporaryAssignmentAndPermanentReplacementRetainDeadlineAndFallback() {
        GameServer.server = true;
        Role original = new Role("user");
        Role visitor = new Role("visitor");
        Role member = new Role("member");
        Roles.getRoles().addAll(List.of(original, visitor, member));
        IsoPlayer player = onlinePlayer(original);
        GameServer.Players.add(player);
        EventLog events = new EventLog();
        EventManager.register(events);
        try {
            Instant deadline = Instant.now().plusSeconds(120);
            assertThat(PermissionsManager.assignTemporaryRole("Survivor", "visitor", deadline, "user")).isTrue();
            assertThat(PermissionsManager.assignRole(player, "member")).isTrue();

            assertThat(events.assignments).containsExactly(
                    new PlayerRoleChange(Source.API, Reason.TEMPORARY_GRANTED, "survivor", null, "user", "visitor",
                            deadline, "user", Persistence.RUNTIME_ONLY),
                    new PlayerRoleChange(Source.API, Reason.TEMPORARY_CLEARED, "survivor", null, "visitor", "member",
                            deadline, "user", Persistence.RUNTIME_ONLY));
        } finally {
            EventManager.unregister(events);
            GameServer.Players.remove(player);
        }
    }

    @Test
    void roleDefinitionsReportOneYamlSummaryAndIgnoreAnIdenticalReload() throws Exception {
        Path config = directory.resolve("permissions.yml");
        Files.writeString(config, "groups: {first: {}, second: {}}\n");
        EventLog events = new EventLog();
        EventManager.register(events);
        try {
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();
            Files.writeString(config, "groups: {first: {description: new}, third: {}}\n");
            assertThat(PermissionsManager.loadPermissionsConfig(config)).isTrue();

            assertThat(events.definitions).hasSize(2);
            RoleDefinitionsChange initial = events.definitions.getFirst();
            assertThat(initial.source()).isEqualTo(Source.YAML);
            assertThat(initial.reason()).isEqualTo(Reason.CONFIG_RELOADED);
            assertThat(initial.added()).containsExactlyInAnyOrder("first", "second");
            assertThatThrownBy(() -> initial.added().add("other")).isInstanceOf(UnsupportedOperationException.class);
            RoleDefinitionsChange changed = events.definitions.getLast();
            assertThat(changed.added()).containsExactly("third");
            assertThat(changed.updated()).containsExactly("first");
            assertThat(changed.removed()).containsExactly("second");
            assertThat(events.assignments).isEmpty();
        } finally {
            EventManager.unregister(events);
        }
    }

    @Test
    void explicitlySavingAnEditedRoleDoesNotPublishAgainForAnUnchangedSave() {
        ExtendedRole role = PermissionsManager.createRole("member", "", Color.white, List.of());
        EventLog events = new EventLog();
        EventManager.register(events);
        try {
            PermissionsManager.saveRoleToDatabase(role);
            role.setMeta("label", "member");
            PermissionsManager.saveRoleToDatabase(role);
            PermissionsManager.saveRoleToDatabase(role);

            assertThat(events.definitions).hasSize(1);
            assertThat(events.definitions.getFirst().updated()).containsExactly("member");
            assertThat(events.definitions.getFirst().reason()).isEqualTo(Reason.ROLE_SAVED);
        } finally {
            EventManager.unregister(events);
        }
    }

    @Test
    void nestedNativeSavesPublishOneSummaryAndFailedWritesDoNotPublish() {
        Role first = PermissionsManager.createRole("first", "", Color.white, List.of());
        Role second = PermissionsManager.createRole("second", "", Color.white, List.of());
        EventLog events = new EventLog();
        EventManager.register(events);
        try {
            RoleDefinitionEvents.observeNative(Reason.ROLE_EDITED, () -> {
                first.setDescription("First edit");
                RoleDefinitionEvents.observeNative(Reason.ROLE_SAVED, () -> second.setDescription("Second edit"));
            });
            RoleDefinitionEvents.observeNative(Reason.ROLE_EDITED, () -> {
                second.setDescription("Unsaved edit");
                RoleDefinitionEvents.persistenceFailed();
            });

            assertThat(events.definitions).hasSize(1);
            assertThat(events.definitions.getFirst().source()).isEqualTo(Source.VANILLA);
            assertThat(events.definitions.getFirst().updated()).containsExactlyInAnyOrder("first", "second");
        } finally {
            EventManager.unregister(events);
        }
    }

    @Test
    void startupDefersItsSummaryUntilConfigurationIsReady() {
        EventLog events = new EventLog();
        EventManager.register(events);
        try {
            RoleDefinitionEvents.observeStartup(() -> {
                Roles.getRoles().add(new Role("user"));
                return false;
            });
            assertThat(events.definitions).isEmpty();
            RoleDefinitionEvents.observeStartup(() -> true);
            RoleDefinitionEvents.observeStartup(() -> true);

            assertThat(events.definitions).containsExactly(new RoleDefinitionsChange(
                    Source.STARTUP, Reason.ROLES_LOADED, Set.of("user"), Set.of(), Set.of(), Persistence.UNKNOWN));
        } finally {
            EventManager.unregister(events);
        }
    }

    private static IsoPlayer onlinePlayer(Role initialRole) {
        IsoPlayer player = mock(IsoPlayer.class);
        AtomicReference<Role> role = new AtomicReference<>(initialRole);
        when(player.getUsername()).thenReturn("Survivor");
        when(player.getRole()).thenAnswer(invocation -> role.get());
        doAnswer(invocation -> {
            role.set(invocation.getArgument(0));
            return null;
        }).when(player).setRole(any(Role.class));
        return player;
    }

    private static String changeRole(IsoPlayer player, Role role, PreparedStatement statement, int row) {
        player.setRole(role);
        try {
            statement.setString(1, role.getName());
            statement.setInt(2, row);
            PermissionEvents.recordNativeRoleWrite(statement, statement.executeUpdate(), player.getUsername(), role);
            return "original";
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record LegacyGrant(String identifier, String node, Instant expiration) {
    }

    private static final class EventLog {
        private final List<LegacyGrant> legacyGrantArguments = new ArrayList<>();
        private final List<PermissionChange> permissions = new ArrayList<>();
        private final List<PlayerRoleChange> assignments = new ArrayList<>();
        private final List<RoleDefinitionsChange> definitions = new ArrayList<>();

        @SubscribeEvent(AvrixEvents.PERMISSION_GRANTED)
        void legacyGrant(String identifier, String node, Instant expiration) {
            legacyGrantArguments.add(new LegacyGrant(identifier, node, expiration));
        }

        @SubscribeEvent(AvrixEvents.PERMISSION_GRANTED)
        void grant(String identifier, String node, Instant expiration, PermissionChange change) {
            permissions.add(change);
        }

        @SubscribeEvent(AvrixEvents.PERMISSION_REVOKED)
        void revoke(String identifier, String node, PermissionChange change) {
            permissions.add(change);
        }

        @SubscribeEvent(AvrixEvents.PLAYER_ROLE_ASSIGNED)
        void assignment(IsoPlayer player, Role previous, Role current, PlayerRoleChange change) {
            assignments.add(change);
        }

        @SubscribeEvent(AvrixEvents.ROLE_DEFINITIONS_CHANGED)
        void definitions(RoleDefinitionsChange change) {
            definitions.add(change);
        }
    }
}
