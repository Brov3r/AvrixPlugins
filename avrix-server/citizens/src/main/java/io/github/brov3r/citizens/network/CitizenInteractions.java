package io.github.brov3r.citizens.network;

import com.avrix.api.utils.WorldDistanceUtils;
import io.github.brov3r.citizens.Main;
import io.github.brov3r.citizens.api.CitizenInteraction;
import io.github.brov3r.citizens.npc.Citizen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.TradingState;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.packets.RejectTradingPacket;

import java.nio.ByteBuffer;

/**
 * Classifies and handles unsupported incoming interactions that target active citizen NPCs.
 *
 * <p>The packet payload is inspected with absolute reads before vanilla parsing starts. Only the
 * confirmed NPC interaction packet types are considered, and only when the sender is a real player
 * with a valid local slot and the target resolves to an active visible citizen. Requests with a
 * verified sender slot are offered to registered API handlers before the standard refusal, while
 * the packet is always blocked for recognized NPCs.</p>
 */
public final class CitizenInteractions {

    private static final Logger LOGGER = LoggerFactory.getLogger(CitizenInteractions.class);
    private static final int MAX_PLAYER_SLOTS = 4;
    private static final int MIN_EQUIP_NPC_ID = 4;
    private static final int MAX_ONLINE_ID = 1024;
    private static final int SHORT_BYTES = Short.BYTES;
    private static final int ENUM_BYTES = Byte.BYTES;
    private static final int ITEM_ID_BYTES = Integer.BYTES;
    private static final int REQUEST_HEADER_BYTES = CitizenInteraction.HEADER_BYTES;
    private static final int MAX_PAYLOAD_BYTES = CitizenInteraction.MAX_PAYLOAD_BYTES;
    private static final int NO_SLOT = -1;

    private CitizenInteractions() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Checks whether an incoming server packet is an unsupported interaction with a visible citizen NPC.
     *
     * <p>When this method returns {@code true}, the caller must cancel vanilla packet parsing. When it
     * returns {@code false}, the packet is left untouched for vanilla handling.</p>
     *
     * @param packetType incoming packet type
     * @param reader     packet payload reader whose cursor must not be moved
     * @param connection client connection that sent the packet
     * @return true if the packet was handled and vanilla parsing must be cancelled, false otherwise
     */
    public static boolean handleServerPacket(PacketTypes.PacketType packetType, ByteBufferReader reader,
                                             UdpConnection connection) {
        if (packetType == null || reader == null || connection == null) {
            return false;
        }
        InteractionKind kind = kindOf(packetType);
        if (kind == null) {
            return false;
        }
        try {
            ByteBuffer buffer = reader.bb;
            if (buffer == null) {
                return false;
            }
            int position = buffer.position();
            int length = buffer.limit() - position;
            ParsedTarget target = parseTarget(kind, buffer, position, length);
            if (target == null) {
                return false;
            }
            if (target.senderSlot() != NO_SLOT) {
                boolean structurallyValid = validRequestStructure(kind, buffer, position, length);
                return handlePlayerRequest(kind, target, connection, packetType, reader,
                        structurallyValid);
            }
            return Main.visiblePlayer(target.targetId(), connection) != null;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to handle citizen interaction for packet {}", packetType, e);
            return false;
        }
    }

    private static boolean handlePlayerRequest(InteractionKind kind, ParsedTarget target,
                                               UdpConnection connection,
                                               PacketTypes.PacketType packetType,
                                               ByteBufferReader reader, boolean structurallyValid) {
        Citizen npc = Main.visibleCitizen(target.targetId(), connection);
        if (npc == null) {
            return false;
        }
        IsoPlayer requester = connection.getPlayerAt(target.senderSlot());
        boolean handled = false;
        if (structurallyValid && validRequester(connection, target.senderSlot(), requester)
                && validInteractionRange(requester, npc)) {
            handled = dispatchInteraction(requester, npc, target.targetId(), packetType, reader);
        }
        if (!handled && kind == InteractionKind.REQUEST_TRADING && requester != null) {
            sendRejectTrading(target.targetId(), requester, connection);
        }
        return true;
    }

