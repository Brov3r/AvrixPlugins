package io.github.brov3r.citizens.network;

/**
 * Combat posture presented to clients observing a citizen.
 */
enum CombatPosture {
    /** No active aiming or reload state. */
    IDLE,
    /** The citizen is aiming a firearm. */
    AIM,
    /** The citizen is reloading the held firearm. */
    RELOAD;

    /**
     * Selects the visible posture while a reload temporarily interrupts aiming.
     *
     * @param aiming whether the citizen is aiming at a target
     * @param reloading whether the citizen is reloading the held weapon
     * @return reload while active, otherwise aim or idle
     */
    static CombatPosture select(boolean aiming, boolean reloading) {
        if (reloading) {
            return RELOAD;
        }
        return aiming ? AIM : IDLE;
    }
}
