package com.avrix.api.permissions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Immutable context values supplied with permission and role events.
 */
public final class PermissionEvents {
    private static final ThreadLocal<NativeRoleWrite> NATIVE_ROLE_WRITE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> PROGRAMMATIC_ROLE_WRITE = new ThreadLocal<>();

    private PermissionEvents() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Identifies the operation that requested a change.
     */
    public enum Source {
        /** A call through the Avrix permissions API. */
        API,
        /** An operation performed by the game's permission or role code. */
        VANILLA,
        /** Application or reconciliation of the YAML configuration. */
        YAML,
        /** Automatic handling of an expired grant or role assignment. */
        EXPIRY,
        /** Initialization of the server role registry. */
        STARTUP
    }

    /**
     * Describes why the effective state changed.
     */
    public enum Reason {
        /** A role was assigned without a temporary grant. */
        ASSIGNED,
        /** A new temporary assignment or permission was granted. */
        TEMPORARY_GRANTED,
        /** An existing assignment or grant was replaced with a temporary one. */
        TEMPORARY_REPLACED,
        /** A permanent role assignment superseded a temporary one. */
        TEMPORARY_CLEARED,
        /** A temporary assignment or permission reached its deadline. */
        EXPIRED,
        /** A direct permanent permission was granted. */
        GRANTED,
        /** A direct permission was replaced with a permanent grant. */
        REPLACED,
        /** A direct permission was explicitly revoked. */
        REVOKED,
        /** A permission was removed by clearing the player's direct grants. */
        CLEARED,
        /** A configured role was applied during login. */
        LOGIN,
        /** The startup permissions configuration was applied. */
        CONFIG_LOADED,
        /** The permissions configuration was reapplied. */
        CONFIG_RELOADED,
        /** A role definition was added to the registry. */
        ROLE_CREATED,
        /** A role definition was saved. */
        ROLE_SAVED,
        /** A role definition was removed from the registry. */
        ROLE_REMOVED,
        /** A role definition was edited through a native operation. */
        ROLE_EDITED,
        /** The order of roles in the registry changed. */
        ROLES_REORDERED,
        /** A default role mapping changed. */
        DEFAULT_ROLE_CHANGED,
        /** The role registry was loaded during startup. */
        ROLES_LOADED
    }

    /**
     * Reports what is known about persistence of the change.
     */
    public enum Persistence {
        /** The database write was confirmed. */
        PERSISTED,
        /** The change is applied in memory only. */
        RUNTIME_ONLY,
        /** Persistence was not confirmed. */
        UNKNOWN
    }

    /**
     * Describes a change to an identified player's effective role.
     *
     * @param source       operation that requested the change
     * @param reason       reason for the change
     * @param identifier   normalized username or SteamID64 identifying the assignment
     * @param actor        vanilla administrator name when supplied, otherwise {@code null}
     * @param previousRole previous role name, or {@code null} if there was no role
     * @param newRole      applied role name
     * @param expiration   deadline of the relevant temporary assignment, or {@code null}
     * @param fallbackRole configured fallback of the relevant temporary assignment, or {@code null}
     * @param persistence  what is known about saving the assignment
     */
    public record PlayerRoleChange(Source source, Reason reason, String identifier, String actor,
                                   String previousRole, String newRole, Instant expiration, String fallbackRole,
                                   Persistence persistence) {
    }

    /**
     * Describes a change to a direct permission node for one identifier.
     *
     * @param source      operation that requested the change
     * @param reason      reason for the change
     * @param identifier  normalized username or SteamID64
     * @param previous    previous permission record, or {@code null} for a new grant
     * @param current     resulting permission record, or {@code null} after removal
     * @param persistence what is known about saving the change
     */
    public record PermissionChange(Source source, Reason reason, String identifier, PlayerPermission previous,
                                   PlayerPermission current, Persistence persistence) {
    }

    /**
     * Summarizes one completed operation on the role registry.
     *
     * @param source      operation that requested the change
     * @param reason      reason for the change
     * @param added       names registered by the operation
     * @param updated     names whose definition or default role mapping changed
     * @param removed     names removed by the operation
     * @param persistence what is known about saving the registry change
     */
    public record RoleDefinitionsChange(Source source, Reason reason, Set<String> added, Set<String> updated,
                                        Set<String> removed, Persistence persistence) {
        /**
         * Creates a summary with immutable snapshots of the supplied role names.
         *
         * @param source      operation that requested the change
         * @param reason      reason for the change
         * @param added       names registered by the operation
         * @param updated     names whose definition or default role mapping changed
         * @param removed     names removed by the operation
         * @param persistence what is known about saving the registry change
         * @throws NullPointerException if a role name set or one of its names is null
         */
        public RoleDefinitionsChange {
            added = Set.copyOf(added);
            updated = Set.copyOf(updated);
            removed = Set.copyOf(removed);
        }
    }

