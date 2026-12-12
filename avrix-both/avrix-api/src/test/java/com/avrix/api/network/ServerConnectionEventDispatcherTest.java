package com.avrix.api.network;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.network.ConnectionRejectedEvent.Reason;
import com.avrix.api.network.ConnectionRejectedEvent.Scope;
import com.avrix.api.scheduler.Scheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.MockedStatic;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Verifies the administrative connection event contracts through named subscriptions.
 */
@Isolated
class ServerConnectionEventDispatcherTest {
    private final Observers observers = new Observers();
    private final List<UdpConnection> testConnections = new ArrayList<>();
    private Field serverThreadField;
    private Thread previousServerThread;
    private Set<?> terminalRequests;
    private UdpEngine previousEngine;
    private UdpEngine engine;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        Field threadField = dispatcherField("serverThread");
        previousServerThread = (Thread) threadField.get(null);
        terminalRequests = (Set<?>) dispatcherField("TERMINAL_REQUESTS").get(null);
        previousEngine = GameServer.udpEngine;
        engine = mock(UdpEngine.class);
        serverThreadField = threadField;
        GameServer.udpEngine = engine;
        ServerConnectionEventDispatcher.bindServerThread();
    }

    @AfterEach
    void tearDown() throws IllegalAccessException {
        if (serverThreadField == null) {
            return;
        }
        try {
            EventManager.unregister(observers);
            terminalRequests.removeAll(testConnections);
        } finally {
            GameServer.udpEngine = previousEngine;
            serverThreadField.set(null, previousServerThread);
        }
    }

    @Test
    void kickPublishesOnePreRequestSplitScreenSnapshotAndAllowsAReconnectedSession() {
        EventManager.register(observers);
        UdpConnection connection = activeConnection(42L);
        when(connection.getUserName(0)).thenReturn("Host");
        when(connection.getUserName(2)).thenReturn("Женя");

        ServerConnectionEventDispatcher.requestKick(connection, "Женя", () -> {
            assertThat(observers.kicks).isEmpty();
            when(connection.getUserName(2)).thenReturn(null);
        });
        AtomicInteger repeatedRequests = new AtomicInteger();
        ServerConnectionEventDispatcher.requestKick(connection, "Женя", repeatedRequests::incrementAndGet);
        assertThat(repeatedRequests.get()).isEqualTo(1);
        assertThat(observers.kicks).containsExactly(new PlayerKickedEvent("Женя",
                List.of(new ConnectionPlayerSlot(0, "Host"), new ConnectionPlayerSlot(2, "Женя"))));

        UdpConnection replacement = activeConnection(42L);
        when(replacement.getUserName(0)).thenReturn("Женя");
        ServerConnectionEventDispatcher.requestKick(replacement, "Женя", () -> { });
        assertThat(observers.kicks).hasSize(2).last()
                .isEqualTo(new PlayerKickedEvent("Женя", List.of(new ConnectionPlayerSlot(0, "Женя"))));
    }

    @Test
    void admissionOnlyPublishesKnownOutcomesAndKeepsAdditionalSlotAttemptsSeparate() {
        EventManager.register(observers);
        UdpConnection connection = activeConnection(43L);
        AtomicInteger requests = new AtomicInteger();

        ServerConnectionEventDispatcher.observeLoginDisconnect(
                connection, "receive-disconnect", requests::incrementAndGet);
        assertThat(observers.rejections).isEmpty();

        ServerConnectionEventDispatcher.temporaryLocalSlotRejected();
        ServerConnectionEventDispatcher.temporaryLocalSlotRejected();
        ServerConnectionEventDispatcher.observeLoginDisconnect(connection, "access-denied-unauthorized", () -> {
            assertThat(observers.rejections).hasSize(2);
            requests.incrementAndGet();
        });
        ServerConnectionEventDispatcher.requestRejection(connection, Reason.TEMPORARY_MODERATION,
                requests::incrementAndGet);
        ServerConnectionEventDispatcher.requestRejection(activeConnection(48L), Reason.TEMPORARY_MODERATION,
                requests::incrementAndGet);

        assertThat(requests.get()).isEqualTo(4);
        ConnectionRejectedEvent additionalSlot = new ConnectionRejectedEvent(Reason.TEMPORARY_MODERATION,
                Scope.LOCAL_SLOT);
        assertThat(observers.rejections).containsExactly(additionalSlot, additionalSlot,
                new ConnectionRejectedEvent(Reason.DENIED, Scope.CONNECTION),
                new ConnectionRejectedEvent(Reason.TEMPORARY_MODERATION, Scope.CONNECTION));
        assertThat(observers.kicks).isEmpty();
        assertThat(observers.disconnects).isEmpty();
    }

    @Test
    void serverCloseSeparatesAdmittedConnectionsFromPendingAdmission() {
        EventManager.register(observers);
        UdpConnection admitted = activeConnection(44L);
        when(admitted.getUserName(0)).thenReturn("Player");
        UdpConnection pending = activeConnection(45L);

        UdpConnection previousSlot = GameServer.SlotToConnection[0];
        GameServer.SlotToConnection[0] = admitted;
        try {
            ServerConnectionEventDispatcher.requestServerClose(admitted,
                    () -> assertThat(observers.disconnects).isEmpty());
            ServerConnectionEventDispatcher.requestServerClose(pending,
                    () -> assertThat(observers.rejections).isEmpty());
        } finally {
            GameServer.SlotToConnection[0] = previousSlot;
        }

        assertThat(observers.disconnects).containsExactly(new ServerDisconnectRequestedEvent(
                ServerDisconnectRequestedEvent.Reason.SERVER_CLOSED, List.of(new ConnectionPlayerSlot(0, "Player"))));
        assertThat(observers.rejections).containsExactly(new ConnectionRejectedEvent(
                Reason.SERVER_CLOSED, Scope.CONNECTION));
        assertThat(observers.kicks).isEmpty();
    }

    @Test
    void failedOrInactiveRequestsDoNotPublishAndAValidRetryCanPublish() {
        EventManager.register(observers);
        UdpConnection connection = activeConnection(46L);
        RuntimeException failure = new IllegalStateException("Original operation failed");
        assertThatThrownBy(() -> ServerConnectionEventDispatcher.requestRejection(connection, Reason.SERVER_FULL,
                () -> {
                    throw failure;
                })).isSameAs(failure);
        assertThat(observers.rejections).isEmpty();

        UdpConnection stale = mock(UdpConnection.class);
        when(stale.getConnectedGUID()).thenReturn(46L);
        AtomicInteger originalCalls = new AtomicInteger();
        ServerConnectionEventDispatcher.requestRejection(stale, Reason.SERVER_FULL, originalCalls::incrementAndGet);
        assertThat(originalCalls.get()).isEqualTo(1);
        assertThat(observers.rejections).isEmpty();

        ServerConnectionEventDispatcher.requestRejection(
                connection, Reason.SERVER_FULL, originalCalls::incrementAndGet);
        assertThat(observers.rejections).containsExactly(new ConnectionRejectedEvent(Reason.SERVER_FULL,
                Scope.CONNECTION));
    }

    @Test
    void requestsWithoutSubscribersRunWithoutReadingConnectionState() {
        UdpConnection connection = mock(UdpConnection.class);
        AtomicInteger requests = new AtomicInteger();

        ServerConnectionEventDispatcher.requestKick(connection, "Player", requests::incrementAndGet);
        ServerConnectionEventDispatcher.requestRejection(connection, Reason.SERVER_FULL, requests::incrementAndGet);
        ServerConnectionEventDispatcher.requestServerClose(connection, requests::incrementAndGet);

        assertThat(requests.get()).isEqualTo(3);
        verifyNoInteractions(connection, engine);
    }

    @Test
    void aRequestFromAnotherThreadPublishesOnTheServerTick() throws Exception {
        EventManager.register(observers);
        UdpConnection connection = activeConnection(47L);
        AtomicInteger requests = new AtomicInteger();

        // A real, local queue lets this test advance a tick without running other owners' work.
        var constructor = Scheduler.class.getDeclaredConstructor(LongSupplier.class, boolean.class);
        constructor.setAccessible(true);
        Scheduler scheduler = constructor.newInstance((LongSupplier) () -> 0L, false);
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> {
                try (MockedStatic<Scheduler> lookup = mockStatic(Scheduler.class)) {
                    lookup.when(Scheduler::get).thenReturn(scheduler);
                    ServerConnectionEventDispatcher.requestRejection(
                            connection, Reason.SERVER_FULL, requests::incrementAndGet);
                }
            }).get(5, TimeUnit.SECONDS);
        }
        assertThat(requests.get()).isEqualTo(1);
        assertThat(observers.rejections).isEmpty();

        var tick = Scheduler.class.getDeclaredMethod("runTick");
        tick.setAccessible(true);
        tick.invoke(scheduler);
        assertThat(observers.rejections).containsExactly(new ConnectionRejectedEvent(Reason.SERVER_FULL,
                Scope.CONNECTION));
        assertThat(observers.rejectionThread).isSameAs(Thread.currentThread());
    }

    private static Field dispatcherField(String name) throws NoSuchFieldException {
        Field field = ServerConnectionEventDispatcher.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private UdpConnection activeConnection(long guid) {
        UdpConnection connection = mock(UdpConnection.class);
        testConnections.add(connection);
        when(connection.getConnectedGUID()).thenReturn(guid);
        when(engine.getActiveConnection(guid)).thenReturn(connection);
        return connection;
    }

    private static final class Observers {
        private final List<PlayerKickedEvent> kicks = new ArrayList<>();
        private final List<ConnectionRejectedEvent> rejections = new ArrayList<>();
        private final List<ServerDisconnectRequestedEvent> disconnects = new ArrayList<>();
        private Thread rejectionThread;

        @SubscribeEvent(AvrixEvents.PLAYER_KICKED)
        private void recordKick(PlayerKickedEvent event) {
            kicks.add(event);
        }

        @SubscribeEvent(AvrixEvents.CONNECTION_REJECTED)
        private void recordRejection(ConnectionRejectedEvent event) {
            rejections.add(event);
            rejectionThread = Thread.currentThread();
        }

        @SubscribeEvent(AvrixEvents.SERVER_DISCONNECT_REQUESTED)
        private void recordDisconnect(ServerDisconnectRequestedEvent event) {
            disconnects.add(event);
        }
    }
}
