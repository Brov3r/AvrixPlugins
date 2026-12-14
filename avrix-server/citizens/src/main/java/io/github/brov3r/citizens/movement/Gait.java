package io.github.brov3r.citizens.movement;

/**
 * Movement gaits available to citizens, including automatic distance-based selection.
 */
public enum Gait {
    /**
     * Standard walking gait at the navigator base speed.
     */
    WALK(Navigator.SPEED),

    /**
     * Fast running gait for covering longer distances.
     */
    RUN(3f),

    /**
     * Slow sneaking gait with the vanilla sneaking flag enabled.
     */
    SNEAK(0.9f),

    /**
     * Automatic gait that resolves to running or walking based on distance to the player.
     */
    AUTO(Navigator.SPEED);

    private static final float AUTO_RUN_DISTANCE = 5f;

    private final float speed;

    Gait(float speed) {
        this.speed = speed;
    }

    /**
     * Returns the movement speed of this gait in world units per second.
     *
     * @return movement speed in world units per second; automatic gait defaults to walk speed
     */
    public float speed() {
        return this.speed;
    }

    /**
     * Resolves the effective gait for the given distance to the player.
     *
     * <p>Only {@link #AUTO} is resolved: it selects {@link #RUN} when the distance is greater
     * than five tiles and {@link #WALK} otherwise. Explicit gaits are returned unchanged.</p>
     *
     * @param distance distance to the player in world tiles
     * @return effective gait, never {@link #AUTO}
     */
    public Gait resolve(float distance) {
        if (this != AUTO) {
            return this;
        }
        return distance > AUTO_RUN_DISTANCE ? RUN : WALK;
    }
}
