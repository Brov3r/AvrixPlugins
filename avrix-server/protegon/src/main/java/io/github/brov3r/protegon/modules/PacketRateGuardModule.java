package io.github.brov3r.protegon.modules;

import io.github.brov3r.protegon.Main;
import io.github.brov3r.protegon.enums.PunishType;
import io.github.brov3r.protegon.utils.AdminAlert;
import io.github.brov3r.protegon.utils.ModuleUtils;
import io.github.brov3r.protegon.utils.PermissionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Enforces a server-side token-bucket limit on incoming packets.
 *
 * <p>Vanilla enforces its own per-type packet limits; this policy complements them with a
 * global bucket per connection plus optional per-type buckets. Excess packets are dropped
 * when configured, violations are counted in a sliding window, and repeated violations can
 * escalate to the configured kick or ban. Buckets advance using the packet arrival
 * timestamp supplied by the game, clamped per connection to a non-decreasing value, so a
 * delayed game tick does not make earlier packets look like an instantaneous burst. Login,
 * loading, checksum, and time-sync packets are never blocked.</p>
 */
public class PacketRateGuardModule extends Module {
    private static final Logger LOGGER = LoggerFactory.getLogger(PacketRateGuardModule.class);
    private static final String CONFIG_SECTION = "packetRateGuard";
    private static final int DEFAULT_GLOBAL_PER_SECOND = 400;
    private static final int DEFAULT_GLOBAL_BURST = 800;
    private static final int DEFAULT_VIOLATIONS_BEFORE_PUNISH = 5;
    private static final int DEFAULT_VIOLATION_WINDOW_SECONDS = 10;
    private static final long LOG_THROTTLE_MILLIS = 1000L;
    private static final long EXEMPTION_CACHE_MILLIS = 1000L;
    private static final String MODULE_BYPASS_PERMISSION =
            PermissionUtils.moduleBypassPermission(CONFIG_SECTION);
    private static final Map<String, String> OVERRIDE_ALIASES = Map.of(
            "InvMngReqItem", "InventoryRequestItem",
            "InvMngRemoveItem", "InventoryRemoveItem",
            "InvMngUpdateItem", "InventoryUpdateItem"
    );

    private static final Set<String> EXEMPT_PACKET_TYPES = Set.of(
            "Login",
            "LoginQueueRequest",
            "LoginQueueDone",
            "ConnectCoop",
            "Checksum",
            "GoogleAuth",
            "GoogleAuthKey",
            "GoogleAuthRequest",
            "PlayerConnect",
            "CreatePlayer",
            "RequestData",
            "PlayerDataRequest",
            "PlayerUpdateReliable",
            "PlayerUpdateUnreliable",
            "LoadPlayerProfile",
            "ConnectedPlayer",
            "ConnectedCoop",
            "Ping",
            "TimeSync"
    );

    private static volatile PacketRateGuardModule active;
    private final ExemptionCache<UdpConnection> exemptionCache = new ExemptionCache<>();
    private final Map<UdpConnection, Long> arrivalFloors = new WeakHashMap<>();
    private PacketRateGuardPolicy<UdpConnection> policy;

    /**
     * Creates the packet rate policy descriptor.
     */
    public PacketRateGuardModule() {
        super(CONFIG_SECTION, "Packet Rate Guard",
                "Server-side per-connection and per-type packet rate limiting");
    }

    /**
     * Builds the limiter from the current configuration and makes it reachable from the mixin.
     */
    @Override
    public void onEnable() {
        policy = createPolicy();
        synchronized (arrivalFloors) {
            arrivalFloors.clear();
        }
        active = this;
    }

    /**
     * Makes this policy unreachable when it is disabled or shut down.
     */
    @Override
    public void onDisable() {
        if (active == this) {
            active = null;
        }
        policy = null;
        exemptionCache.clear();
        synchronized (arrivalFloors) {
            arrivalFloors.clear();
        }
    }

