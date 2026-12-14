package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.movement.Climb;

import java.util.Objects;

import zombie.ai.State;
import zombie.ai.states.ClimbOverFenceState;
import zombie.ai.states.ClimbOverWallState;
import zombie.ai.states.ClimbThroughWindowPositioningParams;
import zombie.ai.states.ClimbThroughWindowState;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.objects.IsoWindow;
import zombie.network.ServerMap;
import zombie.network.packets.actions.StatePacket;

/**
 * Builds vanilla state packets for low-fence, high-wall, and window climbs of detached citizens.
 *
 * <p>Packet construction does not send anything; the replication layer sends the returned packet
 * through the ordered packet transport.</p>
 */
final class ClimbPacket {
    /**
     * Prevents instantiation of the utility class.
     */
    private ClimbPacket() {
    }

    private static final String CLIMB_FENCE_EVENT = "EventClimbFence";
    private static final String CLIMB_WALL_EVENT = "EventClimbWall";
    private static final String CLIMB_WINDOW_EVENT = "EventClimbWindow";
    private static final String CLIMB_WINDOW_OUTCOME_VARIABLE = "ClimbWindowOutcome";
    private static final String OUTCOME_SUCCESS = "success";
    private static final String OUTCOME_OBSTACLE = "obstacle";
    private static final String OUTCOME_FALL = "fall";
    private static final String OUTCOME_ROPE = "rope";

