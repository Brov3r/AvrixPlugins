package io.github.brov3r.richmessages.message;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DamageTrackerTest {
    private static final long TTL = 5_000L;

    @Test
    void consumesCapturedHitOnce() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();
        Object victim = new Object();

        tracker.recordWeaponHit(victim, "Alice", "Bat", 1.5f, 1_000L);

        DamageTracker.Context<String> context = tracker.consume(victim, 2_000L, TTL).orElseThrow();
        assertThat(context.attacker()).isEqualTo("Alice");
        assertThat(context.weapon()).isEqualTo("Bat");
        assertThat(context.distance()).isEqualTo(1.5f);
        assertThat(tracker.consume(victim, 2_000L, TTL)).isEmpty();
    }

    @Test
    void expiredHitIsRemovedAndCannotContributeToTheNextLife() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();
        Object victim = new Object();
        tracker.recordWeaponHit(victim, "Alice", "Bat", 1.0f, 1_000L);

        assertThat(tracker.consume(victim, 6_001L, TTL)).isEmpty();

        tracker.recordDamage(victim, "FIRE", 6_002L);
        DamageTracker.Context<String> context = tracker.consume(victim, 6_003L, TTL).orElseThrow();
        assertThat(context.attacker()).isNull();
        assertThat(context.damageType()).isEqualTo("FIRE");
    }

    @Test
    void mismatchedAttackerIsNotAccepted() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();
        Object victim = new Object();
        tracker.recordWeaponHit(victim, "Alice", "Bat", 1.0f, 1_000L);

        DamageTracker.Context<String> context = tracker.consume(victim, 2_000L, TTL).orElseThrow();

        assertThat(context.attributedTo("Bob", 2_000L, TTL)).isFalse();
        assertThat(context.attributedTo("Alice", 2_000L, TTL)).isTrue();
    }

    @Test
    void fireAfterHitKeepsHitDetailsButExpiresTheAttacker() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();
        Object victim = new Object();
        tracker.recordWeaponHit(victim, "Alice", "Bat", 2.5f, 1_000L);
        tracker.recordDamage(victim, "FIRE", 3_000L);

        DamageTracker.Context<String> context = tracker.consume(victim, 6_001L, TTL).orElseThrow();

        assertThat(context.weapon()).isEqualTo("Bat");
        assertThat(context.distance()).isEqualTo(2.5f);
        assertThat(context.damageType()).isEqualTo("FIRE");
        assertThat(context.damageRecent(6_001L, TTL)).isTrue();
        assertThat(context.attackerRecent(6_001L, TTL)).isFalse();
        assertThat(context.attributedTo("Alice", 6_001L, TTL)).isFalse();
    }

    @Test
    void distinctLivesKeepSeparateContext() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();
        Object firstLife = new Object();
        Object secondLife = new Object();
        tracker.recordWeaponHit(firstLife, "Alice", "Bat", 1.0f, 1_000L);

        assertThat(tracker.consume(secondLife, 2_000L, TTL)).isEmpty();

        assertThat(tracker.consume(firstLife, 2_000L, TTL).orElseThrow().attacker()).isEqualTo("Alice");
    }

    @Test
    void unknownCharacterHasNoRecordedDamage() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();

        assertThat(tracker.consume(new Object(), 1_000L, TTL)).isEmpty();
    }

    @Test
    void clearForgetsEverythingForOneCharacter() {
        DamageTracker<Object, String> tracker = new DamageTracker<>();
        Object victim = new Object();
        tracker.recordWeaponHit(victim, "Alice", "Bat", 1.0f, 1_000L);
        tracker.recordDamage(victim, "FIRE", 1_000L);

        tracker.clear(victim);

        assertThat(tracker.consume(victim, 1_000L, TTL)).isEmpty();
    }
}
