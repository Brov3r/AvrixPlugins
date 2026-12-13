package com.avrix.api.permissions;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Loads extended role data for many roles with a bounded number of SQL statements.
 *
 * <p>Roles are grouped by their positive numeric identifier and read in chunks of at most 256
 * identifiers, using four queries per chunk, one per table: {@code role}, {@code role_permissions},
 * {@code role_parents} and {@code role_metadata}. Identifiers are bound with placeholders, so no
 * Cartesian join is needed and every table serves a whole chunk in one round trip. Data is applied
 * to the roles only after all chunks are read.</p>
 *
 * <p>Inherited metadata depends on the order of parents and on the last write per metadata key, but
 * a chunk query does not preserve the row order of a single-role query. So a role identifier with
 * several non-blank parents or with duplicate case-insensitive metadata keys is read again from that
 * table only, with {@code WHERE role = ?}, once per identifier. All other identifiers keep the four
 * queries per chunk.</p>
 *
 * <p>SQL failures propagate to the caller, which can fall back to per-role loading; the caller holds
 * the permissions database lock.</p>
 */
final class RoleBatchLoader {

    private static final int CHUNK_SIZE = 256;

    private RoleBatchLoader() {
    }

    /**
     * Loads prefix, suffix, permissions, parents and metadata for every valid role in one batch.
     * Roles with a missing or non-positive identifier are skipped, and several role objects that
     * share one identifier receive the same data.
     *
     * @param connection connection owned by the caller, with the permissions lock already held
     * @param roles      roles to fill, read in the given order
     * @throws SQLException if one of the chunk or re-read queries fails
     */
    static void load(Connection connection, List<ExtendedRole> roles) throws SQLException {
        if (connection == null || roles == null || roles.isEmpty()) {
            return;
        }
        Map<Integer, List<ExtendedRole>> groups = groupByRoleId(roles);
        if (groups.isEmpty()) {
            return;
        }

        Map<Integer, RoleData> data = new HashMap<>();
        for (Integer roleId : groups.keySet()) {
            data.put(roleId, new RoleData());
        }
        List<Integer> ids = new ArrayList<>(groups.keySet());
        for (int start = 0; start < ids.size(); start += CHUNK_SIZE) {
            List<Integer> chunk = ids.subList(start, Math.min(start + CHUNK_SIZE, ids.size()));
            readChunk(connection, chunk, data);
        }
        for (Integer roleId : ids) {
            orderSensitive(connection, roleId, data.get(roleId));
        }

        for (Map.Entry<Integer, List<ExtendedRole>> group : groups.entrySet()) {
            RoleData roleData = data.get(group.getKey());
            for (ExtendedRole role : group.getValue()) {
                apply(role, roleData);
            }
        }
    }

    private static Map<Integer, List<ExtendedRole>> groupByRoleId(List<ExtendedRole> roles) {
        Map<Integer, List<ExtendedRole>> groups = new LinkedHashMap<>();
        for (ExtendedRole role : roles) {
            if (role == null || role.getId() <= 0) {
                continue;
            }
            groups.computeIfAbsent(role.getId(), id -> new ArrayList<>()).add(role);
        }
        return groups;
    }

    private static void readChunk(Connection connection, List<Integer> ids, Map<Integer, RoleData> data)
            throws SQLException {
        query(connection, "SELECT id, prefix, suffix FROM role WHERE id", ids, row -> {
            RoleData role = data.get(row.getInt("id"));
            if (role != null) {
                String prefix = row.getString("prefix");
                String suffix = row.getString("suffix");
                if (prefix != null) {
                    role.prefix = prefix;
                }
                if (suffix != null) {
                    role.suffix = suffix;
                }
            }
        });
        query(connection, "SELECT role, node FROM role_permissions WHERE role", ids, row -> {
            RoleData role = data.get(row.getInt("role"));
            String node = row.getString("node");
            if (role != null && node != null && !node.isBlank()) {
                role.permissions.add(node);
            }
        });
        query(connection, "SELECT role, parent FROM role_parents WHERE role", ids, row -> {
            RoleData role = data.get(row.getInt("role"));
            String parent = row.getString("parent");
            if (role != null && parent != null && !parent.isBlank()) {
                role.parents.add(parent);
            }
        });
        query(connection, "SELECT role, meta_key, meta_val FROM role_metadata WHERE role", ids, row -> {
            RoleData role = data.get(row.getInt("role"));
            String key = row.getString("meta_key");
            String value = row.getString("meta_val");
            if (role != null && key != null && value != null) {
                role.putMeta(key, value);
            }
        });
    }

