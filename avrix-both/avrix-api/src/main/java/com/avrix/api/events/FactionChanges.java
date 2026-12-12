package com.avrix.api.events;

import zombie.characters.Faction;
import zombie.core.Color;

import java.util.Objects;

/**
 * Observes the final state of faction registry operations.
 */
public final class FactionChanges {

    private FactionChanges() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Checks whether dedicated-server faction changes have subscribers.
     *
     * @return whether a mutation should be observed
     */
    public static boolean hasListeners() {
        return GroupChangeDispatch.hasListeners(AvrixEvents.FACTION_CHANGED);
    }

    /**
     * Starts observing an operation on a registered faction.
     *
     * @param faction faction being modified
     * @param actor   initiating username when known, or {@code null}
     * @return observation scope, or {@code null} when no notification is needed
     */
    public static Operation changing(Faction faction, String actor) {
        if (!hasListeners() || faction == null || !Faction.getFactions().contains(faction)) {
            return null;
        }
        return new Operation(faction, snapshot(faction), actor);
    }

    /**
     * Records a successful addition to the faction registry.
     *
     * @param faction newly registered faction
     * @param actor   initiating username when known, or {@code null}
     */
    public static void created(Faction faction, String actor) {
        if (hasListeners()) {
            publish(FactionChange.Kind.CREATED, null, snapshot(faction), actor);
        }
    }

    private static FactionChange.Snapshot snapshot(Faction faction) {
        String tag = faction.getTag();
        Integer color = tag == null || faction.getTagColor() == null ? null : Color.colorToABGR(faction.getTagColor());
        return new FactionChange.Snapshot(faction.getName(), faction.getOwner(),
                GroupChangeDispatch.members(faction.getPlayers(), faction.getOwner()), tag, color);
    }

    private static void publish(FactionChange.Kind kind, FactionChange.Snapshot previous,
                                FactionChange.Snapshot current, String actor) {
        GroupChangeDispatch.publish(AvrixEvents.FACTION_CHANGED, new FactionChange(kind, previous, current, actor));
    }

    /**
     * Captures a faction before and after a single logical operation.
     */
    public static final class Operation implements AutoCloseable {
        private final Faction faction;
        private final FactionChange.Snapshot previous;
        private final String actor;

        private Operation(Faction faction, FactionChange.Snapshot previous, String actor) {
            this.faction = faction;
            this.previous = previous;
            this.actor = actor;
        }

        /**
         * Queues one notification if the operation changed or removed the faction.
         */
        @Override
        public void close() {
            if (!hasListeners()) {
                return;
            }
            FactionChange.Snapshot current = Faction.getFactions().contains(faction) ? snapshot(faction) : null;
            if (!Objects.equals(previous, current)) {
                FactionChange.Kind kind = current == null ? FactionChange.Kind.REMOVED : FactionChange.Kind.UPDATED;
                publish(kind, previous, current, actor);
            }
        }
    }
}
