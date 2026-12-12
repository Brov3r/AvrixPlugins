package com.avrix.api.events;

import zombie.iso.areas.SafeHouse;

import java.util.Objects;

/**
 * Observes safehouse operations and folds nested native changes into the enclosing operation.
 */
public final class SafehouseChanges {
    private static final ThreadLocal<Operation> ACTIVE = new ThreadLocal<>();

    private SafehouseChanges() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Checks whether dedicated-server safehouse changes have subscribers.
     *
     * @return whether a mutation should be observed
     */
    public static boolean hasListeners() {
        return GroupChangeDispatch.hasListeners(AvrixEvents.SAFEHOUSE_CHANGED);
    }

    /**
     * Starts observing creation until the caller has finished setting up the safehouse.
     *
     * @param actor initiating username when known, or {@code null}
     * @return observation scope, or {@code null} when no notification is needed
     */
    public static Operation creating(String actor) {
        return hasListeners() ? new Operation(null, null, actor) : null;
    }

    /**
     * Starts observing the net effect of an operation on a registered safehouse.
     *
     * @param house safehouse being modified
     * @param actor initiating username when known, or {@code null}
     * @return observation scope, or {@code null} if unobserved, unregistered or already covered
     */
    public static Operation changing(SafeHouse house, String actor) {
        if (!hasListeners() || house == null || find(house) != null || !SafeHouse.getSafehouseList().contains(house)) {
            return null;
        }
        return new Operation(house, snapshot(house), actor);
    }

    /**
     * Records the actual insertion performed by the native safehouse factory.
     *
     * @param house newly registered safehouse
     */
    public static void added(SafeHouse house) {
        if (hasListeners()) {
            Operation operation = ACTIVE.get();
            if (operation != null && operation.house == null) {
                operation.trackCreated(house);
            } else {
                publish(SafehouseChange.Kind.CREATED, null, snapshot(house), null);
            }
        }
    }

    /**
     * Records a successful native removal outside an enclosing safehouse operation.
     *
     * @param house removed safehouse
     * @param expired whether the inactivity timer caused the removal
     */
    public static void removed(SafeHouse house, boolean expired) {
        if (hasListeners() && find(house) == null) {
            SafehouseChange.Kind kind = expired ? SafehouseChange.Kind.EXPIRED : SafehouseChange.Kind.REMOVED;
            publish(kind, snapshot(house), null, null);
        }
    }

    private static Operation find(SafeHouse house) {
        for (Operation operation = ACTIVE.get(); operation != null; operation = operation.parent) {
            if (operation.house == house) {
                return operation;
            }
        }
        return null;
    }

    private static SafehouseChange.Snapshot snapshot(SafeHouse house) {
        return new SafehouseChange.Snapshot(house.getOnlineID(), house.getX(), house.getY(), house.getW(),
                house.getH(), house.getTitle(), house.getOwner(),
                GroupChangeDispatch.members(house.getPlayers(), house.getOwner()));
    }

    private static void publish(SafehouseChange.Kind kind, SafehouseChange.Snapshot previous,
                                SafehouseChange.Snapshot current, String actor) {
        GroupChangeDispatch.publish(AvrixEvents.SAFEHOUSE_CHANGED, new SafehouseChange(kind, previous, current, actor));
    }

    /**
     * Captures one safehouse operation on the calling thread.
     */
    public static final class Operation implements AutoCloseable {
        private final Operation parent;
        private final SafehouseChange.Snapshot previous;
        private final String actor;
        private SafeHouse house;

        private Operation(SafeHouse house, SafehouseChange.Snapshot previous, String actor) {
            this.parent = ACTIVE.get();
            this.house = house;
            this.previous = previous;
            this.actor = actor;
            ACTIVE.set(this);
        }

        /**
         * Assigns the new registry entry to a creation scope.
         *
         * @param created exact safehouse produced by the factory
         */
        public void trackCreated(SafeHouse created) {
            if (house == null) {
                house = created;
            }
        }

        /**
         * Queues one notification if the operation changed the observed safehouse.
         */
        @Override
        public void close() {
            if (parent == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(parent);
            }
            if (house == null || !hasListeners()) {
                return;
            }

            SafehouseChange.Snapshot current = SafeHouse.getSafehouseList().contains(house) ? snapshot(house) : null;
            if (!Objects.equals(previous, current)) {
                SafehouseChange.Kind kind = previous == null ? SafehouseChange.Kind.CREATED
                        : current == null ? SafehouseChange.Kind.REMOVED : SafehouseChange.Kind.UPDATED;
                publish(kind, previous, current, actor);
            }
        }
    }
}
