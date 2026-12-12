package com.avrix.api.events;

import java.util.Set;

/**
 * Describes a committed change to the dedicated server's safehouse registry.
 *
 * @param kind     kind of change
 * @param previous state before the change, or {@code null} for creation
 * @param current  state after the change, or {@code null} for removal or expiry
 * @param actor    initiating username when known, or {@code null}
 */
public record SafehouseChange(Kind kind, Snapshot previous, Snapshot current, String actor) {

    /**
     * Indicates how the safehouse changed.
     */
    public enum Kind {
        /** A safehouse was added to the registry. */
        CREATED,
        /** A registered safehouse's observed state changed. */
        UPDATED,
        /** A safehouse was removed by an explicit operation. */
        REMOVED,
        /** The inactivity timer removed a safehouse. */
        EXPIRED
    }

    /**
     * Captures a safehouse without retaining live game objects.
     *
     * @param onlineId native identifier for this safehouse
     * @param x        minimum world X, inclusive
     * @param y        minimum world Y, inclusive
     * @param width    horizontal extent in squares
     * @param height   vertical extent in squares
     * @param title    display title
     * @param owner    owner username
     * @param members  member usernames excluding the owner
     */
    public record Snapshot(int onlineId, int x, int y, int width, int height, String title, String owner,
                           Set<String> members) {

        /**
         * Copies the state and takes ownership of an immutable member set.
         *
         * @param onlineId native identifier
         * @param x        inclusive minimum X
         * @param y        inclusive minimum Y
         * @param width    extent along X
         * @param height   extent along Y
         * @param title    display title
         * @param owner    owner username
         * @param members  member usernames excluding the owner
         */
        public Snapshot {
            members = Set.copyOf(members);
        }
    }
}
