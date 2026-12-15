package io.github.brov3r.citizens.movement;

import io.github.brov3r.citizens.npc.Citizen;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.network.ServerMap;

/**
 * Loaded-world checks for citizen approach and ordinary door interactions.
 */
public final class WorldInteraction {

    /**
     * Prevents instantiation of the static interaction helper.
     *
     * @throws UnsupportedOperationException always
     */
    private WorldInteraction() {
        throw new UnsupportedOperationException(
                "This is an interaction helper class and cannot be instantiated.");
    }

    /**
     * Checks whether a loaded square is walkable for normal grid movement.
     *
     * @param square grid square resolved from the loaded server map, may be null
     * @return true when the square exists with a floor and none of the blocking surface features
     */
    public static boolean walkable(IsoGridSquare square) {
        return WorldGrid.walkable(square);
    }

    /**
     * Checks whether a loaded target tile can be approached from one cardinal source tile.
     * <p>
     * The source square must be loaded and walkable, the target square must be loaded and may
     * contain solid furniture, and the shared edge must not contain a wall, opening, window frame,
     * hoppable edge, or fence.
     *
     * @param sourceX source tile x coordinate
     * @param sourceY source tile y coordinate
     * @param targetX target tile x coordinate
     * @param targetY target tile y coordinate
     * @param z vertical level shared by both tiles
     * @return true when the target tile is loaded and reachable from the cardinal source tile
     */
    public static boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z) {
        return WorldGrid.approachable(sourceX, sourceY, targetX, targetY, z);
    }

    /**
     * Checks whether a loaded target tile can be approached from one cardinal neighbor.
     * <p>
     * The citizen must be on the same floor as the target and stand on a loaded walkable square
     * directly adjacent to the target. The target square must be loaded and may contain solid
     * furniture, but walls, doors, windows, window frames, hoppable edges, and fence edges are
     * rejected.
     *
     * @param npc citizen whose tile and floor identify the source square
     * @param x target tile x coordinate
     * @param y target tile y coordinate
     * @param z target tile vertical level
     * @return true when the target tile is loaded and reachable from the citizen's adjacent tile
     */
    public static boolean reachable(Citizen npc, int x, int y, int z) {
        if (npc == null || npc.z() != z) {
            return false;
        }
        int sourceX = (int) Math.floor((double) npc.x());
        int sourceY = (int) Math.floor((double) npc.y());
        return WorldGrid.approachable(sourceX, sourceY, x, y, z);
    }

    /**
     * Opens or closes an ordinary door across one cardinal edge from the actor source tile.
     * <p>
     * The target tile must be an exact cardinal neighbor of the actor's attached loaded source
     * square on the same floor as the citizen. Windows, garage doors, double doors, and other
     * non-ordinary openings are rejected. Opening and closing reuse the existing navigation
     * passage access, attachment, occupancy, and obstruction validation.
     *
     * @param npc citizen whose tile and floor identify the source square
     * @param actor player character attached to the source square and toggling the door
     * @param x target tile x coordinate across the door edge
     * @param y target tile y coordinate across the door edge
     * @param z target tile vertical level shared with the source square
     * @param open true to open the door, false to close it
     * @return true when the ordinary door is open or closed as requested, false otherwise
     */
    public static boolean door(Citizen npc, IsoPlayer actor, int x, int y, int z, boolean open) {
        if (npc == null || actor == null) {
            return false;
        }
        IsoGridSquare source = actor.getCurrentSquare();
        if (source == null) {
            return false;
        }
        int sourceX = (int) Math.floor((double) npc.x());
        int sourceY = (int) Math.floor((double) npc.y());
        if (npc.z() != z || source.z != z) {
            return false;
        }
        if (source.x != sourceX || source.y != sourceY) {
            return false;
        }
        int dx = x - sourceX;
        int dy = y - sourceY;
        if (Math.abs(dx) + Math.abs(dy) != 1) {
            return false;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return false;
        }
        if (map.getGridSquare(sourceX, sourceY, z) != source) {
            return false;
        }
        if (map.getGridSquare(x, y, z) == null) {
            return false;
        }
        WorldPassage passage = WorldPassage.lookupDoor(sourceX, sourceY, x, y, z);
        return passage != null && passage.interactDoor(actor, open);
    }
}
