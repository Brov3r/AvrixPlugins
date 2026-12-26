package io.github.brov3r.bettermap.map;

/**
 * Immutable set of context actions available to the local administrator and builders for safe multiplayer
 * server commands.
 *
 * @param coordinates whether teleporting to map coordinates is allowed
 * @param toPlayer whether teleporting the local player to another player is allowed
 * @param bringPlayer whether moving another player to the local player is allowed
 * @param zones whether the multiplayer zone editor is allowed
 * @param reveal whether the local map fog may be temporarily overridden
 */
record MapCommand(boolean coordinates, boolean toPlayer, boolean bringPlayer, boolean zones, boolean reveal) {
    MapCommand(boolean coordinates, boolean toPlayer, boolean bringPlayer, boolean zones) {
        this(coordinates, toPlayer, bringPlayer, zones, false);
    }

    /**
     * Returns a command set with every context action disabled.
     *
     * @return command set with all actions disabled
     */
    static MapCommand none() {
        return new MapCommand(false, false, false, false);
    }

    /**
     * Builds a safe {@code /teleportto x,y,0} command for the given map point when coordinate teleportation
     * is allowed.
     *
     * @param point map point to teleport to
     * @param minX inclusive minimum world tile X
     * @param minY inclusive minimum world tile Y
     * @param maxX inclusive maximum world tile X
     * @param maxY inclusive maximum world tile Y
     * @return command string, or null when the action is disabled or the point is invalid or outside the world
     */
    String buildCoordinates(MapScene.Point point, long minX, long minY, long maxX, long maxY) {
        if (!coordinates) {
            return null;
        }
        int[] tile = floorWithin(point, minX, minY, maxX, maxY);
        if (tile == null) {
            return null;
        }
        return "/teleportto " + tile[0] + "," + tile[1] + ",0";
    }

    /**
     * Builds a safe {@code /teleport "username"} command when teleporting to another player is allowed.
     *
     * @param username exact remote username to teleport to
     * @return command string, or null when the action is disabled or the username is unsafe
     */
    String buildToPlayer(String username) {
        if (!toPlayer) {
            return null;
        }
        String argument = q(username);
        return argument == null ? null : "/teleport " + argument;
    }

    /**
     * Builds a safe {@code /teleportplayer "targetUsername" "adminUsername"} command when moving another player
     * is allowed.
     *
     * @param targetUsername exact remote target username
     * @param adminUsername local administrator username
     * @return command string, or null when the action is disabled or either username is unsafe
     */
    String buildBringPlayer(String targetUsername, String adminUsername) {
        if (!bringPlayer) {
            return null;
        }
        String target = q(targetUsername);
        String admin = q(adminUsername);
        if (target == null || admin == null) {
            return null;
        }
        return "/teleportplayer " + target + " " + admin;
    }

    /**
     * Validates a map point and returns its floored tile coordinates when it lies inside the inclusive world
     * bounds.
     *
     * @param point map point to validate
     * @param minX inclusive minimum world tile X
     * @param minY inclusive minimum world tile Y
     * @param maxX inclusive maximum world tile X
     * @param maxY inclusive maximum world tile Y
     * @return two-element array with floored X and Y, or null when the point or bounds are invalid
     */
    static int[] floorWithin(MapScene.Point point, long minX, long minY, long maxX, long maxY) {
        if (point == null || minX > maxX || minY > maxY) {
            return null;
        }
        double x = point.x();
        double y = point.y();
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            return null;
        }
        double flooredX = Math.floor(x);
        double flooredY = Math.floor(y);
        if (flooredX < minX || flooredX > maxX || flooredY < minY || flooredY > maxY
                || flooredX < Integer.MIN_VALUE || flooredX > Integer.MAX_VALUE
                || flooredY < Integer.MIN_VALUE || flooredY > Integer.MAX_VALUE) {
            return null;
        }
        return new int[]{(int) flooredX, (int) flooredY};
    }

    /**
     * Quotes a username argument for a multiplayer command while rejecting unsafe values and preserving spaces.
     *
     * @param value username to quote
     * @return quoted username, or null when the value is blank, contains a double quote, a control character,
     *         U+2028 or U+2029
     */
    static String q(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\u2028' || c == '\u2029' || Character.isISOControl(c)) {
                return null;
            }
        }
        return "\"" + value + "\"";
    }
}
