package io.github.brov3r.richmessages.message;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DamageTrackerTest {
    private static final short PLAYER_ID = 7;

    @Test
    void returnsOnlyRecentAttackers() {
        DamageTracker<String> tracker = new DamageTracker<>();

        tracker.recordWeaponHit(PLAYER_ID, "Alice", 1_000L);

        assertThat(tracker.attacker(PLAYER_ID, 5_000L, 5_000L)).contains("Alice");
        assertThat(tracker.attacker(PLAYER_ID, 6_001L, 5_000L)).isEmpty();
    }

    @Test
    void remembersTheLatestDamageType() {
        DamageTracker<String> tracker = new DamageTracker<>();

        tracker.recordWeaponHit(PLAYER_ID, "Alice", 1_000L);
        tracker.recordDamage(PLAYER_ID, "FIRE", 2_000L);

        assertThat(tracker.lastDamageType(PLAYER_ID, 2_500L, 5_000L)).contains("FIRE");
        assertThat(tracker.lastDamageType(PLAYER_ID, 7_001L, 5_000L)).isEmpty();
    }

    @Test
    void unknownPlayerHasNoRecordedDamage() {
        DamageTracker<String> tracker = new DamageTracker<>();

        assertThat(tracker.attacker(PLAYER_ID, 1_000L, 5_000L)).isEmpty();
        assertThat(tracker.lastDamageType(PLAYER_ID, 1_000L, 5_000L)).isEmpty();
    }

    @Test
    void clearForgetsEverythingForOnePlayer() {
        DamageTracker<String> tracker = new DamageTracker<>();
        tracker.recordWeaponHit(PLAYER_ID, "Alice", 1_000L);
        tracker.recordDamage(PLAYER_ID, "FIRE", 1_000L);

        tracker.clear(PLAYER_ID);

        assertThat(tracker.attacker(PLAYER_ID, 1_000L, 5_000L)).isEmpty();
        assertThat(tracker.lastDamageType(PLAYER_ID, 1_000L, 5_000L)).isEmpty();
    }
}
