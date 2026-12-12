package com.avrix.api.mixins.server;

import com.avrix.api.permissions.DatabasePermissionsHelper;
import com.avrix.api.permissions.ExtendedRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.network.ServerWorldDatabase;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ServerWorldDatabaseRoleBootstrapTest {
    @TempDir
    Path directory;

    private ServerWorldDatabase previousDatabase;
    private ArrayList<Role> previousRoles;
    private Map<String, Role> previousDefaults;
    private Field initialised;
    private boolean previousInitialised;

    @BeforeEach
    void captureNativeState() throws ReflectiveOperationException {
        previousDatabase = ServerWorldDatabase.instance;
        previousRoles = new ArrayList<>(Roles.getRoles());
        previousDefaults = defaultRoles();
        initialised = Roles.class.getDeclaredField("initialised");
        initialised.setAccessible(true);
        previousInitialised = initialised.getBoolean(null);
    }

    @AfterEach
    void restoreNativeState() throws IllegalAccessException {
        ServerWorldDatabase.instance = previousDatabase;
        Roles.setRoles(previousRoles,
                previousDefaults.get("defaultForBanned"), previousDefaults.get("defaultForNewUser"),
                previousDefaults.get("defaultForUser"), previousDefaults.get("defaultForPriorityUser"),
                previousDefaults.get("defaultForObserver"), previousDefaults.get("defaultForGM"),
                previousDefaults.get("defaultForOverseer"), previousDefaults.get("defaultForModerator"),
                previousDefaults.get("defaultForAdmin"));
        initialised.setBoolean(null, previousInitialised);
    }

    @Test
    void firstSaveAssignsSqliteIdsToTheObjectsHeldByEveryDefaultSlot() throws Exception {
        try (Connection connection = openDatabase()) {
            createNativeTables(connection);
            NativeRoleDatabase database = startRoles(connection);
            Map<String, Integer> persisted = readDefaultIds(connection);

            assertCanonicalDefaults(persisted);
            assertThat(database.firstLoadDefaults).containsOnlyKeys(persisted.keySet());
            Map<String, Role> loadedDefaults = defaultRoles();
            database.firstLoadDefaults.forEach((slot, original) -> {
                assertThat(original.getId()).as(slot).isPositive().isEqualTo(persisted.get(slot));
                Role loaded = loadedDefaults.get(slot);
                assertThat(loaded.getName()).as(slot).isEqualTo(original.getName());
                assertThat(loaded.getCapabilities()).as(slot).containsExactlyInAnyOrderElementsOf(
                        original.getCapabilities());
                assertThat(((ExtendedRole) loaded).getPermissions()).as(slot).isEmpty();
            });
            assertThat(Roles.getDefaultForNewUser()).isSameAs(Roles.getDefaultForUser());
            assertThat(Roles.getDefaultForOverseer()).isSameAs(Roles.getDefaultForGM());

            Roles.save();
            assertThat(readDefaultIds(connection)).isEqualTo(persisted);
        }
    }

    @Test
    void reopeningRepairsUnassignedDefaultsAndPreservesAStoredCustomSelection() throws Exception {
        Map<String, Integer> expected;
        try (Connection connection = openDatabase()) {
            createNativeTables(connection);
            NativeRoleDatabase database = startRoles(connection);
            ExtendedRole visitor = new ExtendedRole("bootstrap-visitor");
            visitor.setPrefix("[Visitor]");
            database.saveRole(visitor);
            assertThat(DatabasePermissionsHelper.saveCustomRoleData(connection, visitor)).isTrue();
            database.saveDefaultRole(visitor, "defaultForNewUser");
            expected = readDefaultIds(connection);

            try (PreparedStatement invalidate = connection.prepareStatement(
                    "UPDATE defaultRoles SET role = ? WHERE name <> ?")) {
                invalidate.setInt(1, new Role("unsaved").getId());
                invalidate.setString(2, "defaultForNewUser");
                assertThat(invalidate.executeUpdate()).isEqualTo(expected.size() - 1);
            }
        }

        try (Connection connection = openDatabase()) {
            startRoles(connection);

            assertThat(readDefaultIds(connection)).isEqualTo(expected);
            assertCanonicalDefaults(expected);
            assertThat(Roles.getDefaultForNewUser()).isSameAs(Roles.getRole("bootstrap-visitor"));
            assertThat(((ExtendedRole) Roles.getDefaultForNewUser()).getPrefix()).isEqualTo("[Visitor]");
            assertThat(Roles.getDefaultForNewUser().getCapabilities()).isEmpty();
        }
    }

    private NativeRoleDatabase startRoles(Connection connection) throws ReflectiveOperationException {
        Roles.getRoles().clear();
        initialised.setBoolean(null, false);
        NativeRoleDatabase database = new NativeRoleDatabase(connection);
        ServerWorldDatabase.instance = database;
        Roles.init();
        return database;
    }

    private Connection openDatabase() throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("role-bootstrap.db"));
    }

    private static void createNativeTables(Connection connection) throws SQLException {
        try (Statement schema = connection.createStatement()) {
            schema.execute("""
                    CREATE TABLE role (
                        id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, description TEXT,
                        colorR REAL NOT NULL, colorG REAL NOT NULL, colorB REAL NOT NULL,
                        readonly BOOLEAN DEFAULT FALSE, position INTEGER NOT NULL
                    )
                    """);
            schema.execute("CREATE TABLE capabilities (name TEXT NOT NULL, role INTEGER)");
            schema.execute("CREATE TABLE defaultRoles (name TEXT NOT NULL, role INTEGER)");
        }
    }

    private static Map<String, Integer> readDefaultIds(Connection connection) throws SQLException {
        Map<String, Integer> ids = new HashMap<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("""
                        SELECT defaults.name, role.id AS saved_id FROM defaultRoles AS defaults
                        LEFT JOIN role ON role.id = defaults.role
                        """)) {
            while (rows.next()) {
                String slot = rows.getString("name");
                int id = rows.getInt("saved_id");
                assertThat(rows.wasNull()).as("missing role row for %s", slot).isFalse();
                assertThat(ids.put(slot, id)).as("duplicate slot %s", slot).isNull();
            }
        }
        return ids;
    }

    private static void assertCanonicalDefaults(Map<String, Integer> persisted) {
        Map<String, Role> defaults = defaultRoles();
        assertThat(persisted).containsOnlyKeys(defaults.keySet());
        defaults.forEach((slot, role) -> {
            assertThat(role).as(slot).isInstanceOf(ExtendedRole.class);
            assertThat(role.getId()).as(slot).isPositive().isEqualTo(persisted.get(slot));
            assertThat(Roles.getRoleById(role.getId())).as(slot).isSameAs(role);
            assertThat(Roles.getRole(role.getName())).as(slot).isSameAs(role);
        });
    }

    private static Map<String, Role> defaultRoles() {
        Map<String, Role> defaults = new HashMap<>();
        defaults.put("defaultForBanned", Roles.getDefaultForBanned());
        defaults.put("defaultForNewUser", Roles.getDefaultForNewUser());
        defaults.put("defaultForUser", Roles.getDefaultForUser());
        defaults.put("defaultForPriorityUser", Roles.getDefaultForPriorityUser());
        defaults.put("defaultForObserver", Roles.getDefaultForObserver());
        defaults.put("defaultForGM", Roles.getDefaultForGM());
        defaults.put("defaultForOverseer", Roles.getDefaultForOverseer());
        defaults.put("defaultForModerator", Roles.getDefaultForModerator());
        defaults.put("defaultForAdmin", Roles.getDefaultForAdmin());
        return defaults;
    }

    private static final class NativeRoleDatabase extends ServerWorldDatabase {
        private final Connection connection;
        private Map<String, Role> firstLoadDefaults = Map.of();

        private NativeRoleDatabase(Connection connection) throws ReflectiveOperationException {
            this.connection = connection;
            Field nativeConnection = ServerWorldDatabase.class.getDeclaredField("conn");
            nativeConnection.setAccessible(true);
            nativeConnection.set(this, connection);
        }

        /**
         * Runs the actual native SQL load, then the production load hook at the same point as the mixin.
         *
         * @param roles target registry passed by the native initializer
         */
        @Override
        public void loadRoles(ArrayList<Role> roles) {
            super.loadRoles(roles);
            if (firstLoadDefaults.isEmpty() && roles.getFirst().getId() < 0) {
                firstLoadDefaults = defaultRoles();
            }
            try {
                Method loader = ServerWorldDatabaseMixin.class.getDeclaredMethod(
                        "loadPersistedExtendedRoles", Connection.class, ArrayList.class);
                loader.setAccessible(true);
                loader.invoke(null, connection, roles);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Could not load persisted roles", ex);
            }
        }
    }
}
