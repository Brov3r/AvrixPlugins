package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;

import java.nio.ByteBuffer;
import java.util.Objects;

import zombie.characters.IsoPlayer;
import zombie.characters.NetworkPlayerVariables;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.packets.character.PlayerPacket;

/**
 * Builds and sends vanilla player update packets for one detached citizen player.
 *
 * <p>The packet is constructed manually instead of being borrowed from a connection packet cache.
 * Prediction is limited to the segment before the next corner, and player variables use the
 * B42.22 wire format.</p>
 */
final class MovementPacket {
    private static final float PREDICTION_SCALE = 8.0f;
    private static final float MAX_PREDICTION_SECONDS = 0.2f;
    private static final byte WALKING_TYPE = 1;
    private static final byte IDLE_TYPE = 0;
    private static final byte WALKING_VARIABLE_COUNT = 2;
    private static final byte IDLE_VARIABLE_COUNT = 1;
    private static final byte IDLE_SPEED_ORDINAL = 0;
    private static final byte WALK_INJURY_ORDINAL = 1;
    private static final byte WALK_SPEED_ORDINAL = 2;
    private static final byte[] WALKING_VARIABLES = encodeVariables(true);
    private static final byte[] IDLE_VARIABLES = encodeVariables(false);

    private final PlayerPacket packet = new PlayerPacket();
    private final ByteBufferReader walkingVariablesReader =
            new ByteBufferReader(ByteBuffer.wrap(WALKING_VARIABLES));
    private final ByteBufferReader idleVariablesReader =
            new ByteBufferReader(ByteBuffer.wrap(IDLE_VARIABLES));
    private boolean performingAction;

    /**
     * Creates a movement packet bound to one detached citizen player.
     *
     * @param npc remote player represented by the movement packet
     * @throws NullPointerException if npc is null
     */
    MovementPacket(IsoPlayer npc) {
        Objects.requireNonNull(npc, "npc");
        this.packet.player.set(npc);
        this.packet.hitVehicleId.set(null);
    }

    /**
     * Rebuilds the prediction, movement flags, and player variables for the current citizen state.
     *
     * @param citizen citizen profile providing the current position and visual facing angle
     * @param remaining distance in world tiles (world units) before the next path node or corner
     * @param movementAngle travel heading in radians used for movement prediction
     * @param gait resolved gait controlling movement speed and vanilla movement flags
     * @throws NullPointerException if gait is null
     */
    void update(Citizen citizen, float remaining, float movementAngle, Gait gait) {
        Objects.requireNonNull(gait, "gait");
        boolean walking = remaining > 0f;
        PredictionState prediction = predict(citizen.x(), citizen.y(), citizen.z(),
                citizen.angle(), movementAngle, remaining, gait.speed());
        this.packet.prediction.x = prediction.x();
        this.packet.prediction.y = prediction.y();
        this.packet.prediction.z = prediction.z();
        this.packet.prediction.direction = prediction.direction();
        this.packet.prediction.moveDirection = prediction.moveDirection();
        this.packet.prediction.speed = prediction.speed();
        this.packet.prediction.type = prediction.type();
        this.packet.prediction.distance = prediction.distance();
        // This flag only clears client zombie targets; it does not hide the detached actor.
        this.packet.disconnected = !citizen.zombieVisible();
        this.packet.booleanVariables = booleanVariables(walking, gait, this.performingAction);
        refreshVariables(walking);
    }

    /**
     * Updates the performing-action flag carried by every movement packet to this observer.
     *
     * <p>The flag is applied to the cached packet immediately so heartbeats and late joins keep
     * the client action state aligned with the active citizen activity.</p>
     *
     * @param performingAction whether a player actions state activity is currently active
     */
    void setPerformingAction(boolean performingAction) {
        if (this.performingAction == performingAction) {
            return;
        }
        this.performingAction = performingAction;
        short flag = NetworkPlayerVariables.Flags.isPerformingAction.flag();
        if (performingAction) {
            this.packet.booleanVariables = (short) (this.packet.booleanVariables | flag);
        } else {
            this.packet.booleanVariables = (short) (this.packet.booleanVariables & ~flag);
        }
    }

    /**
     * Sends the current movement packet as a reliable player update.
     *
     * @param connection server connection that should receive the movement packet
     */
    void send(UdpConnection connection) {
        PlayerView.sendOrdered(connection, PacketTypes.PacketType.PlayerUpdateReliable, this.packet);
    }

    /**
     * Parses the prepared player variables bytes into the packet.
     *
     * @param walking whether the walking or idle variable profile is required
     */
    private void refreshVariables(boolean walking) {
        ByteBufferReader reader = walking ? this.walkingVariablesReader : this.idleVariablesReader;
        reader.position(0);
        this.packet.variables.parse(reader, null);
    }

