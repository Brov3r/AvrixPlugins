package io.github.brov3r.richmessages.message;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Keeps short-lived damage context for one player.
 *
 * @param <A> type of the recorded attacker
 */
final class DamageTracker<A> {
    private final Map<Short, Record<A>> records = new HashMap<>();

    /**
     * Records a weapon hit and its attacker.
     *
     * @param victimId victim online id
     * @param attacker attacker associated with the hit
     * @param nowMillis current time in milliseconds
     */
    void recordWeaponHit(short victimId, A attacker, long nowMillis) {
        records.computeIfAbsent(victimId, key -> new Record<>()).updateAttacker(attacker, nowMillis);
        records.get(victimId).updateDamageType("WEAPONHIT", nowMillis);
    }

    /**
     * Records the most recent damage type.
     *
     * @param victimId   victim online id
     * @param damageType game damage type such as {@code FIRE} or {@code FALLDOWN}
     * @param nowMillis  current time in milliseconds
     */
    void recordDamage(short victimId, String damageType, long nowMillis) {
        records.computeIfAbsent(victimId, key -> new Record<>()).updateDamageType(damageType, nowMillis);
    }

    /**
     * Returns the attacker when the recorded hit is still recent.
     *
     * @param victimId victim online id
     * @param nowMillis current time in milliseconds
     * @param ttlMillis maximum accepted age of the hit
     * @return recent attacker, or empty when no recent hit exists
     */
    Optional<A> attacker(short victimId, long nowMillis, long ttlMillis) {
        Record<A> record = records.get(victimId);
        if (record == null || record.attacker == null || isExpired(record.attackerAt, nowMillis, ttlMillis)) {
            return Optional.empty();
        }
        return Optional.of(record.attacker);
    }

    /**
     * Returns the most recent damage type when it is still recent.
     *
     * @param victimId victim online id
     * @param nowMillis current time in milliseconds
     * @param ttlMillis maximum accepted age of the damage
     * @return recent damage type, or empty when no recent damage exists
     */
    Optional<String> lastDamageType(short victimId, long nowMillis, long ttlMillis) {
        Record<A> record = records.get(victimId);
        if (record == null || record.damageType == null || isExpired(record.damageAt, nowMillis, ttlMillis)) {
            return Optional.empty();
        }
        return Optional.of(record.damageType);
    }

    /**
     * Forgets all damage context for one player.
     *
     * @param victimId victim online id
     */
    void clear(short victimId) {
        records.remove(victimId);
    }

    private static boolean isExpired(long recordedAt, long nowMillis, long ttlMillis) {
        return nowMillis - recordedAt > ttlMillis;
    }

    private static final class Record<A> {
        private A attacker;
        private long attackerAt;
        private String damageType;
        private long damageAt;

        private void updateAttacker(A value, long nowMillis) {
            attacker = value;
            attackerAt = nowMillis;
        }

        private void updateDamageType(String value, long nowMillis) {
            damageType = value;
            damageAt = nowMillis;
        }
    }
}
