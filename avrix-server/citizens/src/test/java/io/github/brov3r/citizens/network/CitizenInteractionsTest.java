package io.github.brov3r.citizens.network;

import org.junit.jupiter.api.Test;
import zombie.core.network.ByteBufferReader;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link CitizenInteractions} payload classification without game startup.
 */
class CitizenInteractionsTest {

    @Test
    void equipAndPlayerXpReadFirstShortAsTargetId() {
        ByteBufferReader equipReader = shortReader((short) 1023);
        CitizenInteractions.ParsedTarget equip = CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, equipReader);
        assertNotNull(equip);
        assertEquals(CitizenInteractions.InteractionKind.EQUIP, equip.kind());
        assertEquals(-1, equip.senderSlot());
        assertEquals((short) 1023, equip.targetId());

        ByteBufferReader xpReader = shortReader((short) 512);
        CitizenInteractions.ParsedTarget xp = CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.PLAYER_XP, xpReader);
        assertNotNull(xp);
        assertEquals(CitizenInteractions.InteractionKind.PLAYER_XP, xp.kind());
        assertEquals(-1, xp.senderSlot());
        assertEquals((short) 512, xp.targetId());
    }

    @Test
    void playerRequestsReadSlotThenDestinationIdAtSecondShort() {
        CitizenInteractions.InteractionKind[] kinds = {
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                CitizenInteractions.InteractionKind.TRADING_UI_UPDATE_STATE,
                CitizenInteractions.InteractionKind.TRADING_UI_ADD_ITEM,
                CitizenInteractions.InteractionKind.TRADING_UI_REMOVE_ITEM,
                CitizenInteractions.InteractionKind.REQUEST_MEDICAL_CHECK
        };
        for (CitizenInteractions.InteractionKind kind : kinds) {
            ByteBufferReader reader = requestReader(kind, (short) 2, (short) 1023);

            CitizenInteractions.ParsedTarget target = CitizenInteractions.parse(kind, reader);

            assertNotNull(target);
            assertEquals(kind, target.kind());
            assertEquals(2, target.senderSlot());
            assertEquals((short) 1023, target.targetId());
            assertEquals(0, reader.position());
        }
    }

    @Test
    void equipRequiresNpcRangeWhilePlayerXpUsesOnlineId() {
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, shortReader((short) 3)));
        assertNotNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, shortReader((short) 4)));

        CitizenInteractions.ParsedTarget xp = CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.PLAYER_XP, shortReader((short) 3));
        assertNotNull(xp);
        assertEquals((short) 3, xp.targetId());
        assertEquals(-1, xp.senderSlot());

        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                shortsReader((short) 1023, (short) 1023)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                shortsReader((short) 4, (short) 1023)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                shortsReader((short) -1, (short) 1023)));

        CitizenInteractions.ParsedTarget request = CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                shortsReader((short) 3, (short) 1023));
        assertNotNull(request);
        assertEquals(3, request.senderSlot());
        assertEquals((short) 1023, request.targetId());
    }

    @Test
    void invalidBuffersAndIdsAreIgnored() {
        assertNull(CitizenInteractions.parse(null, shortReader((short) 1023)));
        assertNull(CitizenInteractions.parse(CitizenInteractions.InteractionKind.EQUIP, null));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, new ByteBufferReader(null)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP,
                new ByteBufferReader(ByteBuffer.allocate(0))));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.PLAYER_XP,
                new ByteBufferReader(ByteBuffer.wrap(new byte[]{1}))));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                new ByteBufferReader(ByteBuffer.wrap(new byte[]{0, 1, 2}))));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_MEDICAL_CHECK,
                new ByteBufferReader(ByteBuffer.wrap(new byte[]{0, 1, 2}))));

        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, shortReader((short) -1)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, shortReader((short) 1024)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.PLAYER_XP, shortReader((short) -1)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.PLAYER_XP, shortReader((short) 1024)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                shortsReader((short) 0, (short) -1)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                shortsReader((short) 0, (short) 1024)));
    }

    @Test
    void requestPacketsRequireExactStructureAndValidBodies() {
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_UPDATE_STATE,
                shortsReader((short) 1, (short) 100)));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_UPDATE_STATE,
                requestBuffer((short) 1, (short) 100, new byte[]{4})));
        assertNotNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_UPDATE_STATE,
                requestBuffer((short) 1, (short) 100, new byte[]{3})));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_UPDATE_STATE,
                requestBuffer((short) 1, (short) 100, new byte[]{0, 0})));

        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_ADD_ITEM,
                requestBuffer((short) 1, (short) 100, new byte[]{0, 0, 0})));
        assertNotNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_ADD_ITEM,
                requestBuffer((short) 1, (short) 100, new byte[]{0, 0, 0, 7})));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_ADD_ITEM,
                requestBuffer((short) 1, (short) 100, new byte[]{0, 0, 0, 7, 1})));

        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_REMOVE_ITEM,
                requestBuffer((short) 1, (short) 100, new byte[]{0, 0, 0})));
        assertNotNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_REMOVE_ITEM,
                requestBuffer((short) 1, (short) 100, new byte[]{0, 0, 0, 7})));

        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_TRADING,
                requestBuffer((short) 1, (short) 100, new byte[]{1})));
        assertNull(CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.REQUEST_MEDICAL_CHECK,
                requestBuffer((short) 1, (short) 100, new byte[]{1})));
    }

    @Test
    void peekingNeverMovesReaderCursor() {
        ByteBuffer equipBuffer = ByteBuffer.allocate(3)
                .put((byte) 9)
                .putShort((short) 1023)
                .flip();
        equipBuffer.position(1);
        ByteBufferReader equipReader = new ByteBufferReader(equipBuffer);

        CitizenInteractions.ParsedTarget equip = CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.EQUIP, equipReader);

        assertNotNull(equip);
        assertEquals((short) 1023, equip.targetId());
        assertEquals(1, equipBuffer.position());
        assertEquals(3, equipBuffer.limit());
        assertEquals(2, equipBuffer.remaining());

        ByteBuffer requestBuffer = ByteBuffer.allocate(6)
                .put((byte) 4)
                .putShort((short) 2)
                .putShort((short) 1023)
                .put((byte) 1)
                .flip();
        requestBuffer.position(1);
        ByteBufferReader requestReader = new ByteBufferReader(requestBuffer);

        CitizenInteractions.ParsedTarget request = CitizenInteractions.parse(
                CitizenInteractions.InteractionKind.TRADING_UI_UPDATE_STATE, requestReader);

        assertNotNull(request);
        assertEquals(2, request.senderSlot());
        assertEquals((short) 1023, request.targetId());
        assertEquals(1, requestBuffer.position());
        assertEquals(6, requestBuffer.limit());
        assertEquals(5, requestBuffer.remaining());
    }

    @Test
    void packetBufferStartsAtHeaderAndPreservesOriginalReader() {
        ByteBuffer original = ByteBuffer.allocate(9)
                .put((byte) 9)
                .putShort((short) 1)
                .putShort((short) 300)
                .putInt(77)
                .flip();
        original.position(1);
        ByteBufferReader reader = new ByteBufferReader(original);

        ByteBuffer packet = CitizenInteractions.packetBuffer(reader);

        assertNotNull(packet);
        assertEquals(1, original.position());
        assertEquals(1, packet.position());
        assertEquals(original.limit(), packet.limit());
        assertEquals(original.order(), packet.order());
        assertEquals((short) 1, packet.getShort());
        assertEquals((short) 300, packet.getShort());
        assertEquals(4, packet.remaining());
        assertEquals(77, packet.getInt());
        assertEquals(1, original.position());
        assertNull(CitizenInteractions.packetBuffer(null));
        assertNull(CitizenInteractions.packetBuffer(new ByteBufferReader(null)));
    }

    @Test
    void interactionRangeValidatesFloorDistanceAndFiniteInputs() {
        assertTrue(CitizenInteractions.withinRange(0f, 0f, 0, 3f, 0f, 0, 4.0));
        assertFalse(CitizenInteractions.withinRange(0f, 0f, 0, 5f, 0f, 0, 4.0));
        assertTrue(CitizenInteractions.withinRange(0f, 0f, 0, 5f, 0f, 0, 5.0));
        assertFalse(CitizenInteractions.withinRange(0f, 0f, 0, 1f, 0f, 1, 4.0));
        assertFalse(CitizenInteractions.withinRange(Float.NaN, 0f, 0, 1f, 0f, 0, 4.0));
        assertFalse(CitizenInteractions.withinRange(0f, 0f, 0, 1f, 0f, 0, 0.0));
        assertFalse(CitizenInteractions.withinRange(0f, 0f, 0, 1f, 0f, 0, Double.NaN));
    }

    private static ByteBufferReader shortReader(short value) {
        return new ByteBufferReader(ByteBuffer.allocate(2).putShort(value).flip());
    }

    private static ByteBufferReader shortsReader(short first, short second) {
        return new ByteBufferReader(ByteBuffer.allocate(4).putShort(first).putShort(second).flip());
    }

    private static ByteBufferReader requestReader(CitizenInteractions.InteractionKind kind,
                                                  short slot, short target) {
        byte[] body = switch (kind) {
            case REQUEST_TRADING, REQUEST_MEDICAL_CHECK -> new byte[0];
            case TRADING_UI_UPDATE_STATE -> new byte[]{1};
            case TRADING_UI_ADD_ITEM, TRADING_UI_REMOVE_ITEM -> new byte[]{0, 0, 0, 42};
            default -> throw new IllegalArgumentException("Not a player request: " + kind);
        };
        return requestBuffer(slot, target, body);
    }

    private static ByteBufferReader requestBuffer(short slot, short target, byte[] body) {
        ByteBuffer buffer = ByteBuffer.allocate(4 + body.length)
                .putShort(slot)
                .putShort(target)
                .put(body)
                .flip();
        return new ByteBufferReader(buffer);
    }
}
