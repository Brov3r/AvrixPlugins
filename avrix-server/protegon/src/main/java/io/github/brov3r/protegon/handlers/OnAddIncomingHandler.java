package io.github.brov3r.protegon.handlers;

import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.network.NetworkEvents;
import com.avrix.api.network.NetworkSide;
import com.avrix.api.network.PacketReceivedEvent;
import io.github.brov3r.protegon.Main;
import io.github.brov3r.protegon.utils.ConfigUtils;
import io.github.brov3r.protegon.utils.LogThrottle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;

import java.util.Set;
import java.util.function.Function;

/**
 * Logs incoming server packets when packet logging is enabled.
 *
 * <p>The listener only observes traffic. {@link #shouldBlockIncomingPacket(short,
 * ByteBufferReader, UdpConnection)} is a permissive default for the server mixin and
 * always allows the packet.</p>
 */
public final class OnAddIncomingHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(OnAddIncomingHandler.class);
    private static final long LOG_THROTTLE_MILLIS = 1_000L;

    private final PacketTypeCache packetTypeCache = new PacketTypeCache();
    private final LogThrottle logThrottle = new LogThrottle(LOG_THROTTLE_MILLIS);

    /**
     * Logs a packet received by the server unless its type is in the ignore list.
     *
     * @param event packet event published by the Avrix network layer
     */
    @SubscribeEvent(custom = NetworkEvents.PACKET_RECEIVED)
    public void onPacketReceived(PacketReceivedEvent event) {
        if (event.side() != NetworkSide.SERVER) {
            return;
        }

        UdpConnection connection = event.connection();
        if (connection == null) {
            return;
        }

        ConfigurationNode root = Main.getConfig();
        if (!root.node("general", "isLogPacket").getBoolean(false)) {
            return;
        }

        String packetName = event.type().name();
        if (packetTypeCache.get(root, OnAddIncomingHandler::readIgnoredPacketTypes)
                .contains(packetName)) {
            return;
        }

        String username = connection.getUserName();
        if (logThrottle.allow(new PacketLogKey(connection, packetName))) {
            LOGGER.info("Received packet '{}' from player '{}'", packetName, username);
        } else {
            LOGGER.debug("Received packet '{}' from player '{}'", packetName, username);
        }
    }

    /**
     * Returns the default packet decision for the server mixin.
     *
     * @param opcode     packet opcode
     * @param reader     packet payload reader
     * @param connection connection that sent the packet
     * @return always {@code false}; packet blocking is not handled here
     */
    public static boolean shouldBlockIncomingPacket(
            short opcode,
            ByteBufferReader reader,
            UdpConnection connection
    ) {
        return false;
    }

    private static Set<String> readIgnoredPacketTypes(ConfigurationNode root) {
        return Set.copyOf(ConfigUtils.getStringList(
                root.node("general"), "ignoredPacketTypes", "ignorePacketType"));
    }

    private record PacketLogKey(UdpConnection connection, String packetName) {
    }

    /**
     * Caches the ignored packet type set for the active configuration tree.
     *
     * <p>The accessor is called for every received packet. Re-reading and deserializing
     * the YAML list per packet is expensive, so the set is rebuilt only when the plugin
     * config node is replaced by a reload.</p>
     */
    static final class PacketTypeCache {
        private ConfigurationNode source;
        private Set<String> ignored = Set.of();

        Set<String> get(ConfigurationNode root, Function<ConfigurationNode, Set<String>> resolver) {
            if (root != source) {
                source = root;
                ignored = resolver.apply(root);
            }
            return ignored;
        }
    }
}
