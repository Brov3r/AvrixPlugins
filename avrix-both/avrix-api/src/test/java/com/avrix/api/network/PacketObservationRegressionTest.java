package com.avrix.api.network;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.core.network.ByteBufferReader;
import zombie.core.random.RandStandard;
import zombie.network.PacketTypes;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ReadOnlyBufferException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies native packet observations across subscribers and client loading.
 */
class PacketObservationRegressionTest {

    @BeforeEach
    void initializeRandom() {
        RandStandard.INSTANCE.init();
    }

    @Test
    void subscribersHaveIndependentReadOnlyReadersAtTheOriginalCursor() {
        ByteBuffer backing = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        backing.putShort((short) -1).putInt(0x12345678).putShort((short) 42).flip().position(2);
        ByteBufferReader original = new ByteBufferReader(backing);
        Observers observers = new Observers();

        EventManager.register(observers);
        try {
            PacketReceiveDispatcher.dispatch(PacketTypes.PacketType.Kicked, NetworkSide.CLIENT, null, original);
        } finally {
            EventManager.unregister(observers);
        }

        assertThat(original.position()).isEqualTo(2);
        backing.putInt(2, 0).putShort(6, (short) 0);
        assertThat(observers.firstValues).containsExactly(0x12345678, 42);
        assertThat(observers.secondEvents).hasSize(1);
        ByteBufferReader second = observers.secondEvents.getFirst().payload();
        assertThat(second.position()).isEqualTo(2);
        assertThat(second.getInt()).isEqualTo(0x12345678);
        assertThat(second.getShort()).isEqualTo((short) 42);
        assertThat(second.remaining()).isZero();
        assertThatThrownBy(() -> second.bb.put(2, (byte) 0)).isInstanceOf(ReadOnlyBufferException.class);
    }

    @Test
    void publishesOnlyTheSuccessfulLoadingCallOrTheLaterNormalCall() {
        Observers observers = new Observers();
        ByteBuffer backing = ByteBuffer.allocate(6).putInt(10).putShort((short) 20).flip();
        ByteBufferReader reader = new ByteBufferReader(backing);
        PacketTypes.PacketType type = PacketTypes.PacketType.Kicked;

        EventManager.register(observers);
        try {
            assertThat(PacketReceiveDispatcher.dispatchClientLoading(type, reader, () -> false)).isFalse();
            assertThat(observers.secondEvents).isEmpty();
            PacketReceiveDispatcher.dispatch(type, NetworkSide.CLIENT, null, reader);
            assertThat(observers.secondEvents).hasSize(1);

            assertThat(PacketReceiveDispatcher.dispatchClientLoading(type, reader, () -> {
                reader.getInt();
                backing.putInt(0, 99);
                return true;
            })).isTrue();
        } finally {
            EventManager.unregister(observers);
        }

        assertThat(reader.position()).isEqualTo(4);
        assertThat(observers.secondEvents).hasSize(2);
        PacketReceivedEvent loaded = observers.secondEvents.getLast();
        assertThat(loaded.side()).isEqualTo(NetworkSide.CLIENT);
        assertThat(loaded.connection()).isNull();
        assertThat(loaded.payload().getInt()).isEqualTo(10);
        assertThat(observers.firstValues).containsExactly(10, 20, 10, 20);
    }

    private static final class Observers {
        private final List<Integer> firstValues = new ArrayList<>();
        private final List<PacketReceivedEvent> secondEvents = new ArrayList<>();

        @SubscribeEvent(value = AvrixEvents.PACKET_RECEIVED, priority = EventManager.PRIORITY_HIGH)
        private void readPayload(PacketReceivedEvent event) {
            firstValues.add(event.payload().getInt());
            firstValues.add((int) event.payload().getShort());
        }

        @SubscribeEvent(AvrixEvents.PACKET_RECEIVED)
        private void keepPayload(PacketReceivedEvent event) {
            secondEvents.add(event);
        }
    }
}