    static void publishRoleAssignment(IsoPlayer player, Role previous, Role current, Source source, Reason reason,
                                      String identifier, String actor, TemporaryRoleEntry temporary,
                                      Persistence persistence) {
        if (player == null || current == null || !EventManager.hasListeners(AvrixEvents.PLAYER_ROLE_ASSIGNED)) {
            return;
        }
        String oldName = previous == null ? null : previous.getName();
        String newName = current.getName();
        if (newName.equalsIgnoreCase(oldName)) {
            return;
        }
        EventManager.publish(AvrixEvents.PLAYER_ROLE_ASSIGNED, player, previous, current,
                new PlayerRoleChange(source, reason, PermissionsManager.normalizeIdentifier(identifier), actor,
                        oldName, newName, temporary == null ? null : temporary.expiration(),
                        temporary == null ? null : temporary.fallbackRole(), persistence));
    }

    static void publishGrant(String identifier, String node, PlayerPermission previous, PlayerPermission current,
                             Source source, Reason reason, Persistence persistence) {
        if (EventManager.hasListeners(AvrixEvents.PERMISSION_GRANTED)) {
            EventManager.publish(AvrixEvents.PERMISSION_GRANTED, identifier, node, current.expiration(),
                    new PermissionChange(source, reason, PermissionsManager.normalizeIdentifier(identifier), previous,
                            current, persistence));
        }
    }

    static void publishRevocation(String identifier, String node, PlayerPermission previous, Source source,
                                   Reason reason, Persistence persistence) {
        if (EventManager.hasListeners(AvrixEvents.PERMISSION_REVOKED)) {
            EventManager.publish(AvrixEvents.PERMISSION_REVOKED, identifier, node,
                    new PermissionChange(source, reason, PermissionsManager.normalizeIdentifier(identifier), previous,
                            null, persistence));
        }
    }

    static Persistence persistence(Connection connection) {
        if (connection == null) {
            return Persistence.RUNTIME_ONLY;
        }
        try {
            return connection.getAutoCommit() ? Persistence.PERSISTED : Persistence.UNKNOWN;
        } catch (SQLException ex) {
            return Persistence.UNKNOWN;
        }
    }

    static <T> T applyProgrammaticRoleUpdate(RoleUpdate<T> update) throws SQLException {
        Boolean previous = PROGRAMMATIC_ROLE_WRITE.get();
        PROGRAMMATIC_ROLE_WRITE.set(Boolean.TRUE);
        try {
            return update.apply();
        } finally {
            if (previous == null) {
                PROGRAMMATIC_ROLE_WRITE.remove();
            } else {
                PROGRAMMATIC_ROLE_WRITE.set(previous);
            }
        }
    }

    /**
     * Observes a vanilla online role assignment from its live mutation through its SQLite write.
     *
     * @param player online target, or {@code null} for an offline account
     * @param actor  name supplied by the vanilla caller
     * @param change original game operation
     * @return the result of the original game operation
     */
    public static String observeNativeAssignment(IsoPlayer player, String actor, Supplier<String> change) {
        if (player == null || Boolean.TRUE.equals(PROGRAMMATIC_ROLE_WRITE.get())
                || !EventManager.hasListeners(AvrixEvents.PLAYER_ROLE_ASSIGNED)) {
            return change.get();
        }
        Role previous = player.getRole();
        NativeRoleWrite parent = NATIVE_ROLE_WRITE.get();
        NativeRoleWrite write = new NativeRoleWrite();
        NATIVE_ROLE_WRITE.set(write);
        String result;
        try {
            result = change.get();
        } finally {
            if (parent == null) {
                NATIVE_ROLE_WRITE.remove();
            } else {
                NATIVE_ROLE_WRITE.set(parent);
            }
        }
        Role current = player.getRole();
        if (write.committed && current != null && Objects.equals(write.roleName, current.getName())
                && Objects.equals(write.username, player.getUsername())) {
            Reason reason = RoleDefinitionEvents.isRemovingRole() ? Reason.ROLE_REMOVED : Reason.ASSIGNED;
            publishRoleAssignment(player, previous, current, RoleDefinitionEvents.currentSource(), reason,
                    player.getUsername(), actor, null, Persistence.PERSISTED);
        }
        return result;
    }

    /**
     * Records the result of the whitelist update inside a vanilla role assignment.
     *
     * @param statement statement that updated the whitelist
     * @param updated   number of affected rows
     * @param username  username supplied to the database setter
     * @param role      role supplied to the database setter
     */
    public static void recordNativeRoleWrite(PreparedStatement statement, int updated, String username, Role role) {
        NativeRoleWrite write = NATIVE_ROLE_WRITE.get();
        if (write == null || Boolean.TRUE.equals(PROGRAMMATIC_ROLE_WRITE.get()) || updated <= 0) {
            return;
        }
        try {
            write.committed = persistence(statement.getConnection()) == Persistence.PERSISTED;
            write.username = username;
            write.roleName = role.getName();
        } catch (SQLException ex) {
            write.committed = false;
        }
    }

    @FunctionalInterface
    interface RoleUpdate<T> {
        T apply() throws SQLException;
    }

    private static final class NativeRoleWrite {
        private boolean committed;
        private String username;
        private String roleName;
    }
}
