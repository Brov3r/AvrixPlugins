package io.github.brov3r.richmessages.message;

/**
 * Resolves the configured death cause from validated death flags.
 */
final class DeathClassifier {
    static final String PVP = "pvp";
    static final String ZOMBIE = "zombie";
    static final String FIRE = "fire";
    static final String FALL = "fall";
    static final String ENVIRONMENT = "environment";

    private DeathClassifier() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Classifies one death.
     * <p>
     * Fall and fire state take precedence over a recent attacker because they describe the
     * damage that actually killed the victim. A player is never classified as their own killer.
     *
     * @param killedByFall    whether fall damage ended the life
     * @param onFire          whether the victim was burning at death
     * @param attackerIsVictim whether the resolved attacker is the victim
     * @param attackerIsPlayer whether the resolved attacker is a player
     * @param attackerIsZombie whether the resolved attacker is a zombie
     * @return one of {@code pvp}, {@code zombie}, {@code fire}, {@code fall}, or {@code environment}
     */
    static String classify(
            boolean killedByFall,
            boolean onFire,
            boolean attackerIsVictim,
            boolean attackerIsPlayer,
            boolean attackerIsZombie
    ) {
        if (killedByFall) {
            return FALL;
        }
        if (onFire) {
            return FIRE;
        }
        if (attackerIsPlayer && !attackerIsVictim) {
            return PVP;
        }
        if (attackerIsZombie) {
            return ZOMBIE;
        }
        return ENVIRONMENT;
    }
}
