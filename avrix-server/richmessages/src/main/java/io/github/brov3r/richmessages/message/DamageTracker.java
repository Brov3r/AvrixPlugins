package io.github.brov3r.richmessages.message;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Keeps short-lived supplemental damage context for a character.
 * <p>
 * Characters are used as weak keys, so an abandoned record cannot keep a character alive.
 * The recorded attacker is also held weakly; attacker details are only usable while that
 * character is still reachable. Operations are synchronized because death attribution can
 * be published on a native thread while hits are recorded on the game thread.
 *
 * @param <K> character type used as the victim key
 * @param <A> character type recorded as the attacker
 */
final class DamageTracker<K, A> {
    private final Map<K, Record<A>> records = new WeakHashMap<>();

    /**
     * Records a weapon hit, the weapon used, and the distance at the moment of the hit.
     *
     * @param victim    character that received the hit
     * @param attacker  character that landed the hit
     * @param weapon    display name of the weapon used for the hit
     * @param distance  distance in tiles at the moment of the hit
     * @param nowMillis current time in milliseconds
     */
    synchronized void recordWeaponHit(K victim, A attacker, String weapon, float distance, long nowMillis) {
        Record<A> record = records.computeIfAbsent(victim, key -> new Record<>());
        record.updateAttacker(attacker, nowMillis);
        record.updateWeapon(weapon, distance);
        record.updateDamageType("WEAPONHIT", nowMillis);
    }

    /**
     * Records the most recent damage type without replacing the previously captured hit details.
     *
     * @param victim     character that received damage
     * @param damageType game damage type such as {@code FIRE} or {@code FALLDOWN}
     * @param nowMillis  current time in milliseconds
     */
    synchronized void recordDamage(K victim, String damageType, long nowMillis) {
        records.computeIfAbsent(victim, key -> new Record<>()).updateDamageType(damageType, nowMillis);
    }

    /**
     * Removes and returns the context for a victim when at least one part of it is still recent.
     * <p>
     * The record is always removed, even when it has expired, so death handling cannot leave
     * stale data behind for the next life.
     *
     * @param victim    character whose context should be consumed
     * @param nowMillis current time in milliseconds
     * @param ttlMillis maximum accepted age of the attacker or damage report
     * @return recent context, or empty when nothing recent was recorded
     */
    synchronized Optional<Context<A>> consume(K victim, long nowMillis, long ttlMillis) {
        Record<A> record = records.remove(victim);
        if (record == null) {
            return Optional.empty();
        }

        Context<A> context = record.toContext();
        if (!context.attackerRecent(nowMillis, ttlMillis) && !context.damageRecent(nowMillis, ttlMillis)) {
            return Optional.empty();
        }
        return Optional.of(context);
    }

    /**
     * Forgets all context for one character, for example when the player disconnects.
     *
     * @param victim character whose context should be removed
     */
    synchronized void clear(K victim) {
        records.remove(victim);
    }

    private static boolean isExpired(long recordedAt, long nowMillis, long ttlMillis) {
        return nowMillis < recordedAt || nowMillis - recordedAt > ttlMillis;
    }

    /**
     * Immutable context captured around a hit or damage event.
     *
     * @param attacker   character that landed the hit, or {@code null}
     * @param attackerAt time of the hit in milliseconds
     * @param weapon     weapon display name captured at the hit
     * @param distance   distance in tiles captured at the hit
     * @param damageType most recent game damage type, or {@code null}
     * @param damageAt   time of the most recent damage type in milliseconds
     * @param <A>        attacker character type
     */
    record Context<A>(
            A attacker,
            long attackerAt,
            String weapon,
            float distance,
            String damageType,
            long damageAt
    ) {

        /**
         * Checks whether the recorded hit belongs to the supplied attributed killer and is still recent.
         *
         * @param killer    character named by the death attribution
         * @param nowMillis current time in milliseconds
         * @param ttlMillis maximum accepted age of the hit
         * @return {@code true} only when the identity matches and the hit has not expired
         */
        boolean attributedTo(A killer, long nowMillis, long ttlMillis) {
            return killer != null && attacker == killer && attackerRecent(nowMillis, ttlMillis);
        }

        /**
         * Checks whether the recorded attacker is still within the accepted age.
         *
         * @param nowMillis current time in milliseconds
         * @param ttlMillis maximum accepted age of the hit
         * @return {@code true} when an attacker was recorded and is not older than the limit
         */
        boolean attackerRecent(long nowMillis, long ttlMillis) {
            return attacker != null && !isExpired(attackerAt, nowMillis, ttlMillis);
        }

        /**
         * Checks whether the recorded damage type is still within the accepted age.
         *
         * @param nowMillis current time in milliseconds
         * @param ttlMillis maximum accepted age of the damage type
         * @return {@code true} when a damage type was recorded and is not older than the limit
         */
        boolean damageRecent(long nowMillis, long ttlMillis) {
            return damageType != null && !isExpired(damageAt, nowMillis, ttlMillis);
        }
    }

    private static final class Record<A> {
        private WeakReference<A> attacker;
        private long attackerAt;
        private String weapon = "";
        private float distance;
        private String damageType;
        private long damageAt;

        private void updateAttacker(A value, long nowMillis) {
            attacker = value == null ? null : new WeakReference<>(value);
            attackerAt = nowMillis;
        }

        private void updateWeapon(String value, float tiles) {
            weapon = value == null ? "" : value;
            distance = tiles;
        }

        private void updateDamageType(String value, long nowMillis) {
            damageType = value;
            damageAt = nowMillis;
        }

        private Context<A> toContext() {
            return new Context<>(
                    attacker == null ? null : attacker.get(),
                    attackerAt,
                    weapon,
                    distance,
                    damageType,
                    damageAt
            );
        }
    }
}
