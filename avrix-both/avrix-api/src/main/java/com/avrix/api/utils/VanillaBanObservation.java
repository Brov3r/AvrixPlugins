package com.avrix.api.utils;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.utils.ModerationEvent.Target;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteUpdateListener;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.network.GameServer;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Runtime bridge that observes manual vanilla ban commands and admin actions.
 * <p>
 * A change is reported only when the database update listener confirms a matching write by the
 * calling thread and the recorded primary target state moves in the expected direction, so nested
 * calls and unrelated rows do not produce extra notifications.
 */
public final class VanillaBanObservation {

    private static final Logger LOGGER = LoggerFactory.getLogger(VanillaBanObservation.class);

    private VanillaBanObservation() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Runs a native ban operation and publishes one moderation event if its primary target state changes.
     * <p>
     * When the server is not running or nobody listens to the relevant event, the operation runs
     * without observation. Otherwise the observed primary target state is compared around the call
     * and a short-lived SQLite update listener confirms a matching write by the calling thread.
     * A notification is queued only on normal return when a ban increased the recorded count or an
     * unban decreased it. The native result and any exception thrown by the operation are preserved.
     *
     * @param target    kind of primary identifier affected by the operation
     * @param value     exact identifier stored in the primary ban records
     * @param ban       {@code true} for a ban, {@code false} for an unban
     * @param operation native operation to invoke exactly once
     * @return result returned by the operation unchanged
     * @throws NullPointerException if {@code operation} is {@code null}
     */
    public static String observe(Target target, String value, boolean ban, Supplier<String> operation) {
        Objects.requireNonNull(operation, "operation");
        String eventName = ban ? AvrixEvents.PLAYER_BANNED : AvrixEvents.PLAYER_UNBANNED;
        if (!GameServer.server || !EventManager.hasListeners(eventName)) {
            return operation.get();
        }
        SQLiteConnection connection;
        long before;
        try {
            connection = ModerationDatabase.connection().unwrap(SQLiteConnection.class);
            before = count(connection, target, value);
        } catch (SQLException | RuntimeException | LinkageError exception) {
            LOGGER.warn("Could not observe vanilla ban state for {}", target, exception);
            return operation.get();
        }
        if (before < 0) {
            return operation.get();
        }
        Thread owner = Thread.currentThread();
        AtomicBoolean changed = new AtomicBoolean();
        SQLiteUpdateListener listener = (type, database, table, rowId) -> {
            if (Thread.currentThread() == owner && matchesWrite(target, ban, type, table)) {
                changed.set(true);
            }
        };
        try {
            try {
                connection.addUpdateListener(listener);
            } catch (RuntimeException | LinkageError exception) {
                LOGGER.warn("Could not attach vanilla ban write listener", exception);
            }
            String result = operation.get();
            if (!changed.get()) {
                return result;
            }
            long after;
            try {
                after = count(connection, target, value);
            } catch (SQLException | RuntimeException | LinkageError exception) {
                LOGGER.warn("Could not observe vanilla ban state for {}", target, exception);
                return result;
            }
            if (after >= 0 && (ban ? after > before : after < before)) {
                ModerationEventDispatch.ban(target, value, ban, null);
            }
            return result;
        } finally {
            try {
                connection.removeUpdateListener(listener);
            } catch (RuntimeException | LinkageError exception) {
                LOGGER.warn("Could not detach vanilla ban write listener", exception);
            }
        }
    }

    private static boolean matchesWrite(Target target, boolean ban, SQLiteUpdateListener.Type type, String table) {
        if (target == Target.USERNAME) {
            return "whitelist".equals(table)
                    && (type == SQLiteUpdateListener.Type.INSERT || type == SQLiteUpdateListener.Type.UPDATE);
        }
        boolean tableMatches = switch (target) {
            case USERNAME -> false;
            case IP, ACCOUNT_IP -> "bannedip".equals(table);
            case STEAM_ID -> "bannedid".equals(table);
        };
        return tableMatches
                && (ban ? type == SQLiteUpdateListener.Type.INSERT : type == SQLiteUpdateListener.Type.DELETE);
    }

    private static long count(SQLiteConnection connection, Target target, String value) throws SQLException {
        String sql = switch (target) {
            case USERNAME -> "SELECT COUNT(*) FROM whitelist WHERE username = ? AND world = ? AND role = ?";
            case IP -> "SELECT COUNT(*) FROM bannedip WHERE ip = ?";
            case STEAM_ID -> "SELECT COUNT(*) FROM bannedid WHERE steamid = ?";
            case ACCOUNT_IP -> "SELECT COUNT(*) FROM bannedip WHERE username = ?";
        };
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            if (target == Target.USERNAME) {
                statement.setString(2, Core.gameSaveWorld());
                statement.setInt(3, Roles.getDefaultForBanned().getId());
            }
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : -1;
            }
        }
    }
}
