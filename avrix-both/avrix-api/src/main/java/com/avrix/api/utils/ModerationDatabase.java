package com.avrix.api.utils;

import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.network.ServerWorldDatabase;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class ModerationDatabase {

    private ModerationDatabase() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static Connection connection() throws SQLException {
        if (ServerWorldDatabase.instance == null) {
            throw new SQLException("Server database is not available");
        }
        try {
            // PZ does not expose scoped bind/delete operations or its open JDBC connection.
            Field field = ServerWorldDatabase.class.getDeclaredField("conn");
            field.setAccessible(true);
            Connection connection = (Connection) field.get(ServerWorldDatabase.instance);
            if (connection == null || connection.isClosed()) {
                throw new SQLException("Server database is not open");
            }
            return connection;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            throw new SQLException("Could not access the server database", ex);
        }
    }

    static Account findAccount(Connection connection, String username) throws SQLException {
        String sql = "SELECT id, username, role FROM whitelist WHERE LOWER(username) = LOWER(?) AND world = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            statement.setString(2, Core.gameSaveWorld);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                Account account = new Account(rows.getInt("id"), rows.getString("username"), rows.getInt("role"));
                if (rows.next()) {
                    throw new SQLException("More than one account matches the username");
                }
                return account;
            }
        }
    }

    static boolean hasProtectedSteamAccount(Connection connection, String steamId) throws SQLException {
        String sql = "SELECT role FROM whitelist WHERE world = ? AND (steamid = ? OR ownerid = ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, Core.gameSaveWorld);
            statement.setString(2, steamId);
            statement.setString(3, steamId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Role role = Roles.getRoleById(rows.getInt("role"));
                    if (role == null || ModerationActionUtils.isProtectedFromBan(role)) {
                        return true;
                    }
                }
                return false;
            }
        }
    }

    static boolean changeRole(Connection connection, Account account, Role role) throws SQLException {
        String sql = "UPDATE whitelist SET role = ? WHERE id = ? AND username = ? AND world = ? AND role = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, role.getId());
            statement.setInt(2, account.id());
            statement.setString(3, account.username());
            statement.setString(4, Core.gameSaveWorld);
            statement.setInt(5, account.roleId());
            return statement.executeUpdate() == 1;
        }
    }

    static boolean changeSteamBan(Connection connection, String steamId, String reason, boolean ban)
            throws SQLException {
        if (ban) {
            return update(connection, "INSERT INTO bannedid (steamid, reason) SELECT ?, ? "
                    + "WHERE NOT EXISTS (SELECT 1 FROM bannedid WHERE steamid = ?)", steamId, reason, steamId);
        }
        return update(connection, "DELETE FROM bannedid WHERE steamid = ?", steamId);
    }

    static boolean addIpBan(Connection connection, String ip, String username, String reason) throws SQLException {
        return update(connection, "INSERT INTO bannedip (ip, username, reason) SELECT ?, ?, ? "
                + "WHERE NOT EXISTS (SELECT 1 FROM bannedip WHERE ip = ? AND username = ?)",
                ip, username, reason, ip, username);
    }

    static boolean removeIpBan(Connection connection, String ip) throws SQLException {
        String identity = ModerationActionUtils.canonicalIp(ip);
        if (identity == null) {
            return false;
        }
        String addressOnly = "(username = '' OR username IS NULL)";
        List<String> storedAddresses = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT DISTINCT ip FROM bannedip WHERE " + addressOnly);
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                String stored = rows.getString("ip");
                if (identity.equals(ModerationActionUtils.canonicalIp(stored))) {
                    storedAddresses.add(stored);
                }
            }
        }
        if (storedAddresses.isEmpty()) {
            return false;
        }
        // Delete the exact spellings in one statement, keeping account-associated rows at the same address.
        String parameters = String.join(", ", Collections.nCopies(storedAddresses.size(), "?"));
        return update(connection, "DELETE FROM bannedip WHERE " + addressOnly + " AND ip IN (" + parameters + ")",
                storedAddresses.toArray(String[]::new));
    }

    static boolean removeAccountIpBans(Connection connection, String username) throws SQLException {
        if (username == null || username.isBlank()) {
            return false;
        }
        // Match the same ASCII case variants as the vanilla whitelist lookup.
        return update(connection, "DELETE FROM bannedip WHERE LOWER(username) = LOWER(?)", username);
    }

    private static boolean update(Connection connection, String sql, String... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) {
                statement.setString(index + 1, values[index]);
            }
            return statement.executeUpdate() > 0;
        }
    }

    record Account(int id, String username, int roleId) {
    }
}