    /**
     * Re-reads the tables whose meaning depends on the row order of a single role.
     *
     * @param connection connection owned by the caller
     * @param roleId     identifier of the role to re-read
     * @param role       accumulated data of that identifier
     * @throws SQLException if a re-read query fails
     */
    private static void orderSensitive(Connection connection, int roleId, RoleData role) throws SQLException {
        if (role.parents.size() > 1) {
            role.parents.clear();
            try (PreparedStatement stat = connection.prepareStatement(
                    "SELECT parent FROM role_parents WHERE role = ?")) {
                stat.setInt(1, roleId);
                try (ResultSet rows = stat.executeQuery()) {
                    while (rows.next()) {
                        String parent = rows.getString("parent");
                        if (parent != null && !parent.isBlank()) {
                            role.parents.add(parent);
                        }
                    }
                }
            }
        }
        if (role.duplicateMeta) {
            role.metadata.clear();
            try (PreparedStatement stat = connection.prepareStatement(
                    "SELECT meta_key, meta_val FROM role_metadata WHERE role = ?")) {
                stat.setInt(1, roleId);
                try (ResultSet rows = stat.executeQuery()) {
                    while (rows.next()) {
                        String key = rows.getString("meta_key");
                        String value = rows.getString("meta_val");
                        if (key != null && value != null) {
                            role.putMeta(key, value);
                        }
                    }
                }
            }
        }
    }

    private static void apply(ExtendedRole role, RoleData data) {
        role.clearPermissions();
        role.clearParents();
        role.clearMetadata();
        if (data.prefix != null) {
            role.setPrefix(data.prefix);
        }
        if (data.suffix != null) {
            role.setSuffix(data.suffix);
        }
        for (String permission : data.permissions) {
            role.addPermission(permission);
        }
        for (String parent : data.parents) {
            role.addParent(parent);
        }
        for (Map.Entry<String, String> entry : data.metadata.entrySet()) {
            role.setMeta(entry.getKey(), entry.getValue());
        }
    }

    private static void query(Connection connection, String sql, List<Integer> ids, RowHandler handler)
            throws SQLException {
        String statement = sql + " IN (" + placeholders(ids.size()) + ")";
        try (PreparedStatement stat = connection.prepareStatement(statement)) {
            for (int index = 0; index < ids.size(); index++) {
                stat.setInt(index + 1, ids.get(index));
            }
            try (ResultSet rows = stat.executeQuery()) {
                while (rows.next()) {
                    handler.handle(rows);
                }
            }
        }
    }

    private static String placeholders(int size) {
        return "?" + ",?".repeat(size - 1);
    }

    private static String normalizeKey(String key) {
        return key.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Accumulates the stored rows of one role identifier.
     */
    private static final class RoleData {

        private String prefix;
        private String suffix;
        private final Set<String> permissions = new LinkedHashSet<>();
        private final Set<String> parents = new LinkedHashSet<>();
        private final Map<String, String> metadata = new LinkedHashMap<>();
        private boolean duplicateMeta;

        private void putMeta(String key, String value) {
            if (metadata.put(normalizeKey(key), value) != null) {
                duplicateMeta = true;
            }
        }
    }

    /**
     * Consumes one row of a chunk query.
     */
    @FunctionalInterface
    private interface RowHandler {

        /**
         * Consumes the current row.
         *
         * @param row result set positioned at the row to consume
         * @throws SQLException if reading a column fails
         */
        void handle(ResultSet row) throws SQLException;
    }
}
