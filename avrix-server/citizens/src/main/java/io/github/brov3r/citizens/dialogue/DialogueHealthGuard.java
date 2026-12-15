package io.github.brov3r.citizens.dialogue;

/**
 * Tracks the last known health of a citizen participating in an active dialogue.
 * <p>
 * A decrease reports confirmed damage to the dialogue owner. Healing raises the tracked baseline
 * so later damage is still detected, while equality is neutral. A reported decrease keeps the
 * previous baseline so every participant session with the same citizen observes the damage before
 * the sessions are removed.
 */
final class DialogueHealthGuard {

    private int health;

    /**
     * Creates a guard with the initial citizen health.
     *
     * @param health initial known health
     */
    DialogueHealthGuard(int health) {
        this.health = health;
    }

    /**
     * Observes current citizen health and reports whether it dropped below the known baseline.
     *
     * @param currentHealth current citizen health
     * @return true when current health is lower than the tracked baseline
     */
    synchronized boolean damaged(int currentHealth) {
        if (currentHealth < health) {
            return true;
        }
        if (currentHealth > health) {
            health = currentHealth;
        }
        return false;
    }
}
