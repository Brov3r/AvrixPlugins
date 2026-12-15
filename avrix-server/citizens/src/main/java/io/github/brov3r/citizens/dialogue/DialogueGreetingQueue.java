package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.npc.Citizen;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Bounded queue of deferred automatic greetings keyed by participant and citizen identity.
 * <p>
 * Requests are game-independent and carry the original citizen snapshot. A request becomes due
 * after a small number of existing dialogue ticks; the caller re-verifies visibility and that the
 * original snapshot still matches the current citizen before starting it. Manual choices and
 * disconnects cancel matching queued requests.
 *
 * @param <C> connection type
 * @param <P> player type
 */
final class DialogueGreetingQueue<C, P> {

    static final int DEFAULT_DELAY_TICKS = 2;

    private final int delayTicks;
    private final int maxRequests;
    private final List<Request<C, P>> requests = new ArrayList<>();

    /**
     * Creates an empty queue with the default delay and a bounded capacity.
     *
     * @param maxRequests positive maximum number of queued requests
     * @throws IllegalArgumentException if maxRequests is not positive
     */
    DialogueGreetingQueue(int maxRequests) {
        this(DEFAULT_DELAY_TICKS, maxRequests);
    }

    /**
     * Creates an empty queue with explicit delay and capacity.
     *
     * @param delayTicks positive number of dialogue ticks before a request becomes due
     * @param maxRequests positive maximum number of queued requests
     * @throws IllegalArgumentException if delayTicks or maxRequests is not positive
     */
    DialogueGreetingQueue(int delayTicks, int maxRequests) {
        if (delayTicks <= 0) {
            throw new IllegalArgumentException("Delay ticks must be positive: " + delayTicks);
        }
        if (maxRequests <= 0) {
            throw new IllegalArgumentException("Max requests must be positive: " + maxRequests);
        }
        this.delayTicks = delayTicks;
        this.maxRequests = maxRequests;
    }

    /**
     * Queues one deferred greeting or accepts an identical already queued request.
     *
     * @param connection connection identity of the greeted player
     * @param player player identity being greeted
     * @param npcId identifier of the greeting citizen
     * @param npc original citizen snapshot used for staleness checks
     * @param tick current completed dialogue tick
     * @return true when the request is queued or already present, false when arguments are null
     *         or the queue is full
     */
    boolean schedule(C connection, P player, UUID npcId, Citizen npc, long tick) {
        if (connection == null || player == null || npcId == null || npc == null) {
            return false;
        }
        for (Request<C, P> request : requests) {
            if (request.connection() == connection && request.player() == player
                    && request.npcId().equals(npcId)) {
                return true;
            }
        }
        if (requests.size() >= maxRequests) {
            return false;
        }
        requests.add(new Request<>(connection, player, npcId, npc, tick + delayTicks));
        return true;
    }

    /**
     * Lists queued requests that are due at the supplied completed dialogue tick.
     *
     * @param tick current completed dialogue tick
     * @return due requests in insertion order, without removing them
     */
    List<Request<C, P>> due(long tick) {
        List<Request<C, P>> due = new ArrayList<>();
        for (Request<C, P> request : requests) {
            if (tick >= request.dueTick()) {
                due.add(request);
            }
        }
        return due;
    }

    /**
     * Removes a specific queued request by identity.
     *
     * @param request request to remove, may be null
     * @return true when the request was still queued
     */
    boolean remove(Request<C, P> request) {
        if (request == null) {
            return false;
        }
        return requests.removeIf(current -> current == request);
    }

    /**
     * Cancels every queued greeting for the exact participant identity.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     */
    void cancel(C connection, P player) {
        if (connection == null || player == null) {
            return;
        }
        requests.removeIf(request -> request.connection() == connection
                && request.player() == player);
    }

    /**
     * Cancels every queued greeting belonging to a connection.
     *
     * @param connection connection identity to remove, ignored when null
     */
    void removeConnection(C connection) {
        if (connection != null) {
            requests.removeIf(request -> request.connection() == connection);
        }
    }

    /**
     * Removes every queued greeting.
     */
    void clear() {
        requests.clear();
    }

    /**
     * Checks whether no greeting is queued.
     *
     * @return true when the queue is empty
     */
    boolean isEmpty() {
        return requests.isEmpty();
    }

    /**
     * Deferred greeting request bound to a participant, citizen and original snapshot.
     *
     * @param connection connection identity of the greeted player
     * @param player player identity being greeted
     * @param npcId identifier of the greeting citizen
     * @param npc original citizen snapshot used for staleness checks
     * @param dueTick completed dialogue tick at which the request becomes due
     * @param <C> connection type
     * @param <P> player type
     */
    record Request<C, P>(C connection, P player, UUID npcId, Citizen npc, long dueTick) {

        /**
         * Checks whether the current citizen is still the original snapshot.
         * <p>
         * Damage, movement or replacement creates a new immutable citizen snapshot, so identity
         * comparison rejects any change since the greeting was requested.
         *
         * @param latest current citizen snapshot, may be null
         * @return true when latest is the exact original snapshot
         */
        boolean matches(Citizen latest) {
            return latest == npc;
        }
    }
}