    /**
     * Builds the entry state packet for a low-fence, high-wall, or window climb.
     *
     * @param player detached citizen player used to collect state parameters
     * @param climb climb geometry and kind
     * @return vanilla state packet ready to be sent for the climb entry
     * @throws NullPointerException if player or climb is null
     * @throws IllegalArgumentException if the climb cells are not cardinally adjacent or the
     *         window edge is not loaded
     */
    static StatePacket enter(IsoPlayer player, Climb climb) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(climb, "climb");
        if (climb.window()) {
            return buildWindow(player, climb);
        }
        if (climb.high()) {
            return buildWall(player, climb, State.Stage.Enter, CLIMB_WALL_EVENT);
        }
        return buildFence(player, climb);
    }

    /**
     * Releases temporary window climb parameters held on a detached player.
     *
     * <p>Call this only after the packet returned by {@link #enter(IsoPlayer, Climb)} has been
     * serialized and sent, because the packet captures the pooled positioning parameters by
     * reference.</p>
     *
     * @param player detached citizen player whose window climb state should be released, may be null
     */
    static void releaseWindow(IsoPlayer player) {
        if (player == null) {
            return;
        }
        ClimbThroughWindowPositioningParams params = player.remove(ClimbThroughWindowState.PARAMS);
        if (params != null) {
            ClimbThroughWindowPositioningParams.release(params);
        }
        player.clear(ClimbThroughWindowState.instance());
        player.clearVariable(CLIMB_WINDOW_OUTCOME_VARIABLE);
    }

    /**
     * Builds the exit state packet for a high-wall climb without an event.
     *
     * @param player detached citizen player used to collect state parameters
     * @param climb climb geometry and kind
     * @return vanilla state packet ready to be sent for the high-wall exit
     * @throws NullPointerException if player or climb is null
     * @throws IllegalArgumentException if the climb is not a high wall or its cells are not
     *         cardinally adjacent
     */
    static StatePacket exit(IsoPlayer player, Climb climb) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(climb, "climb");
        if (!climb.high()) {
            throw new IllegalArgumentException("Exit state packet is only defined for high-wall climbs");
        }
        return buildWall(player, climb, State.Stage.Exit, null);
    }

    /**
     * Builds a low-fence entry state packet with all expected climb parameters.
     *
     * @param player detached citizen player used to collect state parameters
     * @param climb climb geometry
     * @return vanilla state packet ready to be sent for the low-fence entry
     */
    private static StatePacket buildFence(IsoPlayer player, Climb climb) {
        IsoDirections direction = direction(climb);
        State state = ClimbOverFenceState.instance();
        try {
            player.set(ClimbOverFenceState.START_X, climb.x());
            player.set(ClimbOverFenceState.START_Y, climb.y());
            player.set(ClimbOverFenceState.Z, climb.z());
            player.set(ClimbOverFenceState.END_X, climb.nx());
            player.set(ClimbOverFenceState.END_Y, climb.ny());
            player.set(ClimbOverFenceState.DIR, direction);
            player.set(ClimbOverFenceState.ZOMBIE_ON_FLOOR, false);
            player.set(ClimbOverFenceState.SCRATCH, false);
            player.set(ClimbOverFenceState.COUNTER, false);
            player.set(ClimbOverFenceState.SOLID_FLOOR, true);
            player.set(ClimbOverFenceState.SHEET_ROPE, false);
            player.set(ClimbOverFenceState.RUN, false);
            player.set(ClimbOverFenceState.SPRINT, false);
            player.set(ClimbOverFenceState.COLLIDABLE, false);
            player.set(ClimbOverFenceState.OUTCOME, OUTCOME_SUCCESS);
            return createPacket(player, state, State.Stage.Enter, CLIMB_FENCE_EVENT);
        } finally {
            player.clear(state);
        }
    }

    /**
     * Builds a high-wall entry or exit state packet with all expected climb parameters.
     *
     * @param player detached citizen player used to collect state parameters
     * @param climb climb geometry
     * @param stage vanilla state stage to encode
     * @param event climb event name, or null when the stage carries no event
     * @return vanilla state packet ready to be sent for the high-wall stage
     */
    private static StatePacket buildWall(IsoPlayer player, Climb climb, State.Stage stage, String event) {
        IsoDirections direction = direction(climb);
        State state = ClimbOverWallState.instance();
        try {
            player.set(ClimbOverWallState.START_X, climb.x());
            player.set(ClimbOverWallState.START_Y, climb.y());
            player.set(ClimbOverWallState.Z, climb.z());
            player.set(ClimbOverWallState.END_X, climb.nx());
            player.set(ClimbOverWallState.END_Y, climb.ny());
            player.set(ClimbOverWallState.DIR, direction);
            player.set(ClimbOverWallState.STRUGGLE, false);
            player.set(ClimbOverWallState.SUCCESS, true);
            player.set(ClimbOverWallState.STRAIN, 0f);
            return createPacket(player, state, stage, event);
        } finally {
            player.clear(state);
        }
    }

    /**
     * Builds a window entry state packet with all expected climb parameters.
     *
     * <p>The pooled positioning parameters remain attached to the player until
     * {@link #releaseWindow(IsoPlayer)} runs after the packet has been sent.</p>
     *
     * @param player detached citizen player used to collect state parameters
     * @param climb climb geometry
     * @return vanilla state packet ready to be sent for the window entry
     */
    private static StatePacket buildWindow(IsoPlayer player, Climb climb) {
        IsoWindow window = resolveWindow(climb);
        ClimbThroughWindowState state = ClimbThroughWindowState.instance();
        boolean built = false;
        try {
            state.setParams(player, window);
            String outcome = windowOutcome(state.getPositioningParams(player));
            player.set(ClimbThroughWindowState.OUTCOME, outcome);
            player.setVariable(CLIMB_WINDOW_OUTCOME_VARIABLE, outcome);
            StatePacket packet = createPacket(player, state, State.Stage.Enter, CLIMB_WINDOW_EVENT);
            built = true;
            return packet;
        } finally {
            if (!built) {
                releaseWindow(player);
            }
        }
    }

    /**
     * Resolves the loaded window lying on the edge crossed by a window climb.
     *
     * @param climb climb geometry
     * @return loaded window on the climbed edge
     * @throws IllegalStateException if the server map is not available
     * @throws IllegalArgumentException if either climb cell is not loaded or the edge has no window
     */
    private static IsoWindow resolveWindow(Climb climb) {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            throw new IllegalStateException("Server map is not available for window climb");
        }
        IsoGridSquare start = map.getGridSquare(climb.x(), climb.y(), climb.z());
        IsoGridSquare end = map.getGridSquare(climb.nx(), climb.ny(), climb.z());
        if (start == null || end == null) {
            throw new IllegalArgumentException("Climb cells are not loaded: ("
                    + climb.x() + ", " + climb.y() + ", " + climb.z() + ") -> ("
                    + climb.nx() + ", " + climb.ny() + ", " + climb.z() + ")");
        }
        IsoWindow window = start.getWindowTo(end);
        if (window == null) {
            throw new IllegalArgumentException("No loaded window on climb edge: ("
                    + climb.x() + ", " + climb.y() + ") -> (" + climb.nx() + ", " + climb.ny() + ")");
        }
        return window;
    }

    /**
     * Resolves the vanilla window climb outcome from the positioning parameters.
     *
     * @param params positioning parameters populated for the climbed window
     * @return vanilla outcome string matching the entered window state
     */
    private static String windowOutcome(ClimbThroughWindowPositioningParams params) {
        String outcome = params.isCounter ? OUTCOME_OBSTACLE : OUTCOME_SUCCESS;
        if (!params.isFloor) {
            outcome = OUTCOME_FALL;
        }
        if (params.isSheetRope) {
            outcome = OUTCOME_ROPE;
        }
        return outcome;
    }

    /**
     * Creates a vanilla state packet from parameters currently stored on the detached player.
     *
     * @param player detached citizen player used to collect state parameters
     * @param state vanilla climb state to encode
     * @param stage vanilla state stage to encode
     * @param event climb event name to send, or null to send no events
     * @return configured vanilla state packet
     */
    private static StatePacket createPacket(IsoPlayer player, State state, State.Stage stage, String event) {
        StatePacket packet = new StatePacket();
        packet.setData(player, state, stage);
        packet.getEvents().clear();
        if (event != null) {
            packet.getEvents().get().put(event, "");
        }
        return packet;
    }

    /**
     * Resolves the cardinal direction from the start cell to the next cell.
     *
     * @param climb climb geometry
     * @return cardinal direction from the start cell to the next cell
     * @throws IllegalArgumentException if the cells are not cardinally adjacent
     */
    private static IsoDirections direction(Climb climb) {
        int dx = climb.nx() - climb.x();
        int dy = climb.ny() - climb.y();
        if (dx == 0 && dy == -1) {
            return IsoDirections.N;
        }
        if (dx == 0 && dy == 1) {
            return IsoDirections.S;
        }
        if (dx == -1 && dy == 0) {
            return IsoDirections.W;
        }
        if (dx == 1 && dy == 0) {
            return IsoDirections.E;
        }
        throw new IllegalArgumentException("Climb cells must be cardinally adjacent: ("
                + climb.x() + ", " + climb.y() + ") -> (" + climb.nx() + ", " + climb.ny() + ")");
    }
}
