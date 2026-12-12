package com.avrix.api.network;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.network.ConnectionRejectedEvent.Reason;
import com.avrix.api.network.ConnectionRejectedEvent.Scope;
import com.avrix.api.scheduler.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * Observes known server actions and publishes administrative connection events on the server game thread.
 */
public final class ServerConnectionEventDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerConnectionEventDispatcher.class);

    // UdpConnection uses object identity. Weak keys retain the claim through deferred cleanup without retaining the
    // connection once the game has released it.
    private static final Set<UdpConnection> TERMINAL_REQUESTS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final int LOCAL_PLAYER_SLOTS = 4;

    private static volatile Thread serverThread;

    private ServerConnectionEventDispatcher() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Records the game thread during server startup.
     */
    public static void bindServerThread() {
        serverThread = Thread.currentThread();
    }

    /**
     * Observes the disconnect operation from an accepted administrative kick.
     *
     * @param connection connection selected for the kick
     * @param targetUsername in-game username selected by the administrator
     * @param request original disconnect operation
     */
    public static void requestKick(UdpConnection connection, String targetUsername, Runnable request) {
        if (targetUsername == null) {
            request.run();
            return;
        }
        observeTerminalRequest(connection, AvrixEvents.PLAYER_KICKED,
                () -> new PlayerKickedEvent(targetUsername, snapshotSlots(connection)), request);
    }

    /**
     * Observes an explicit rejection of an entire connection.
     *
     * @param connection connection being rejected
     * @param reason public classification of the rejection
     * @param request original disconnect operation
     */
    public static void requestRejection(UdpConnection connection, Reason reason, Runnable request) {
        observeTerminalRequest(connection, AvrixEvents.CONNECTION_REJECTED,
                () -> new ConnectionRejectedEvent(reason, Scope.CONNECTION), request);
    }

    /**
     * Observes selected admission decisions from the native login handler.
     *
     * @param connection connection being processed by the login handler
     * @param description internal disconnect description supplied by the game
     * @param request original disconnect operation
     */
    public static void observeLoginDisconnect(UdpConnection connection, String description, Runnable request) {
        Reason reason = switch (description) {
            case "access-denied-already-connected-cs", "access-denied-already-connected-username" ->
                    Reason.ALREADY_CONNECTED;
            case "access-denied-server-full-cs", "access-denied-server-full" -> Reason.SERVER_FULL;
            case "access-denied-server-busy-cs" -> Reason.SERVER_BUSY;
            case "access-denied-unauthorized" -> Reason.DENIED;
            case null, default -> null;
        };
        if (reason == null) {
            request.run();
        } else {
            requestRejection(connection, reason, request);
        }
    }

    /**
     * Publishes the rejection of a single additional local slot after the refusal has been sent.
     */
    public static void temporaryLocalSlotRejected() {
        if (EventManager.hasListeners(AvrixEvents.CONNECTION_REJECTED)) {
            publish(AvrixEvents.CONNECTION_REJECTED,
                    new ConnectionRejectedEvent(Reason.TEMPORARY_MODERATION, Scope.LOCAL_SLOT));
        }
    }

    /**
     * Observes a disconnect from the server close operation and distinguishes it from rejecting an incoming client.
     *
     * @param connection connection selected by the server close operation
     * @param request original disconnect operation
     */
    public static void requestServerClose(UdpConnection connection, Runnable request) {
        if (!EventManager.hasListeners(AvrixEvents.SERVER_DISCONNECT_REQUESTED)
                && !EventManager.hasListeners(AvrixEvents.CONNECTION_REJECTED)) {
            request.run();
            return;
        }
        if (connection != null && isAdmitted(connection)) {
            observeTerminalRequest(connection, AvrixEvents.SERVER_DISCONNECT_REQUESTED,
                    () -> new ServerDisconnectRequestedEvent(
                            ServerDisconnectRequestedEvent.Reason.SERVER_CLOSED, snapshotSlots(connection)), request);
        } else {
            requestRejection(connection, Reason.SERVER_CLOSED, request);
        }
    }

    private static boolean isAdmitted(UdpConnection connection) {
        for (UdpConnection assigned : GameServer.SlotToConnection) {
            if (assigned == connection) {
                return true;
            }
        }
        return false;
    }

    private static void observeTerminalRequest(
            UdpConnection connection, String eventName, Supplier<?> snapshot, Runnable request
    ) {
        if (!EventManager.hasListeners(eventName) || !claim(connection)) {
            request.run();
            return;
        }

        Object event = capture(eventName, snapshot);
        boolean requested = false;
        try {
            request.run();
            requested = true;
        } finally {
            if (!requested || event == null) {
                TERMINAL_REQUESTS.remove(connection);
            }
        }
        if (event != null) {
            publish(eventName, event);
        }
    }

    private static boolean claim(UdpConnection connection) {
        UdpEngine engine = GameServer.udpEngine;
        return connection != null && engine != null
                && engine.getActiveConnection(connection.getConnectedGUID()) == connection
                && TERMINAL_REQUESTS.add(connection);
    }

    private static Object capture(String eventName, Supplier<?> snapshot) {
        try {
            return snapshot.get();
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to capture server event '{}'", eventName, ex);
            return null;
        }
    }

    private static List<ConnectionPlayerSlot> snapshotSlots(UdpConnection connection) {
        List<ConnectionPlayerSlot> slots = new ArrayList<>(LOCAL_PLAYER_SLOTS);
        for (int index = 0; index < LOCAL_PLAYER_SLOTS; index++) {
            String username = connection.getUserName(index);
            if (username != null) {
                slots.add(new ConnectionPlayerSlot(index, username));
            }
        }
        return slots;
    }

    private static void publish(String eventName, Object event) {
        if (Thread.currentThread() == serverThread) {
            EventManager.publish(eventName, event);
            return;
        }
        try {
            Scheduler.get().runNextTick(ServerConnectionEventDispatcher.class,
                    () -> EventManager.publish(eventName, event));
        } catch (RejectedExecutionException ex) {
            LOGGER.debug("Could not queue server event '{}' during shutdown", eventName, ex);
        }
    }
}