    private static boolean dispatchInteraction(IsoPlayer player, Citizen npc, short onlineId,
                                               PacketTypes.PacketType packetType,
                                               ByteBufferReader reader) {
        try {
            if (!Main.hasInteractionHandler(npc.id(), packetType)) {
                return false;
            }
            ByteBuffer packet = packetBuffer(reader);
            if (packet == null) {
                return false;
            }
            int payloadLength = packet.limit() - packet.position() - REQUEST_HEADER_BYTES;
            if (payloadLength < 0 || payloadLength > MAX_PAYLOAD_BYTES) {
                return false;
            }
            CitizenInteraction interaction = new CitizenInteraction(
                    player, npc, onlineId, packetType, packet);
            return Main.dispatchInteraction(interaction);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to dispatch citizen interaction for packet {}", packetType, e);
            return false;
        }
    }

    private static boolean validRequester(UdpConnection connection, int senderSlot, IsoPlayer player) {
        if (connection == null || player == null) {
            return false;
        }
        if (senderSlot < 0 || senderSlot >= MAX_PLAYER_SLOTS) {
            return false;
        }
        if (connection.getPlayerAt(senderSlot) != player) {
            return false;
        }
        if (!singlePlayerSlot(connection, player)) {
            return false;
        }
        if (player.isDead() || !player.isAlive()) {
            return false;
        }
        if (!connection.isFullyConnected() || !connection.hasPlayer(player)) {
            return false;
        }
        short onlineId = player.getOnlineID();
        if (onlineId < 0 || GameServer.IDToPlayerMap.get(Short.valueOf(onlineId)) != player) {
            return false;
        }
        return !GameServer.isDelayedDisconnect(connection)
                && !GameServer.isDelayedDisconnect(player);
    }

    private static boolean singlePlayerSlot(UdpConnection connection, IsoPlayer player) {
        int count = 0;
        IsoPlayer only = null;
        for (int slot = 0; slot < MAX_PLAYER_SLOTS; slot++) {
            IsoPlayer current = connection.getPlayerAt(slot);
            if (current != null) {
                count++;
                only = current;
            }
        }
        return count == 1 && only == player;
    }

    private static boolean validInteractionRange(IsoPlayer player, Citizen npc) {
        if (player.getSquare() == null) {
            return false;
        }
        int floor = (int) Math.floor(player.getZ());
        return withinRange(player.getX(), player.getY(), floor,
                npc.x(), npc.y(), npc.z(), Main.dialogueRange());
    }

    static boolean withinRange(float playerX, float playerY, int playerZ,
                               float npcX, float npcY, int npcZ, double range) {
        if (playerZ != npcZ) {
            return false;
        }
        if (!Float.isFinite(playerX) || !Float.isFinite(playerY)
                || !Float.isFinite(npcX) || !Float.isFinite(npcY)) {
            return false;
        }
        if (!Double.isFinite(range) || range <= 0.0) {
            return false;
        }
        float floatRange = (float) range;
        if ((double) floatRange == range) {
            return WorldDistanceUtils.isWithinRadius(playerX, playerY, npcX, npcY, floatRange);
        }
        double dx = (double) npcX - (double) playerX;
        double dy = (double) npcY - (double) playerY;
        return dx * dx + dy * dy <= range * range;
    }

    static ByteBuffer packetBuffer(ByteBufferReader reader) {
        if (reader == null || reader.bb == null) {
            return null;
        }
        ByteBuffer source = reader.bb;
        ByteBuffer view = source.duplicate();
        view.order(source.order());
        return view;
    }

    private static void sendRejectTrading(short targetId, IsoPlayer requester,
                                          UdpConnection connection) {
        IsoPlayer npc = Main.visiblePlayer(targetId, connection);
        if (npc == null) {
            return;
        }
        try {
            RejectTradingPacket packet = new RejectTradingPacket();
            packet.setData(npc, requester);
            packet.sendToClient(PacketTypes.PacketType.RejectTrading, connection);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to send citizen trading rejection", e);
        }
    }