    /**
     * Checks whether the pending packet must be cancelled by the packet rate guard.
     *
     * <p>Missing inputs, a disabled module, and any unexpected runtime failure fail open so
     * vanilla keeps processing the packet. This overload uses the current monotonic clock
     * and remains available for callers outside the packet hook.</p>
     *
     * @param connection connection that sent the packet
     * @param packetType native packet type
     * @return {@code true} when the packet must not be processed
     */
    public static boolean shouldCancel(
            UdpConnection connection,
            PacketTypes.PacketType packetType
    ) {
        return shouldCancel(connection, packetType,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    /**
     * Checks whether the pending packet must be cancelled by the packet rate guard.
     *
     * <p>Missing inputs, a disabled module, and any unexpected runtime failure fail open so
     * vanilla keeps processing the packet. This method runs at the head of
     * {@code PacketTypes.PacketType#onServerPacket} and uses the packet arrival timestamp
     * supplied by the game instead of the processing time.</p>
     *
     * @param connection    connection that sent the packet
     * @param packetType    native packet type
     * @param arrivalTimeMs packet arrival time in monotonic milliseconds
     * @return {@code true} when the packet must not be processed
     */
    public static boolean shouldCancel(
            UdpConnection connection,
            PacketTypes.PacketType packetType,
            long arrivalTimeMs
    ) {
        if (connection == null || packetType == null) {
            return false;
        }

        PacketRateGuardModule module = active;
        if (module == null || !module.isEnabled()) {
            return false;
        }

        try {
            return module.evaluate(connection, packetType, arrivalTimeMs);
        } catch (RuntimeException exception) {
            LOGGER.warn("Packet rate guard failed for '{}'; allowing the packet",
                    safeUserName(connection), exception);
            return false;
        }
    }

    /**
     * Checks whether a packet type is exempt from rate limiting.
     *
     * @param packetTypeName exact {@link PacketTypes.PacketType} enum name
     * @return {@code true} for login, loading, checksum, ping, and time-sync packets
     */
    public static boolean isExemptPacketType(String packetTypeName) {
        return packetTypeName != null && EXEMPT_PACKET_TYPES.contains(packetTypeName);
    }

    private boolean evaluate(
            UdpConnection connection,
            PacketTypes.PacketType packetType,
            long arrivalTimeMs
    ) {
        PacketRateGuardPolicy<UdpConnection> current = policy;
        if (current == null) {
            return false;
        }

        String typeName = packetType.name();
        if (isExemptPacketType(typeName)) {
            return false;
        }

        long now = normalizeArrivalTime(connection, arrivalTimeMs);
        boolean exempt = exemptionCache.get(
                connection,
                now,
                EXEMPTION_CACHE_MILLIS,
                () -> ModuleUtils.isExempt(getConfigName(), MODULE_BYPASS_PERMISSION, connection)
        );
        PacketRateGuardPolicy.Outcome outcome = current.evaluate(
                connection, typeName, now, exempt);
        if (!outcome.isViolation()) {
            return false;
        }

        int punishType = configuredPunishType();
        boolean punish = outcome.isPunish() && punishType >= PunishType.KICK.ordinal();
        String suspicion = rateSuspicion(typeName, current.limitDescription(typeName));
        logViolation(current, connection, typeName, outcome, now, punishType, punish);
        if (punish) {
            punishPlayer(connection, typeName, suspicion);
        } else {
            AdminAlert.send(
                    getConfigName(),
                    connection,
                    suspicion,
                    AdminAlert.actionName(unpunishedAction(punishType))
            );
        }

        return outcome.isDrop();
    }

    private long normalizeArrivalTime(UdpConnection connection, long arrivalTimeMs) {
        synchronized (arrivalFloors) {
            Long previous = arrivalFloors.get(connection);
            long normalized = previous == null
                    ? arrivalTimeMs
                    : monotonicArrivalTime(previous, arrivalTimeMs);
            arrivalFloors.put(connection, normalized);
            return normalized;
        }
    }

    static long monotonicArrivalTime(long previousArrivalMs, long arrivalTimeMs) {
        return Math.max(previousArrivalMs, arrivalTimeMs);
    }

    static String rateSuspicion(String typeName, String limitDescription) {
        return "packet rate on " + typeName + " exceeded " + limitDescription;
    }

    private static PunishType unpunishedAction(int punishType) {
        return punishType == PunishType.LOGGING.ordinal()
                ? PunishType.LOGGING
                : PunishType.NOTHING;
    }

    private static void logViolation(
            PacketRateGuardPolicy<UdpConnection> policy,
            UdpConnection connection,
            String typeName,
            PacketRateGuardPolicy.Outcome outcome,
            long now,
            int punishType,
            boolean punish
    ) {
        if (!policy.shouldLog(connection, now, LOG_THROTTLE_MILLIS)) {
            return;
        }

        String username = safeUserName(connection);
        if (punish) {
            LOGGER.warn("Packet rate limit exceeded by '{}' on {}; applying {}",
                    username, typeName, PunishType.values()[punishType]);
        } else {
            LOGGER.debug("Packet rate limit exceeded by '{}' on {} ({})",
                    username, typeName, outcome);
        }
    }

    private void punishPlayer(UdpConnection connection, String typeName, String suspicion) {
        IsoPlayer player = primaryPlayer(connection);
        if (player == null) {
            LOGGER.debug("Packet rate limit exceeded by '{}' on {}, but no player is available yet",
                    safeUserName(connection), typeName);
            AdminAlert.send(
                    getConfigName(),
                    connection,
                    suspicion,
                    AdminAlert.actionName(PunishType.NOTHING)
            );
            return;
        }

        int applied = ModuleUtils.punishPlayer(getConfigName(), connection, player, suspicion);
        if (applied == PunishType.NOTHING.ordinal()) {
            LOGGER.debug("Packet rate punishment was not applied to '{}'", player.getUsername());
        }
    }

    private static PacketRateGuardPolicy<UdpConnection> createPolicy() {
        ConfigurationNode section = Main.getConfig().node(CONFIG_SECTION);
        int globalPerSecond = section.node("globalPerSecond").getInt(DEFAULT_GLOBAL_PER_SECOND);
        int globalBurst = section.node("globalBurst").getInt(DEFAULT_GLOBAL_BURST);
        boolean blockOnExceed = section.node("blockOnExceed").getBoolean(true);
        int violationsBeforePunish = section.node("violationsBeforePunish")
                .getInt(DEFAULT_VIOLATIONS_BEFORE_PUNISH);
        int violationWindowSeconds = section.node("violationWindowSeconds")
                .getInt(DEFAULT_VIOLATION_WINDOW_SECONDS);

        Map<String, Integer> configuredOverrides = new HashMap<>();
        ConfigurationNode overridesNode = section.node("overrides");
        for (Map.Entry<Object, ? extends ConfigurationNode> entry
                : overridesNode.childrenMap().entrySet()) {
            String name = String.valueOf(entry.getKey());
            configuredOverrides.put(name, entry.getValue().getInt(0));
        }
        Map<String, Integer> overrides = resolveOverrides(configuredOverrides);

        return new PacketRateGuardPolicy<>(
                globalPerSecond,
                globalBurst,
                blockOnExceed,
                violationsBeforePunish,
                violationWindowSeconds,
                overrides
        );
    }

    /**
     * Resolves configured per-type overrides and migrates legacy packet type names.
     *
     * <p>Legacy names are mapped only when the current key is absent from the user config.
     * An explicitly configured current key always takes priority over its legacy alias,
     * even when its value is non-positive and therefore ignored.</p>
     *
     * @param configured raw override values keyed by configured packet type name
     * @return sanitized overrides keyed by current packet type names
     */
    static Map<String, Integer> resolveOverrides(Map<String, Integer> configured) {
        if (configured == null || configured.isEmpty()) {
            return Map.of();
        }

        Map<String, Integer> resolved = new HashMap<>();
        for (Map.Entry<String, Integer> entry : configured.entrySet()) {
            String name = entry.getKey();
            Integer value = entry.getValue();
            if (name == null || name.isBlank() || value == null || value <= 0) {
                continue;
            }
            if (!OVERRIDE_ALIASES.containsKey(name)) {
                resolved.put(name, value);
            }
        }

        for (Map.Entry<String, String> alias : OVERRIDE_ALIASES.entrySet()) {
            if (configured.containsKey(alias.getValue())) {
                continue;
            }
            Integer legacyValue = configured.get(alias.getKey());
            if (legacyValue != null && legacyValue > 0) {
                resolved.put(alias.getValue(), legacyValue);
            }
        }
        return Map.copyOf(resolved);
    }

    private static IsoPlayer primaryPlayer(UdpConnection connection) {
        String primaryName = connection.getUserName();
        if (primaryName == null || primaryName.isBlank() || connection.players == null) {
            return null;
        }

        for (IsoPlayer player : connection.players) {
            if (player != null && primaryName.equals(player.getUsername())) {
                return player;
            }
        }
        return null;
    }

    private static String safeUserName(UdpConnection connection) {
        if (connection == null) {
            return "unknown";
        }

        try {
            String username = connection.getUserName();
            return username == null || username.isBlank() ? "unknown" : username;
        } catch (RuntimeException exception) {
            return "unknown";
        }
    }

    private int configuredPunishType() {
        int configured = Main.getConfig()
                .node(getConfigName(), "punishType")
                .getInt(PunishType.NOTHING.ordinal());
        return Math.max(
                PunishType.NOTHING.ordinal(),
                Math.min(PunishType.BAN.ordinal(), configured)
        );
    }

    /**
     * Short-lived per-connection cache for exemption decisions.
     *
     * <p>Permission lookups and bypass-list deserialization are relatively expensive and
     * would otherwise run for every packet. Keys are held weakly so state for closed
     * connections is released automatically.</p>
     *
     * @param <K> connection-like key type
     */
    static final class ExemptionCache<K> {
        private final Map<K, CachedDecision> decisions = new WeakHashMap<>();

        /**
         * Returns the cached decision or evaluates and stores a new one.
         *
         * @param key        connection-like key
         * @param nowMillis  current time in milliseconds
         * @param ttlMillis  how long one decision stays valid
         * @param evaluator  exemption resolver used on a cache miss
         * @return cached or freshly evaluated decision
         */
        synchronized boolean get(
                K key,
                long nowMillis,
                long ttlMillis,
                BooleanSupplier evaluator
        ) {
            if (key == null) {
                return evaluator.getAsBoolean();
            }

            CachedDecision cached = decisions.get(key);
            if (cached != null && nowMillis < cached.expiresAt()) {
                return cached.exempt();
            }

            boolean exempt = evaluator.getAsBoolean();
            decisions.put(key, new CachedDecision(exempt, nowMillis + Math.max(0L, ttlMillis)));
            return exempt;
        }

        /**
         * Forgets every cached decision.
         */
        synchronized void clear() {
            decisions.clear();
        }

        /**
         * Returns the number of currently cached keys.
         *
         * @return cached key count
         */
        synchronized int size() {
            return decisions.size();
        }

        private record CachedDecision(boolean exempt, long expiresAt) {
        }
    }
}
