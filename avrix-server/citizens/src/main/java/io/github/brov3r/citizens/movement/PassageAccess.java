package io.github.brov3r.citizens.movement;

/**
 * Pure vanilla access rules for ordinary locked doors and windows.
 */
final class PassageAccess {

    private PassageAccess() {
    }

    /**
     * Checks whether a door may be toggled by a player under vanilla inside-opening rules.
     * <p>
     * Unlocked doors are always allowed. Locked doors are allowed only for a player that is not
     * outside and stands in the room of either side of the door, matching vanilla inside access.
     *
     * @param locked whether the door is locked or locked by key
     * @param player whether the actor is a player
     * @param actorOutside whether the actor current square is outside
     * @param actorRoom room of the actor current square, may be null
     * @param doorRoom room of the door owner square, may be null
     * @param oppositeRoom room of the square on the other side of the door, may be null
     * @return true when the door may be toggled
     */
    static boolean doorAllowed(boolean locked, boolean player, boolean actorOutside,
            Object actorRoom, Object doorRoom, Object oppositeRoom) {
        if (!locked) {
            return true;
        }
        return player
                && !actorOutside
                && (actorRoom == doorRoom || actorRoom == oppositeRoom);
    }

    /**
     * Checks whether a window may be toggled under vanilla flag rules.
     * <p>
     * A locked window is allowed only when the actor current square does not have the exterior
     * flag, matching vanilla window opening.
     *
     * @param locked whether the window is locked
     * @param actorSquareExterior whether the actor current square has the exterior flag
     * @return true when the window may be toggled
     */
    static boolean windowAllowed(boolean locked, boolean actorSquareExterior) {
        return !locked || !actorSquareExterior;
    }
}
