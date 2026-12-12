package com.avrix.api.network;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import zombie.core.network.ByteBufferReader;
import zombie.core.random.RandStandard;
import zombie.network.PacketTypes;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link PacketReceiveDispatcher}.
 */
@DisplayName("Packet Receive Event")
class PacketReceiveDispatcherTest {

    @BeforeEach
    void initializeRandom() {
        RandStandard.INSTANCE.init();
    }

    @Test
    @DisplayName("Should publish a packet event with a duplicate payload reader")
    void shouldPublishPacketEvent() {
        AtomicReference<PacketReceivedEvent> received = new AtomicReference<>();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.PACKET_RECEIVED)
            public void onPacket(PacketReceivedEvent event) {
                received.set(event);
            }
        };

        ByteBuffer buffer = ByteBuffer.allocate(3);
        buffer.put((byte) 1).put((byte) 2).put((byte) 3);
        buffer.flip();
        ByteBufferReader originalReader = new ByteBufferReader(buffer);

        EventManager.register(listener);
        try {
            PacketReceiveDispatcher.dispatch(
                    PacketTypes.PacketType.Roles, NetworkSide.SERVER, null, originalReader);
        } finally {
            EventManager.unregister(listener);
        }

        assertThat(received.get()).isNotNull();
        assertThat(received.get().type()).isEqualTo(PacketTypes.PacketType.Roles);
        assertThat(received.get().side()).isEqualTo(NetworkSide.SERVER);
        assertThat(received.get().connection()).isNull();
        assertThat(received.get().payload().getByte()).isEqualTo((byte) 1);
        assertThat(received.get().payload().getByte()).isEqualTo((byte) 2);
        assertThat(received.get().payload().getByte()).isEqualTo((byte) 3);
        assertThat(originalReader.position()).isZero();
    }
}
