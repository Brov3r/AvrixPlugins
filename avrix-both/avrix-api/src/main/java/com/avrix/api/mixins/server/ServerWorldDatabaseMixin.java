package com.avrix.api.mixins.server;

import com.avrix.api.database.DatabaseRuntime;
import com.avrix.api.permissions.DatabasePermissionsHelper;
import com.avrix.api.permissions.ExtendedRole;
import com.avrix.api.permissions.PermissionEvents;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.permissions.RoleDefinitionEvents;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.ZomboidFileSystem;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.network.GameServer;
import zombie.network.ServerWorldDatabase;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mixin for {@link ServerWorldDatabase} enabling SQLite persistence and startup loading
 * of all {@link ExtendedRole} and permissions configuration, and registering the world
 * database with {@link DatabaseRuntime} on a dedicated server.
 */
@Mixin(ServerWorldDatabase.class)
public class ServerWorldDatabaseMixin {
    @Unique
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerWorldDatabaseMixin.class);

    /**
     * Prevents instantiation of the mixin class.
     */
    private ServerWorldDatabaseMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Initializes extended role tables and loads persistent player state immediately after
     * {@link ServerWorldDatabase#create()} finishes and the SQLite connection is ready.
     * On a server the world database is also attached to {@link DatabaseRuntime} before any
     * permissions work, so a runtime registration failure never blocks permissions loading.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "create()V",
            at = @At("TAIL")
    )
    private void injectCreateSchema(CallbackInfo callback) {
        ServerWorldDatabase db = (ServerWorldDatabase) (Object) this;
        try {
            Connection conn = getConnection(db);

            if (GameServer.server && !GameServer.softReset && conn != null) {
                try {
                    if (!conn.isClosed()) {
                        DatabaseRuntime.serverReady(
                                Path.of(ZomboidFileSystem.instance.getCacheDir(), "db", GameServer.serverName + ".db"),
                                () -> Core.gameSaveWorld()
                        );
                    }
                } catch (SQLException | RuntimeException e) {
                    LOGGER.error("Failed to register the world database runtime", e);
                }
            }

            DatabasePermissionsHelper.initDatabaseSchema(conn);
            PermissionsManager.loadDatabasePlayerPermissions(conn);
            PermissionsManager.loadDatabaseTemporaryRoles(conn);
        } catch (Exception e) {
            LOGGER.error("Failed to initialize extended role schema", e);
        }
    }

    /**
     * Releases the permissions connection when the server closes its world database after saving roles.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "close()V", at = @At("RETURN"))
    private void injectClosePermissionsConnection(CallbackInfo callback) {
        PermissionsManager.shutdown();
    }

    /**
     * Confirms the whitelist update performed by the native role setter.
     *
     * @param statement statement that writes the whitelist role
     * @param original JDBC update operation
     * @param username account selected by the native setter
     * @param role role supplied to the native setter
     * @return the original affected row count
     */
    @WrapOperation(
            method = "setRole(Ljava/lang/String;Lzombie/characters/Role;)Ljava/lang/String;",
            at = @At(value = "INVOKE", target = "Ljava/sql/PreparedStatement;executeUpdate()I"),
            require = 1,
            allow = 1
    )
    private int observeRoleWrite(PreparedStatement statement, Operation<Integer> original,
                                 @Local(argsOnly = true) String username, @Local(argsOnly = true) Role role) {
        int updated = original.call(statement);
        PermissionEvents.recordNativeRoleWrite(statement, updated, username, role);
        return updated;
    }

    /**
     * Persists extended role data after the vanilla role save completes.
     *
     * @param role     saved role
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "saveRole(Lzombie/characters/Role;)V",
            at = @At("TAIL")
    )
    private void injectSaveRoleData(Role role, CallbackInfo callback) {
        ServerWorldDatabase db = (ServerWorldDatabase) (Object) this;
        try {
            if (role instanceof ExtendedRole
                    && !DatabasePermissionsHelper.saveCustomRoleData(getConnection(db), role)) {
                RoleDefinitionEvents.persistenceFailed();
            }
        } catch (Exception e) {
            RoleDefinitionEvents.persistenceFailed();
            LOGGER.error("Failed to save extended data for role '{}'", role.getName(), e);
        }
    }

    /**
     * Removes extended role data after the vanilla role removal completes.
     *
     * @param role               removed role
     * @param newRoleInsteadExist role that replaces the removed one
     * @param callback            injection callback provided by the mixin framework
     */
    @Inject(
            method = "removeRole(Lzombie/characters/Role;Lzombie/characters/Role;)V",
            at = @At("TAIL")
    )
    private void injectRemoveRoleData(Role role, Role newRoleInsteadExist, CallbackInfo callback) {
        if (role == null || role.getId() <= 0) {
            return;
        }
        ServerWorldDatabase db = (ServerWorldDatabase) (Object) this;
        try {
            Connection conn = DatabasePermissionsHelper.getConnection();
            if (conn == null) {
                conn = getConnection(db);
            }
            if (roleExists(conn, role.getId()) || !DatabasePermissionsHelper.deleteCustomRoleData(conn, role.getId())) {
                RoleDefinitionEvents.persistenceFailed();
            }
        } catch (Exception e) {
            RoleDefinitionEvents.persistenceFailed();
            LOGGER.error("Failed to clean up extended role data", e);
        }
    }

    /**
     * Loads extended data after the game has resolved the persisted role IDs.
     *
     * @param roles    roles loaded by the vanilla database code
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "loadRoles(Ljava/util/ArrayList;)V",
            at = @At("TAIL")
    )
    private void injectLoadExtendedRoles(ArrayList<Role> roles, CallbackInfo callback) {
        if (roles == null || roles.isEmpty()) {
            return;
        }

        ServerWorldDatabase db = (ServerWorldDatabase) (Object) this;
        try {
            loadPersistedExtendedRoles(getConnection(db), roles);
        } catch (Exception e) {
            RoleDefinitionEvents.persistenceFailed();
            LOGGER.error("Failed to load extended roles", e);
        }
    }

    /**
     * Extends persisted roles while leaving unsaved objects available for the native first save.
     * The native initializer resolves its final default references from this list after loading.
     * Already persisted replacements are loaded in one batch after the loop.
     *
     * @param conn active world database connection
     * @param roles role instances populated by the native loader
     * @throws SQLException if an invalid persisted default cannot be repaired
     */
    @Unique
    private static void loadPersistedExtendedRoles(Connection conn, ArrayList<Role> roles) throws SQLException {
        if (roles == Roles.getRoles() && roles.stream().anyMatch(role -> role.getId() > 0)) {
            repairUnassignedDefaults(conn);
        }
        DatabasePermissionsHelper.initDatabaseSchema(conn);

        List<ExtendedRole> persistedRoles = new ArrayList<>();
        List<Integer> persistedPositions = new ArrayList<>();
        for (int i = 0; i < roles.size(); i++) {
            Role standardRole = roles.get(i);
            // Roles.save assigns IDs to the list entries, then persists the separately held default references.
            if (standardRole.getId() <= 0 || standardRole instanceof ExtendedRole) {
                continue;
            }

            ExtendedRole extendedRole = new ExtendedRole(
                    standardRole.getName(),
                    standardRole.getDescription(),
                    standardRole.getColor()
            );
            extendedRole.setId(standardRole.getId());
            extendedRole.setPosition(standardRole.getPosition());

            // Preserve the native set, including the None sentinel filtered by addCapability.
            extendedRole.getCapabilities().addAll(standardRole.getCapabilities());

            if (standardRole.isReadOnly()) {
                extendedRole.setReadOnly();
            }

            persistedRoles.add(extendedRole);
            persistedPositions.add(i);
        }

        DatabasePermissionsHelper.loadCustomRoleDataBulk(conn, persistedRoles);

        for (int i = 0; i < persistedPositions.size(); i++) {
            roles.set(persistedPositions.get(i), persistedRoles.get(i));
        }
    }

    /**
     * Repairs unassigned default IDs left by an interrupted first startup, before the game resolves the slots.
     * Valid stored selections take precedence over the built-in references installed by {@link Roles#addStatic()}.
     *
     * @param conn active world database connection
     * @throws SQLException if the persisted defaults cannot be updated
     */
    @Unique
    private static void repairUnassignedDefaults(Connection conn) throws SQLException {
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

        try (PreparedStatement statement = conn.prepareStatement("""
                UPDATE defaultRoles AS pending
                SET role = COALESCE((
                    SELECT existing.role FROM defaultRoles AS existing
                    JOIN role AS saved ON saved.id = existing.role
                    WHERE existing.name = pending.name COLLATE NOCASE AND existing.role > 0
                    ORDER BY existing.rowid LIMIT 1
                ), ?)
                WHERE pending.name = ? COLLATE NOCASE AND pending.role = -1
                """)) {
            for (Map.Entry<String, Role> entry : defaults.entrySet()) {
                Role role = entry.getValue();
                if (role != null && role.getId() > 0) {
                    statement.setInt(1, role.getId());
                    statement.setString(2, entry.getKey());
                    statement.addBatch();
                }
            }
            statement.executeBatch();
        }
    }

    /**
     * Resolves the JDBC connection held by the given game database instance.
     *
     * @param db game database instance
     * @return active JDBC connection
     * @throws ReflectiveOperationException if the connection field cannot be read
     */
    @Unique
    private static Connection getConnection(ServerWorldDatabase db) throws ReflectiveOperationException {
        Field connField = ServerWorldDatabase.class.getDeclaredField("conn");
        connField.setAccessible(true);
        return (Connection) connField.get(db);
    }

    /**
     * Checks whether a role row still exists after the vanilla removal path.
     *
     * @param conn   active database connection
     * @param roleId role primary key
     * @return {@code true} if the role still exists
     * @throws SQLException if the lookup fails
     */
    @Unique
    private static boolean roleExists(Connection conn, int roleId) throws SQLException {
        try (PreparedStatement stat = conn.prepareStatement("SELECT 1 FROM role WHERE id = ?")) {
            stat.setInt(1, roleId);
            try (ResultSet rs = stat.executeQuery()) {
                return rs.next();
            }
        }
    }
}
