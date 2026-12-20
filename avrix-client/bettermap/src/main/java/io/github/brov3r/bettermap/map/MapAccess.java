package io.github.brov3r.bettermap.map;

/**
 * Immutable snapshot of the game settings that control BetterMap map availability.
 *
 * @param tutorial whether the game is running the tutorial
 * @param allowWorldMap whether the sandbox allows opening the world map
 */
record MapAccess(boolean tutorial, boolean allowWorldMap) {
    /**
     * Reports whether the full-screen map and its actions are allowed.
     *
     * @return true when the world map is allowed and the tutorial is not active
     */
    boolean allowed() {
        return !tutorial && allowWorldMap;
    }

    /**
     * Reports whether the mini map should be rendered.
     *
     * @param requested whether the player has the mini map enabled locally
     * @return true when the world map is allowed and the player has requested the minimap
     */
    boolean miniVisible(boolean requested) {
        return allowed() && requested;
    }

    /**
     * Reports whether a remote player marker passes the vanilla map visibility rules.
     *
     * @param mode remote player visibility mode configured on the server
     * @param fullData whether the server sent full data for the remote player
     * @param invisible whether the remote player is invisible
     * @param privileged whether a local player can see all remote players regardless of visibility
     * @param ally whether a local player shares a faction or safehouse with the remote player
     * @param visible whether a local player can directly see the remote player
     * @param canSee whether a local player is not invisible or the remote player can see invisible players
     * @return true when the remote player marker should be rendered
     */
    static boolean remoteVisible(int mode, boolean fullData, boolean invisible, boolean privileged,
            boolean ally, boolean visible, boolean canSee) {
        if (!fullData) {
            return false;
        }
        if (invisible) {
            return privileged;
        }
        if (privileged) {
            return true;
        }
        switch (mode) {
            case 2:
                return ally;
            case 3:
                return ally || visible;
            case 4:
                return canSee;
            default:
                return false;
        }
    }
}
