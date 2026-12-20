package io.github.brov3r.citizens.movement;

import zombie.characters.IsoPlayer;

/**
 * Openable door or window crossing between two adjacent grid cells.
 */
interface Passage {

    /**
     * Returns whether crossing this passage requires climbing through a window.
     *
     * @return true for a window passage, false for a door passage
     */
    boolean window();

    /**
     * Restricts this crossing to unlocked doors for autonomous movement.
     *
     * @return the usable door descriptor or null for a disallowed crossing
     */
    default Passage autonomousDoor() {
        return window() ? null : this;
    }

    /**
     * Returns whether another passage descriptor represents the same opening.
     *
     * @param other passage descriptor to compare, may be null
     * @return true when both descriptors refer to the same opening; defaults to instance identity
     */
    default boolean sameOpening(Passage other) {
        return this == other;
    }

    /**
     * Opens the passage for the given character and verifies that the crossing is traversable.
     * <p>
     * An already open passage is preserved rather than toggled closed.
     *
     * @param actor character opening the passage; must not be null
     * @return true when the passage is open and traversable for the given character after this call
     */
    boolean open(IsoPlayer actor);

    /**
     * Revalidates that the same attached passage is still open, loaded, unobstructed, and traversable.
     *
     * @return true when the passage remains valid and clear for crossing
     */
    boolean clear();

    /**
     * Closes the passage only when this passage opened it and it is still the same unchanged open object.
     * <p>
     * Pre-opened passages are left untouched, and closing is skipped when another character is using
     * or traversing the opening.
     *
     * @param actor character closing the passage; must not be null
     */
    void close(IsoPlayer actor);
}