    private static InteractionKind kindOf(PacketTypes.PacketType packetType) {
        return switch (packetType) {
            case Equip -> InteractionKind.EQUIP;
            case PlayerXp -> InteractionKind.PLAYER_XP;
            case RequestTrading -> InteractionKind.REQUEST_TRADING;
            case TradingUIUpdateState -> InteractionKind.TRADING_UI_UPDATE_STATE;
            case TradingUIAddItem -> InteractionKind.TRADING_UI_ADD_ITEM;
            case TradingUIRemoveItem -> InteractionKind.TRADING_UI_REMOVE_ITEM;
            case RequestMedicalCheck -> InteractionKind.REQUEST_MEDICAL_CHECK;
            default -> null;
        };
    }

    static ParsedTarget parse(InteractionKind kind, ByteBufferReader reader) {
        if (kind == null || reader == null) {
            return null;
        }
        ByteBuffer buffer = reader.bb;
        if (buffer == null) {
            return null;
        }
        int position = buffer.position();
        int length = buffer.limit() - position;
        ParsedTarget target = parseTarget(kind, buffer, position, length);
        if (target == null) {
            return null;
        }
        if (target.senderSlot() != NO_SLOT
                && !validRequestStructure(kind, buffer, position, length)) {
            return null;
        }
        return target;
    }

    private static ParsedTarget parseTarget(InteractionKind kind, ByteBuffer buffer,
                                            int position, int length) {
        if (kind == null || buffer == null) {
            return null;
        }
        if (kind == InteractionKind.EQUIP || kind == InteractionKind.PLAYER_XP) {
            if (length < SHORT_BYTES) {
                return null;
            }
            short id = buffer.getShort(position);
            if (!validTargetId(kind, id)) {
                return null;
            }
            return new ParsedTarget(kind, NO_SLOT, id);
        }
        if (length < REQUEST_HEADER_BYTES) {
            return null;
        }
        short slot = buffer.getShort(position);
        if (slot < 0 || slot >= MAX_PLAYER_SLOTS) {
            return null;
        }
        short destinationId = buffer.getShort(position + SHORT_BYTES);
        if (destinationId < 0 || destinationId >= MAX_ONLINE_ID) {
            return null;
        }
        return new ParsedTarget(kind, slot, destinationId);
    }

    private static boolean validRequestStructure(InteractionKind kind, ByteBuffer buffer,
                                                 int position, int length) {
        int expected = expectedRequestLength(kind);
        if (expected < 0 || length != expected) {
            return false;
        }
        int payloadLength = length - REQUEST_HEADER_BYTES;
        if (payloadLength < 0 || payloadLength > MAX_PAYLOAD_BYTES) {
            return false;
        }
        if (kind == InteractionKind.TRADING_UI_UPDATE_STATE) {
            int ordinal = Byte.toUnsignedInt(buffer.get(position + REQUEST_HEADER_BYTES));
            return ordinal < TradingState.values().length;
        }
        return true;
    }

    private static int expectedRequestLength(InteractionKind kind) {
        return switch (kind) {
            case REQUEST_TRADING, REQUEST_MEDICAL_CHECK -> REQUEST_HEADER_BYTES;
            case TRADING_UI_UPDATE_STATE -> REQUEST_HEADER_BYTES + ENUM_BYTES;
            case TRADING_UI_ADD_ITEM, TRADING_UI_REMOVE_ITEM ->
                    REQUEST_HEADER_BYTES + ITEM_ID_BYTES;
            default -> -1;
        };
    }

    private static boolean validTargetId(InteractionKind kind, short id) {
        if (kind == InteractionKind.EQUIP) {
            return id >= MIN_EQUIP_NPC_ID && id < MAX_ONLINE_ID;
        }
        return id >= 0 && id < MAX_ONLINE_ID;
    }

    enum InteractionKind {
        /**
         * Equipment update packet.
         */
        EQUIP,

        /**
         * Player experience packet.
         */
        PLAYER_XP,

        /**
         * Trading request packet.
         */
        REQUEST_TRADING,

        /**
         * Trading UI state update packet.
         */
        TRADING_UI_UPDATE_STATE,

        /**
         * Trading UI add item packet.
         */
        TRADING_UI_ADD_ITEM,

        /**
         * Trading UI remove item packet.
         */
        TRADING_UI_REMOVE_ITEM,

        /**
         * Medical check request packet.
         */
        REQUEST_MEDICAL_CHECK
    }

    record ParsedTarget(InteractionKind kind, int senderSlot, short targetId) {
    }
}
