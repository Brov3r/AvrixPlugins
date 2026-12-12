package com.avrix.api.events;

import java.util.Set;

/**
 * Describes a committed change to the dedicated server's faction registry.
 *
 * @param kind     kind of change
 * @param previous state before the change, or {@code null} for creation
 * @param current  state after the change, or {@code null} for removal
 * @param actor    initiating username when known, or {@code null}
 */
public record FactionChange(Kind kind, Snapshot previous, Snapshot current, String actor) {

    /**
     * Indicates how the faction changed.
     */
    public enum Kind {
        /** A faction was added to the registry. */
        CREATED,
        /** A registered faction's observed state changed. */
        UPDATED,
        /** A faction was removed from the registry. */
        REMOVED
    }

    /**
     * Captures the faction name, membership and tag without retaining live game objects.
     *
     * @param name     faction name at the time of the snapshot
     * @param owner    owner username
     * @param members  member usernames excluding the owner
     * @param tag      tag text, or {@code null} if unset
     * @param tagColor tag color in the game's packed ABGR format, or {@code null} if unset
     */
    public record Snapshot(String name, String owner, Set<String> members, String tag, Integer tagColor) {

        /**
         * Copies the state and takes ownership of an immutable member set.
         *
         * @param name     faction name
         * @param owner    owner username
         * @param members  member usernames excluding the owner
         * @param tag      current tag, or {@code null}
         * @param tagColor current packed color, or {@code null}
         */
        public Snapshot {
            members = Set.copyOf(members);
        }
    }
}
