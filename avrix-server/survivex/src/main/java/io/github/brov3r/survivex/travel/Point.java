package io.github.brov3r.survivex.travel;

import zombie.characters.IsoPlayer;

/**
 * Immutable world position that keeps fractional coordinates.
 *
 * @param x world X coordinate
 * @param y world Y coordinate
 * @param z world Z level
 */
record Point(float x, float y, float z) {

    /**
     * Captures the current position of a player.
     *
     * @param player player to read the position from
     * @return position currently reported by the player
     */
    static Point of(IsoPlayer player) {
        return new Point(player.getX(), player.getY(), player.getZ());
    }
}
