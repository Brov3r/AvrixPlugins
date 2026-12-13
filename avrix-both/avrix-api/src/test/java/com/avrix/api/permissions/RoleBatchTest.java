package com.avrix.api.permissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class RoleBatchTest {
    private static final int ROLE_COUNT = 257;
    private static final int ROLE_WITHOUT_EXTENSION = 77;
    private static final int EXPECTED_PREPARES = 8;

    @TempDir
    Path directory;

    @Test
    void bulkLoadsRolesInGroupsWithoutPerRoleQueries() throws Exception {
        try (Connection connection = openDatabase("bulk.db")) {
            seedBulkRoles(connection);
            List<ExtendedRole> roles = new ArrayList<>();
            for (int id = 1; id <= ROLE_COUNT; id++) {
                roles.add(role(id));
            }
            ExtendedRole duplicate = role(5);
            roles.add(duplicate);

            Connection spied = spy(connection);
            DatabasePermissionsHelper.loadCustomRoleDataBulk(spied, roles);

            verify(spied, times(EXPECTED_PREPARES)).prepareStatement(anyString());

            ExtendedRole first = roles.getFirst();
            ExtendedRole plain = roles.get(ROLE_WITHOUT_EXTENSION - 1);
            ExtendedRole original = roles.get(4);
            ExtendedRole last = roles.get(ROLE_COUNT - 1);

            assertAll(
                    () -> assertThat(first.getPrefix()).isEqualTo("[vip]"),
                    () -> assertThat(first.getSuffix()).isEqualTo(" ★"),
                    () -> assertThat(first.getPermissions()).containsExactlyInAnyOrder("alpha.one", "beta.two"),
                    () -> assertThat(first.getParents()).containsExactly("zeta-parent"),
                    () -> assertThat(first.getMeta("limit")).isEqualTo("5"),
                    () -> assertThat(last.getPermissions()).containsExactly("perm.257"),
                    () -> assertThat(last.getParents()).containsExactly("parent-257"),
                    () -> assertThat(last.getMeta("slot")).isEqualTo("value-257"),
                    () -> assertThat(plain.getPermissions()).isEmpty(),
                    () -> assertThat(plain.getParents()).isEmpty(),
                    () -> assertThat(plain.getMetadata()).isEmpty(),
                    () -> assertThat(plain.getPrefix()).isEmpty(),
                    () -> assertThat(duplicate.getPermissions()).isEqualTo(original.getPermissions()),
                    () -> assertThat(duplicate.getMeta("slot")).isEqualTo("value-5")
            );
        }
    }

    @Test
    void bulkLoadPreservesLegacyParentOrderAndMetadataCollisions() throws Exception {
        try (Connection connection = openDatabase("legacy-order.db")) {
            execute(connection, "INSERT INTO role (id, name, description, colorR, colorG, colorB) "
                    + "VALUES (1, 'role-1', '', 1, 1, 1)");
            execute(connection, "INSERT INTO role_parents (role, parent) VALUES (1, 'zeta-parent')");
            execute(connection, "INSERT INTO role_parents (role, parent) VALUES (1, 'alpha-parent')");
            execute(connection, "INSERT INTO role_parents (role, parent) VALUES (1, 'mike-parent')");
            execute(connection, "INSERT INTO role_metadata (role, meta_key, meta_val) VALUES (1, 'limit', '5')");
            execute(connection, "INSERT INTO role_metadata (role, meta_key, meta_val) VALUES (1, 'LIMIT', '7')");

            ExtendedRole bulk = role(1);
            DatabasePermissionsHelper.loadCustomRoleDataBulk(connection, List.of(bulk));

            ExtendedRole legacy = role(1);
            DatabasePermissionsHelper.loadCustomRoleData(connection, legacy);

            assertAll(
                    () -> assertThat(bulk.getParents()).hasSize(3),
                    () -> assertThat(legacy.getParents()).hasSize(3),
                    () -> assertThat(bulk.parentsInDefinitionOrder())
                            .containsExactlyElementsOf(legacy.parentsInDefinitionOrder()),
                    () -> assertThat(bulk.getMeta("limit")).isIn("5", "7"),
                    () -> assertThat(bulk.getMeta("limit")).isEqualTo(legacy.getMeta("limit"))
            );
        }
    }

    @Test
    void saveCustomRoleDataRestoresStoredDataAndKeepsCallerTransaction() throws Exception {
        try (Connection connection = openDatabase("save-rollback.db")) {
            seedStoredRole(connection);
            createMetadataTrigger(connection);
            connection.setAutoCommit(false);
            execute(connection, "INSERT INTO marker (id) VALUES (1)");

            ExtendedRole role = role(1);
            role.setPrefix("new-prefix");
            role.setSuffix("new-suffix");
            role.addPermission("new.permission");
            role.addParent("new-parent");
            role.setMeta("blocked", "value");

            assertThat(DatabasePermissionsHelper.saveCustomRoleData(connection, role)).isFalse();

            assertAll(
                    () -> assertThat(connection.getAutoCommit()).isFalse(),
                    () -> assertThat(readInt(connection, "SELECT COUNT(*) FROM marker")).isEqualTo(1),
                    () -> assertThat(readStrings(connection, "SELECT prefix FROM role WHERE id = 1"))
                            .containsExactly("old-prefix"),
                    () -> assertThat(readStrings(connection, "SELECT suffix FROM role WHERE id = 1"))
                            .containsExactly("old-suffix"),
                    () -> assertThat(readStrings(connection,
                            "SELECT node FROM role_permissions WHERE role = 1"))
                            .containsExactly("old.permission"),
                    () -> assertThat(readStrings(connection, "SELECT parent FROM role_parents WHERE role = 1"))
                            .containsExactly("old-parent"),
                    () -> assertThat(readStrings(connection, "SELECT meta_val FROM role_metadata WHERE role = 1"))
                            .containsExactly("old-value")
            );

            connection.commit();
            assertThat(readInt(connection, "SELECT COUNT(*) FROM marker")).isEqualTo(1);
        }
    }

    @Test
    void saveConfiguredRoleRestoresRoleIdAndRollsBackTheSavepoint() throws Exception {
        try (Connection connection = openDatabase("yaml-rollback.db")) {
            createMetadataTrigger(connection);
            connection.setAutoCommit(false);
            execute(connection, "INSERT INTO marker (id) VALUES (1)");

            ExtendedRole role = new ExtendedRole("yaml-role");
            int previousId = role.getId();
            role.addPermission("yaml.permission");
            role.setMeta("blocked", "value");
            Runnable nativeSave = () -> {
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO role (id, name, description, colorR, colorG, colorB) "
                                + "VALUES (500, 'yaml-role', '', 1, 1, 1)")) {
                    insert.executeUpdate();
                    role.setId(500);
                } catch (SQLException exception) {
                    throw new IllegalStateException(exception);
                }
            };

            assertThrows(SQLException.class, () ->
                    DatabasePermissionsHelper.saveConfiguredRole(connection, role, true, nativeSave));

            assertAll(
                    () -> assertThat(role.getId()).isEqualTo(previousId),
                    () -> assertThat(readInt(connection, "SELECT COUNT(*) FROM role")).isZero(),
                    () -> assertThat(readInt(connection, "SELECT COUNT(*) FROM role_permissions")).isZero(),
                    () -> assertThat(readInt(connection, "SELECT COUNT(*) FROM role_metadata")).isZero(),
                    () -> assertThat(readInt(connection, "SELECT COUNT(*) FROM yaml_managed_roles")).isZero(),
                    () -> assertThat(readInt(connection, "SELECT COUNT(*) FROM marker")).isEqualTo(1),
                    () -> assertThat(connection.getAutoCommit()).isFalse()
            );

            connection.commit();
            assertThat(readInt(connection, "SELECT COUNT(*) FROM marker")).isEqualTo(1);
        }
    }

    private Connection openDatabase(String name) throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve(name));
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE role (id INTEGER PRIMARY KEY, name TEXT UNIQUE, description TEXT, "
                    + "colorR REAL, colorG REAL, colorB REAL)");
            statement.execute("CREATE TABLE marker (id INTEGER PRIMARY KEY)");
        }
        DatabasePermissionsHelper.initDatabaseSchema(connection);
        return connection;
    }

    private static void seedBulkRoles(Connection connection) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO role (id, name, description, colorR, colorG, colorB, prefix, suffix) "
                        + "VALUES (?, ?, '', 1, 1, 1, ?, ?)")) {
            for (int id = 1; id <= ROLE_COUNT; id++) {
                insert.setInt(1, id);
                insert.setString(2, "role-" + id);
                insert.setString(3, id == 1 ? "[vip]" : "");
                insert.setString(4, id == 1 ? " ★" : "");
                insert.addBatch();
            }
            insert.executeBatch();
        }

        execute(connection, "INSERT INTO role_permissions (role, node) VALUES (1, 'alpha.one')");
        execute(connection, "INSERT INTO role_permissions (role, node) VALUES (1, 'beta.two')");
        execute(connection, "INSERT INTO role_parents (role, parent) VALUES (1, 'zeta-parent')");
        execute(connection, "INSERT INTO role_metadata (role, meta_key, meta_val) VALUES (1, 'limit', '5')");

        try (PreparedStatement permission = connection.prepareStatement(
                "INSERT INTO role_permissions (role, node) VALUES (?, ?)");
             PreparedStatement parent = connection.prepareStatement(
                "INSERT INTO role_parents (role, parent) VALUES (?, ?)");
             PreparedStatement meta = connection.prepareStatement(
                "INSERT INTO role_metadata (role, meta_key, meta_val) VALUES (?, ?, ?)")) {
            for (int id = 2; id <= ROLE_COUNT; id++) {
                if (id == ROLE_WITHOUT_EXTENSION) {
                    continue;
                }
                permission.setInt(1, id);
                permission.setString(2, "perm." + id);
                permission.addBatch();
                if (id % 2 == 1) {
                    parent.setInt(1, id);
                    parent.setString(2, "parent-" + id);
                    parent.addBatch();
                }
                meta.setInt(1, id);
                meta.setString(2, "slot");
                meta.setString(3, "value-" + id);
                meta.addBatch();
            }
            permission.executeBatch();
            parent.executeBatch();
            meta.executeBatch();
        }
    }

    private static void seedStoredRole(Connection connection) throws SQLException {
        execute(connection, "INSERT INTO role (id, name, description, colorR, colorG, colorB) "
                + "VALUES (1, 'fixture', 'old', 1, 1, 1)");
        execute(connection, "UPDATE role SET prefix = 'old-prefix', suffix = 'old-suffix' WHERE id = 1");
        execute(connection, "INSERT INTO role_permissions (role, node) VALUES (1, 'old.permission')");
        execute(connection, "INSERT INTO role_parents (role, parent) VALUES (1, 'old-parent')");
        execute(connection, "INSERT INTO role_metadata (role, meta_key, meta_val) "
                + "VALUES (1, 'old-key', 'old-value')");
    }

    private static void createMetadataTrigger(Connection connection) throws SQLException {
        execute(connection, """
                CREATE TRIGGER reject_blocked_metadata BEFORE INSERT ON role_metadata
                WHEN NEW.meta_key = 'blocked'
                BEGIN SELECT RAISE(ABORT, 'fixture rejects metadata'); END
                """);
    }

    private static ExtendedRole role(int id) {
        ExtendedRole role = new ExtendedRole("role-" + id);
        role.setId(id);
        return role;
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int readInt(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery(sql)) {
            assertThat(row.next()).isTrue();
            return row.getInt(1);
        }
    }

    private static List<String> readStrings(Connection connection, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }
}