    /**
     * Computes movement flags for the default walk gait.
     *
     * @param walking whether the citizen is currently moving
     * @return flag mask for the walk gait
     */
    static short booleanVariables(boolean walking) {
        return booleanVariables(walking, Gait.WALK);
    }

    /**
     * Computes vanilla movement boolean flags for a gait and movement state.
     *
     * @param walking whether the citizen is currently moving
     * @param gait resolved gait controlling sneaking, running, and deferred movement flags
     * @return vanilla flag mask with sneaking even when idle and movement flags only when moving
     * @throws NullPointerException if gait is null
     */
    static short booleanVariables(boolean walking, Gait gait) {
        return booleanVariables(walking, gait, false);
    }

    /**
     * Computes vanilla movement boolean flags including the performing-action bit.
     *
     * @param walking whether the citizen is currently moving
     * @param gait resolved gait controlling sneaking, running, and deferred movement flags
     * @param performingAction whether a player actions state activity is currently active
     * @return vanilla flag mask with sneaking, movement, and performing-action bits as applicable
     * @throws NullPointerException if gait is null
     */
    static short booleanVariables(boolean walking, Gait gait, boolean performingAction) {
        Objects.requireNonNull(gait, "gait");
        short flags = 0;
        if (gait == Gait.SNEAK) {
            flags |= NetworkPlayerVariables.Flags.isSneaking.flag();
        }
        if (walking && gait == Gait.RUN) {
            flags |= NetworkPlayerVariables.Flags.isRunning.flag();
        }
        if (walking) {
            flags |= NetworkPlayerVariables.Flags.hasDeferredMovement.flag();
        }
        if (performingAction) {
            flags |= NetworkPlayerVariables.Flags.isPerformingAction.flag();
        }
        return flags;
    }

    /**
     * Computes prediction values using the facing angle as both facing and travel heading.
     *
     * @param x world x coordinate of the citizen
     * @param y world y coordinate of the citizen
     * @param z world z level of the citizen
     * @param angle facing and movement direction in radians
     * @param remaining distance in world tiles (world units) before the next path node or corner
     * @param speed movement speed in world units per second
     * @return prediction values ready to be copied into a player packet
     */
    static PredictionState predict(float x, float y, float z, float angle, float remaining, float speed) {
        return predict(x, y, z, angle, angle, remaining, speed);
    }

    /**
     * Computes prediction values for a citizen position, facing angle, and travel heading.
     *
     * <p>The prediction distance is capped at a fraction of one second of movement and is
     * floored to whole eighths of a world tile, so prediction never crosses the next corner.</p>
     *
     * @param x world x coordinate of the citizen
     * @param y world y coordinate of the citizen
     * @param z world z level of the citizen
     * @param angle visual facing direction in radians
     * @param movementAngle travel heading in radians used for movement prediction
     * @param remaining distance in world tiles (world units) before the next path node or corner
     * @param speed movement speed in world units per second
     * @return prediction values ready to be copied into a player packet
     */
    static PredictionState predict(float x, float y, float z, float angle, float movementAngle,
                                   float remaining, float speed) {
        boolean walking = remaining > 0f;
        byte distance = 0;
        if (walking) {
            float cappedRemaining = Math.min(remaining, speed * MAX_PREDICTION_SECONDS);
            distance = (byte) Math.floor(PREDICTION_SCALE * cappedRemaining);
        }
        return new PredictionState(walking ? WALKING_TYPE : IDLE_TYPE, x, y, z, angle,
                walking ? movementAngle : 0f, walking ? speed : 0f, distance);
    }

    /**
     * Encodes player variables using the B42.22 PlayerVariables wire format.
     *
     * @param walking whether the citizen is walking
     * @return encoded player variable bytes for the walking or idle state
     */
    static byte[] encodeVariables(boolean walking) {
        ByteBuffer buffer;
        if (walking) {
            buffer = ByteBuffer.allocate(1 + 2 * (1 + Float.BYTES));
            buffer.put(WALKING_VARIABLE_COUNT);
            buffer.put(WALK_INJURY_ORDINAL);
            buffer.putFloat(0f);
            buffer.put(WALK_SPEED_ORDINAL);
            buffer.putFloat(1f);
        } else {
            buffer = ByteBuffer.allocate(1 + 1 + Float.BYTES);
            buffer.put(IDLE_VARIABLE_COUNT);
            buffer.put(IDLE_SPEED_ORDINAL);
            buffer.putFloat(1f);
        }
        return buffer.array();
    }

    /**
     * Immutable prediction values copied into a {@link PlayerPacket}.
     *
     * @param type prediction type byte, walking or idle
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z level
     * @param direction facing direction in radians
     * @param moveDirection movement direction in radians, zero when idle
     * @param speed movement speed in world units per second, zero when idle
     * @param distance prediction distance in eighths of a world tile
     */
    record PredictionState(byte type, float x, float y, float z, float direction,
                           float moveDirection, float speed, byte distance) {
    }
}
