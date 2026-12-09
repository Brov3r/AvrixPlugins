package io.github.brov3r.protegon.utils;

import com.avrix.api.utils.ChatMessageUtils;
import io.github.brov3r.protegon.enums.PunishType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Delivers one human-readable anti-cheat alert to the in-game admin chat.
 *
 * <p>Every alert is a single line that identifies the policy, the player, the network
 * identity, the suspicion, and the action taken. Player-controlled text is escaped so the
 * Avrix rich-text markup stays inert. Repeats of the same detection are throttled and the
 * suppressed count is reported with the next delivered alert.</p>
 */
public final class AdminAlert {
    private static final Logger LOGGER = LoggerFactory.getLogger(AdminAlert.class);
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String UNKNOWN = "unknown";
    private static final long THROTTLE_WINDOW_MILLIS = 10_000L;
    private static final long CLEANUP_INTERVAL_MILLIS = 60_000L;
    private static final int MAX_LINE_LENGTH = 500;
    private static final Throttle THROTTLE =
            new Throttle(THROTTLE_WINDOW_MILLIS, CLEANUP_INTERVAL_MILLIS);

    /**
     * Prevents instantiation of the static alert helper.
     *
     * @throws UnsupportedOperationException always
     */
    private AdminAlert() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Sends one alert for a detection that is tied to a player slot and connection.
     *
     * @param module     configuration section of the triggered policy
     * @param connection connection that triggered the policy, or {@code null}
     * @param player     player responsible for the detection, or {@code null}
     * @param suspicion  human-readable description of the suspicious activity
     * @param action     action taken: {@code none}, {@code logged}, {@code kicked}, or
     *                   {@code banned}
     */
    public static void send(
            String module,
            UdpConnection connection,
            IsoPlayer player,
            String suspicion,
            String action
    ) {
        deliver(module, connection, player, suspicion, action);
    }

    /**
     * Sends one alert when no trustworthy player slot is available.
     *
     * @param module     configuration section of the triggered policy
     * @param connection connection that triggered the policy, or {@code null}
     * @param suspicion  human-readable description of the suspicious activity
     * @param action     action taken: {@code none}, {@code logged}, {@code kicked}, or
     *                   {@code banned}
     */
    public static void send(
            String module,
            UdpConnection connection,
            String suspicion,
            String action
    ) {
        deliver(module, connection, null, suspicion, action);
    }

    /**
     * Sends one alert when neither a connection nor a player slot is available.
     *
     * @param module    configuration section of the triggered policy
     * @param suspicion human-readable description of the suspicious activity
     * @param action    action taken: {@code none}, {@code logged}, {@code kicked}, or
     *                  {@code banned}
     */
    public static void send(String module, String suspicion, String action) {
        deliver(module, null, null, suspicion, action);
    }

    /**
     * Maps a punishment mode to the action text used by the alert line.
     *
     * @param punishType configured or applied punishment mode
     * @return {@code none}, {@code logged}, {@code kicked}, or {@code banned}
     */
    public static String actionName(PunishType punishType) {
        if (punishType == null) {
            return "none";
        }

        return switch (punishType) {
            case LOGGING -> "logged";
            case KICK -> "kicked";
            case BAN -> "banned";
            case NOTHING -> "none";
            default -> "none";
        };
    }

    private static void deliver(
            String module,
            UdpConnection connection,
            IsoPlayer player,
            String suspicion,
            String action
    ) {
        try {
            long nowMillis = System.currentTimeMillis();
            String username = username(connection, player);
            Throttle.Decision decision = THROTTLE.decide(
                    throttleKey(module, username, suspicion), nowMillis);
            if (!decision.deliver()) {
                return;
            }

            String line = format(
                    LocalDateTime.now().format(TIMESTAMP_FORMAT),
                    module,
                    username,
                    ip(connection),
                    steamId(connection),
                    position(player),
                    ping(connection),
                    suspicion,
                    action
            );
            ChatMessageUtils.sendAdminMessage(appendSuppressed(line, decision.suppressed()));
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed to deliver a Protegon admin alert for '{}'", module, exception);
        }
    }

    static String format(
            String timestamp,
            String module,
            String username,
            String ip,
            String steamId,
            String position,
            Integer ping,
            String suspicion,
            String action
    ) {
        StringBuilder line = new StringBuilder(192);
        line.append("[Protegon] ").append(textOrUnknown(timestamp))
                .append(" | ").append(textOrUnknown(module))
                .append(" | ").append(escape(username))
                .append(" | IP ").append(textOrUnknown(ip))
                .append(" | SteamID ").append(textOrUnknown(steamId));

        if (position != null && !position.isBlank()) {
            line.append(" | pos ").append(position);
        }

        if (ping != null && ping >= 0) {
            line.append(" | ping ").append(ping);
        }

        line.append(" | suspicion: ").append(escape(suspicion))
                .append(" | action: ").append(textOrUnknown(action));
        return truncate(line.toString());
    }

