package io.github.brov3r.citizens.api;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ReadOnlyBufferException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenInteractionTest {

    @Test
    void copiesOnlyRemainingBytesAfterTwoShortHeader() {
        ByteBuffer source = ByteBuffer.allocate(32);
        source.put((byte) 0x7F);
        source.putShort((short) 3);
        source.putShort((short) 9);
        source.put(new byte[] {10, 20, 30});
        source.limit(8);
        source.position(1);

        ByteBuffer payload = CitizenInteraction.copyPayload(source);

        assertEquals(1, source.position());
        assertEquals(8, source.limit());
        assertEquals(3, payload.remaining());
        assertTrue(payload.isReadOnly());
        assertEquals(10, payload.get());
        assertEquals(20, payload.get());
        assertEquals(30, payload.get());
        assertThrows(ReadOnlyBufferException.class, () -> payload.put(0, (byte) 1));
    }

    @Test
    void copyIsDefensiveAndPreservesByteOrder() {
        ByteBuffer source = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        source.putShort((short) 1);
        source.putShort((short) 2);
        source.put(new byte[] {0x34, 0x12, 0x56});
        source.flip();

        ByteBuffer payload = CitizenInteraction.copyPayload(source);
        source.put(4, (byte) 0x78);

        assertEquals(ByteOrder.LITTLE_ENDIAN, payload.order());
        assertEquals(3, payload.remaining());
        assertEquals((short) 0x1234, payload.getShort(0));
        assertTrue(payload.isReadOnly());
    }

    @Test
    void acceptsEmptyAndMaximumPayloadAndRejectsInvalidSizes() {
        ByteBuffer headerOnly = headerBuffer(0);
        assertEquals(0, CitizenInteraction.copyPayload(headerOnly).remaining());

        ByteBuffer maximum = headerBuffer(CitizenInteraction.MAX_PAYLOAD_BYTES);
        assertEquals(CitizenInteraction.MAX_PAYLOAD_BYTES,
                CitizenInteraction.copyPayload(maximum).remaining());

        ByteBuffer oversized = headerBuffer(CitizenInteraction.MAX_PAYLOAD_BYTES + 1);
        assertThrows(IllegalArgumentException.class,
                () -> CitizenInteraction.copyPayload(oversized));

        assertThrows(IllegalArgumentException.class,
                () -> CitizenInteraction.copyPayload(ByteBuffer.allocate(0)));
        assertThrows(IllegalArgumentException.class,
                () -> CitizenInteraction.copyPayload(ByteBuffer.allocate(3)));
    }

    @Test
    void freshReadOnlyViewsAreIndependentAndKeepByteOrder() {
        ByteBuffer source = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        source.putShort((short) 1);
        source.putShort((short) 2);
        source.put(new byte[] {5, 6, 7});
        source.flip();
        ByteBuffer stored = CitizenInteraction.copyPayload(source);

        ByteBuffer first = CitizenInteraction.freshReadOnly(stored);
        ByteBuffer second = CitizenInteraction.freshReadOnly(stored);

        assertNotSame(first, second);
        assertNotSame(stored, first);
        assertTrue(first.isReadOnly());
        assertTrue(second.isReadOnly());
        assertEquals(ByteOrder.LITTLE_ENDIAN, first.order());
        assertEquals(ByteOrder.LITTLE_ENDIAN, second.order());
        assertEquals(3, first.remaining());
        assertEquals(3, second.remaining());

        first.position(2);
        assertEquals(0, second.position());
        assertEquals(0, stored.position());
        assertEquals(3, stored.remaining());
        assertEquals(5, second.get(0));
        assertEquals(7, second.get(2));
    }

    private static ByteBuffer headerBuffer(int payloadLength) {
        ByteBuffer buffer = ByteBuffer.allocate(CitizenInteraction.HEADER_BYTES + payloadLength);
        buffer.putShort((short) 1);
        buffer.putShort((short) 2);
        for (int index = 0; index < payloadLength; index++) {
            buffer.put((byte) index);
        }
        buffer.flip();
        return buffer;
    }
}
