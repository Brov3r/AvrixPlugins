package io.github.brov3r.richmessages.message;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DeathClassifierTest {

    @Test
    void playerKillerIsPvp() {
        assertThat(DeathClassifier.classify(false, false, false, true, false))
                .isEqualTo(DeathClassifier.PVP);
    }

    @Test
    void zombieKillerIsZombieEvenAfterAnEarlierPvpHit() {
        assertThat(DeathClassifier.classify(false, false, false, false, true))
                .isEqualTo(DeathClassifier.ZOMBIE);
    }

    @Test
    void burningVictimIsFireEvenAfterAnEarlierPvpHit() {
        assertThat(DeathClassifier.classify(false, true, false, true, false))
                .isEqualTo(DeathClassifier.FIRE);
    }

    @Test
    void fallDeathsAreFallEvenAfterAnEarlierPvpHit() {
        assertThat(DeathClassifier.classify(true, false, false, true, false))
                .isEqualTo(DeathClassifier.FALL);
    }

    @Test
    void fallTakesPrecedenceOverFire() {
        assertThat(DeathClassifier.classify(true, true, false, true, false))
                .isEqualTo(DeathClassifier.FALL);
    }

    @Test
    void selfKillIsNotPvp() {
        assertThat(DeathClassifier.classify(false, false, true, true, false))
                .isEqualTo(DeathClassifier.ENVIRONMENT);
    }

    @Test
    void unknownAttackerIsEnvironmental() {
        assertThat(DeathClassifier.classify(false, false, false, false, false))
                .isEqualTo(DeathClassifier.ENVIRONMENT);
    }
}