    static String escape(String value) {
        if (value == null) {
            return UNKNOWN;
        }

        StringBuilder escaped = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '<') {
                escaped.append('\uFF1C');
            } else if (character == '>') {
                escaped.append('\uFF1E');
            } else if (Character.isISOControl(character)) {
                escaped.append(' ');
            } else {
                escaped.append(character);
            }
        }
        return escaped.toString();
    }

    static String steamId(long steamId) {
        return steamId == 0L ? UNKNOWN : Long.toUnsignedString(steamId);
    }

    static String appendSuppressed(String line, long suppressed) {
        if (suppressed <= 0L) {
            return line;
        }

        return truncate(line + " (+" + suppressed + " suppressed)");
    }

    static String throttleKey(String module, String username, String suspicion) {
        return textOrUnknown(module) + '\u0000'
                + textOrUnknown(username) + '\u0000'
                + normalizeSuspicion(suspicion);
    }

    private static String normalizeSuspicion(String suspicion) {
        return suspicion == null ? "" : suspicion.replaceAll("\\d+", "#");
    }

    private static String truncate(String line) {
        return line.length() <= MAX_LINE_LENGTH ? line : line.substring(0, MAX_LINE_LENGTH);
    }

    private static String username(UdpConnection connection, IsoPlayer player) {
        String playerName = player == null
                ? null
                : safe(player::getUsername, "player username");
        if (usable(playerName)) {
            return playerName;
        }

        String connectionName = connection == null
                ? null
                : safe(connection::getUserName, "connection username");
        return usable(connectionName) ? connectionName : UNKNOWN;
    }

    private static String ip(UdpConnection connection) {
        if (connection == null) {
            return UNKNOWN;
        }

        String ip = safe(connection::getIP, "connection IP");
        return usable(ip) ? ip.trim() : UNKNOWN;
    }

    private static String steamId(UdpConnection connection) {
        if (connection == null) {
            return UNKNOWN;
        }

        Long value = safe(connection::getSteamId, "connection SteamID");
        return value == null ? UNKNOWN : steamId(value);
    }

    private static String position(IsoPlayer player) {
        if (player == null) {
            return null;
        }

        return safe(
                () -> String.format(Locale.ROOT, "%.1f,%.1f,%.1f",
                        player.getX(), player.getY(), player.getZ()),
                "player position"
        );
    }

    private static Integer ping(UdpConnection connection) {
        if (connection == null) {
            return null;
        }

        return safe(connection::getLastPing, "connection ping");
    }

    private static boolean usable(String value) {
        return value != null && !value.isBlank();
    }

    private static String textOrUnknown(String value) {
        return usable(value) ? value.trim() : UNKNOWN;
    }

    private static <T> T safe(Supplier<T> supplier, String field) {
        try {
            return supplier.get();
        } catch (RuntimeException exception) {
            LOGGER.debug("Cannot read the alert field '{}'", field, exception);
            return null;
        }
    }

    /**
     * Per-key throttle for repeated alerts.
     *
     * <p>The first alert for a key is always delivered. Repeats inside the window are
     * counted, and the next delivered alert reports how many were suppressed. Suspicion
     * numbers are normalized so packet-rate counters do not create a new key per packet.</p>
     */
    static final class Throttle {
        private final long windowMillis;
        private final long cleanupIntervalMillis;
        private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
        private final AtomicLong lastCleanupAt = new AtomicLong();

        Throttle(long windowMillis, long cleanupIntervalMillis) {
            this.windowMillis = Math.max(0L, windowMillis);
            this.cleanupIntervalMillis = Math.max(1L, cleanupIntervalMillis);
        }

        Decision decide(String key, long nowMillis) {
            cleanupIfDue(nowMillis);
            if (key == null) {
                return new Decision(true, 0);
            }

            boolean[] delivered = new boolean[1];
            int[] suppressed = new int[1];
            entries.compute(key, (ignored, existing) -> {
                if (existing == null || nowMillis - existing.lastDeliveredAt >= windowMillis) {
                    delivered[0] = true;
                    suppressed[0] = existing == null ? 0 : existing.suppressed;
                    return new Entry(nowMillis);
                }

                existing.suppressed++;
                return existing;
            });
            return new Decision(delivered[0], suppressed[0]);
        }

        private void cleanupIfDue(long nowMillis) {
            long previous = lastCleanupAt.get();
            if (nowMillis - previous < cleanupIntervalMillis) {
                return;
            }

            if (!lastCleanupAt.compareAndSet(previous, nowMillis)) {
                return;
            }

            long cutoff = nowMillis - Math.max(cleanupIntervalMillis, windowMillis * 6L);
            entries.entrySet().removeIf(entry -> entry.getValue().lastDeliveredAt < cutoff);
        }

        /**
         * Result of one throttle decision.
         *
         * @param deliver    whether the alert must be delivered now
         * @param suppressed suppressed alerts since the previous delivery
         */
        record Decision(boolean deliver, int suppressed) {
        }

        private static final class Entry {
            private final long lastDeliveredAt;
            private int suppressed;

            private Entry(long lastDeliveredAt) {
                this.lastDeliveredAt = lastDeliveredAt;
            }
        }
    }
}
