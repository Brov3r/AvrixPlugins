package io.github.brov3r.protegon.modules;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.protegon.Main;
import io.github.brov3r.protegon.utils.ConfigUtils;
import io.github.brov3r.protegon.utils.ModuleUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * VPN policy backed by the iphub lookup service.
 *
 * <p>The lookup runs only after a player is fully connected. Network I/O happens
 * asynchronously over HTTPS with a bounded timeout; the punishment is applied on the game
 * thread after re-validating the live session and exemption rules.</p>
 *
 * <p>Each network connection is checked at most once. A character respawn reuses the same
 * connection, so it must not start another lookup or let a result from the previous
 * character punish the new one.</p>
 */
public class VpnModule extends Module {
    private static final Logger LOGGER = LoggerFactory.getLogger(VpnModule.class);
    private static final int DEFAULT_TIMEOUT_MS = 5000;
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(DEFAULT_TIMEOUT_MS))
            .build();
    private static final Pattern BLOCK_PATTERN = Pattern.compile("\"block\"\\s*:\\s*(\\d+)");
    private static final Pattern COUNTRY_CODE_PATTERN = Pattern.compile("\"countryCode\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern COUNTRY_NAME_PATTERN = Pattern.compile("\"countryName\"\\s*:\\s*\"([^\"]*)\"");
    private final ConnectionCheckRegistry checkedConnections = new ConnectionCheckRegistry();
    private volatile boolean active;

    /**
     * Creates the VPN policy.
     */
    public VpnModule() {
        super("vpn", "VPN", "Checking connections for VPN");
    }

    /**
     * Starts a VPN lookup when an authenticated player finishes connecting.
     *
     * <p>A second connection event on the same network connection is ignored, so a
     * respawn is not treated as a new join.</p>
     *
     * @param player     fully connected player
     * @param connection network connection owned by the player
     */
    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    public void onPlayerConnected(IsoPlayer player, UdpConnection connection) {
        if (!active) {
            return;
        }
        if (player == null || connection == null || !connection.isFullyConnected()) {
            return;
        }
        if (ModuleUtils.isExempt(getConfigName(), player)) {
            return;
        }

        String apiKey = ConfigUtils.getString(getConfigName(), "apiKey", "API", "").trim();
        if (apiKey.isEmpty() || "...".equals(apiKey)) {
            return;
        }

        String ip = connection.getIP();
        if (ip == null || ip.isBlank()) {
            return;
        }

        String username = player.getUsername();
        long steamId = connection.getSteamId();
        String averagePing = String.valueOf(connection.getAveragePing());
        int timeoutMs = Math.max(1000, Main.getConfig()
                .node(getConfigName(), "requestTimeoutMs")
                .getInt(DEFAULT_TIMEOUT_MS));

        URI uri;
        try {
            uri = URI.create("https://v2.api.iphub.info/ip/"
                    + URLEncoder.encode(ip.trim(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException exception) {
            LOGGER.warn("Cannot build VPN lookup URL for '{}'", username, exception);
            return;
        }

        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs))
                .header("X-Key", apiKey)
                .header("Accept", "application/json")
                .GET()
                .build();

        IsoPlayer origin = player;
        synchronized (this) {
            if (!active) {
                return;
            }
            if (!checkedConnections.tryBegin(connection, origin)) {
                LOGGER.debug("Skipping VPN check for '{}': connection was already checked", username);
                return;
            }
        }

        CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> handleResponse(
                        response, connection, origin, ip, username, steamId, averagePing))
                .exceptionally(error -> {
                    LOGGER.warn("VPN lookup failed for '{}'", username, error);
                    return null;
                });
    }

    /**
     * Forgets the connection when its network session is closed for good.
     *
     * <p>A character disconnect or respawn keeps the same connection and must not clear the
     * once-per-session marker; only a socket-level disconnect does.</p>
     *
     * @param connection disconnected connection
     * @param reason     disconnect reason
     */
    @SubscribeEvent(AvrixEvents.CLIENT_DISCONNECT)
    public void onClientDisconnect(UdpConnection connection, String reason) {
        checkedConnections.forget(connection);
    }

    /**
     * Activates the module so newly connected players can start a VPN lookup.
     */
    @Override
    public synchronized void onEnable() {
        active = true;
    }

    /**
     * Deactivates the module, clears remembered connections and cancels queued punishments.
     */
    @Override
    public synchronized void onDisable() {
        active = false;
        checkedConnections.clear();
        Scheduler.get().cancelAll(this);
    }

    private void handleResponse(
            HttpResponse<String> response,
            UdpConnection connection,
            IsoPlayer origin,
            String ip,
            String username,
            long steamId,
            String averagePing
    ) {
        if (response.statusCode() != 200) {
            LOGGER.warn("VPN lookup for '{}' returned HTTP {}", username, response.statusCode());
            return;
        }

        String body = response.body();
        if (body == null || body.isBlank()) {
            LOGGER.warn("VPN lookup for '{}' returned an empty payload", username);
            return;
        }

        Matcher blockMatcher = BLOCK_PATTERN.matcher(body);
        if (!blockMatcher.find()) {
            LOGGER.warn("VPN lookup for '{}' returned an unexpected payload", username);
            return;
        }

        int block = Integer.parseInt(blockMatcher.group(1));
        String countryCode = extract(COUNTRY_CODE_PATTERN, body);
        String countryName = extract(COUNTRY_NAME_PATTERN, body);
        String country = countryCode.isBlank() ? "unknown" : countryCode + " - " + countryName;

        LOGGER.debug("VPN check for player '{}' (IP: {}, country: {}, ping: {})",
                username, ip.trim(), country, averagePing);

        if (block != 1) {
            return;
        }

        runOnGameThread(() -> punishIfCurrentSession(connection, origin, username, steamId));
    }

    private void punishIfCurrentSession(
            UdpConnection connection,
            IsoPlayer origin,
            String username,
            long steamId
    ) {
        IsoPlayer current = PlayerLookupUtils.getPlayerByUsername(username).orElse(null);
        UdpConnection currentConnection = current == null
                ? null
                : PlayerLookupUtils.getConnection(current).orElse(null);

        if (current == null || current != origin || currentConnection != connection
                || !connection.isFullyConnected()
                || !checkedConnections.isOrigin(connection, current)) {
            LOGGER.debug("Skipping VPN punishment for '{}': session is no longer active", username);
            return;
        }

        String connectionUsername = connection.getUserName();
        if (connectionUsername == null || !connectionUsername.equalsIgnoreCase(username)) {
            LOGGER.debug("Skipping VPN punishment for '{}': connection identity changed", username);
            return;
        }

        if (steamId != 0L && current.getSteamID() != 0L && current.getSteamID() != steamId) {
            LOGGER.debug("Skipping VPN punishment for '{}': SteamID changed", username);
            return;
        }

        if (ModuleUtils.isExempt(getConfigName(), current)) {
            return;
        }

        ModuleUtils.punishPlayer(
                getConfigName(),
                connection,
                current,
                "VPN/proxy detected by iphub (block=1)"
        );
    }

    private static String extract(Pattern pattern, String body) {
        Matcher matcher = pattern.matcher(body);
        return matcher.find() ? matcher.group(1) : "";
    }

    /**
     * Queues a VPN action for the next server game tick.
     *
     * <p>The scheduler runs the action on the server main thread. The active flag is checked
     * before scheduling. The queued runnable rechecks it and runs the action under the module
     * monitor, so {@link #onDisable()} cannot finish until already running VPN work completes.</p>
     *
     * @param action action to execute on the game thread
     */
    synchronized void runOnGameThread(Runnable action) {
        if (!active) {
            return;
        }

        Scheduler.get().runNextTick(this, () -> {
            synchronized (this) {
                if (!active) {
                    return;
                }
                action.run();
            }
        });
    }
}
