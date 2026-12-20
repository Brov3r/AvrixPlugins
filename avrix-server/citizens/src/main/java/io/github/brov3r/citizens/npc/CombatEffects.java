package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.SafehouseUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.CombatManager;
import zombie.characters.BodyDamage.BodyDamage;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.NetworkCharacterAI;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.network.ServerOptions;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Applies abstract RPG health damage to validated zombie and player targets.
 * <p>
 * The player path re-verifies the exact active target, PVP rules, and conservative safehouse
 * location exclusions before mutating vanilla body damage. The zombie path keeps a bounded,
 * expiring damage ledger in vanilla health units and invokes vanilla death once at zero.
 */
final class CombatEffects {

    private static final Logger LOGGER = LoggerFactory.getLogger(CombatEffects.class);

    /**
     * Maximum number of zombie ledger entries retained at any time.
     */
    static final int MAX_TRACKED_ZOMBIES = 256;

    /**
     * Lifetime in milliseconds of an inactive zombie damage ledger entry.
     */
    static final long ENTRY_TTL_MILLIS = 10_000L;

    static final float DAMAGE_SCALE = 100.0f;
    private static final float HEALTH_TOLERANCE = 0.00001f;

    private final Map<ZombieKey, LedgerEntry> ledger = new LinkedHashMap<>();
    private boolean applying;

    /**
     * Creates an empty combat effects instance.
     */
    CombatEffects() {
    }

    /**
     * Applies RPG damage to one validated zombie target.
     *
     * @param target zombie to damage
     * @param damage positive abstract RPG damage amount
     * @param now current time in milliseconds
     * @return true when the damage was applied or the target was killed
     */
    boolean zombie(IsoZombie target, int damage, long now) {
        if (target == null) {
            return false;
        }
        return zombie(new GameZombieTarget(target), damage, now);
    }

    /**
     * Applies RPG damage to one abstract zombie target using the bounded damage ledger.
     * <p>
     * The target is revalidated on every call. The actual positive finite vanilla health is
     * combined conservatively with the ledger remainder and reduced by {@code damage / 100}.
     * Once the remaining health reaches zero within floating-point tolerance, vanilla death is
     * invoked exactly once.
     *
     * @param target zombie target abstraction
     * @param damage positive abstract RPG damage amount
     * @param now current time in milliseconds
     * @return true when the damage was applied or the target was killed
     */
    synchronized boolean zombie(ZombieTarget target, int damage, long now) {
        if (target == null || damage <= 0) {
            return false;
        }
        if (applying) {
            return false;
        }
        applying = true;
        try {
            short onlineId;
            int instanceId;
            int identity;
            try {
                onlineId = target.onlineId();
                instanceId = target.instanceId();
                identity = target.identityHash();
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to read zombie identity for RPG damage", e);
                return false;
            }
            ZombieKey key = new ZombieKey(onlineId, instanceId, identity);
            evictExpired(now);
            evictOtherGenerations(onlineId, key);
            boolean active;
            try {
                active = target.active();
            } catch (RuntimeException e) {
                ledger.remove(key);
                LOGGER.warn("Failed to validate zombie {} for RPG damage", onlineId, e);
                return false;
            }
            if (!active) {
                ledger.remove(key);
                return false;
            }
            float realHealth;
            try {
                realHealth = target.health();
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to read health of zombie {} for RPG damage", onlineId, e);
                return false;
            }
            if (!Float.isFinite(realHealth) || realHealth <= 0f) {
                ledger.remove(key);
                return false;
            }
            LedgerEntry existing = ledger.get(key);
            float base = existing == null
                    ? realHealth : Math.min(existing.remaining, realHealth);
            float remaining = base - (float) damage / DAMAGE_SCALE;
            if (remaining <= HEALTH_TOLERANCE) {
                ledger.remove(key);
                try {
                    target.setHealth(0f);
                    target.die();
                    LOGGER.debug("Citizen strike killed zombie {} at {} HP", onlineId, base);
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to kill zombie {} with RPG damage", onlineId, e);
                    return false;
                }
                return true;
            }
            try {
                target.setHealth(remaining);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to apply RPG damage to zombie {}", onlineId, e);
                return false;
            }
            ledger.remove(key);
            ledger.put(key, new LedgerEntry(remaining, now));
            LOGGER.debug("Citizen strike on zombie {}: observed={}, previous={}, remaining={}",
                    onlineId, realHealth, base, remaining);
            enforceCapacity();
            return true;
        } finally {
            applying = false;
        }
    }

    /**
     * Applies RPG damage to one validated player target.
     *
     * @param actor player or citizen performing the attack
     * @param target victim player to damage
     * @param damage positive abstract RPG damage amount
     * @return true when the target damage was applied and synchronized
     */
    boolean player(IsoPlayer actor, IsoPlayer target, int damage) {
        if (actor == null || target == null || damage <= 0) {
            return false;
        }
        try {
            if (!canDamagePlayer(actor, target)) {
                return false;
            }
            BodyDamage bodyDamage = target.getBodyDamage();
            NetworkCharacterAI networkAI = target.getNetworkCharacterAI();
            if (bodyDamage == null || networkAI == null) {
                return false;
            }
            return applyPlayerDamage(damage,
                    value -> bodyDamage.ReduceGeneralHealth((float) value),
                    bodyDamage::calculateOverallHealth,
                    networkAI::syncHealth);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to apply RPG damage to player", e);
            return false;
        }
    }

    /**
     * Applies one player damage mutation guarded against synchronous reentry and failure.
     *
     * @param damage positive abstract RPG damage amount
     * @param reduce callback applying general health reduction
     * @param calculate callback recalculating overall body health
     * @param sync callback synchronizing health with the client
     * @return true when every mutation step completed
     */
    synchronized boolean applyPlayerDamage(int damage, IntConsumer reduce,
                                           Runnable calculate, Runnable sync) {
        if (damage <= 0 || reduce == null || calculate == null || sync == null) {
            return false;
        }
        if (applying) {
            return false;
        }
        applying = true;
        try {
            reduce.accept(damage);
            calculate.run();
            sync.run();
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to mutate player health with RPG damage", e);
            return false;
        } finally {
            applying = false;
        }
    }

    /**
     * Clears all tracked zombie damage ledger entries.
     */
    synchronized void clear() {
        ledger.clear();
    }

    /**
     * Returns the number of currently retained zombie ledger entries.
     *
     * @return tracked zombie ledger entry count
     */
    synchronized int trackedCount() {
        return ledger.size();
    }

    private static boolean canDamagePlayer(IsoPlayer actor, IsoPlayer target) {
        if (actor == null || target == null || actor == target
                || actor.getOnlineID() == target.getOnlineID()) {
            return false;
        }
        if (!GameServer.server) {
            return false;
        }
        ServerOptions options = ServerOptions.getInstance();
        if (options == null || !options.pvp.getValue()) {
            return false;
        }
        if (!isExactActivePlayer(target)) {
            return false;
        }
        if (!actor.isAlive() || actor.isDead() || actor.isGodMod() || actor.isAnimal()) {
            return false;
        }
        if (!CombatManager.checkPVP(actor, target, false)) {
            return false;
        }
        return !inSafehouse(actor) && !inSafehouse(target);
    }

    private static boolean isExactActivePlayer(IsoPlayer target) {
        if (target == null) {
            return false;
        }
        if (Followers.activeConnection(target) == null) {
            return false;
        }
        return target.isAlive() && !target.isDead()
                && !target.isGodMod() && !target.isAnimal();
    }

    private static boolean inSafehouse(IsoPlayer player) {
        if (player == null) {
            return true;
        }
        float x = player.getX();
        float y = player.getY();
        if (!Float.isFinite(x) || !Float.isFinite(y)) {
            return true;
        }
        return SafehouseUtils.getAt(x, y) != null;
    }

    private static boolean isExpired(long now, long updatedAt) {
        if (now < updatedAt) {
            return true;
        }
        long elapsed = now - updatedAt;
        return elapsed < 0 || elapsed >= ENTRY_TTL_MILLIS;
    }

    private void evictExpired(long now) {
        Iterator<Map.Entry<ZombieKey, LedgerEntry>> iterator = ledger.entrySet().iterator();
        while (iterator.hasNext()) {
            if (isExpired(now, iterator.next().getValue().updatedAt)) {
                iterator.remove();
            }
        }
    }

    private void evictOtherGenerations(short onlineId, ZombieKey keep) {
        Iterator<ZombieKey> iterator = ledger.keySet().iterator();
        while (iterator.hasNext()) {
            ZombieKey key = iterator.next();
            if (key.onlineId == onlineId && !key.equals(keep)) {
                iterator.remove();
            }
        }
    }

    private void enforceCapacity() {
        Iterator<ZombieKey> iterator = ledger.keySet().iterator();
        while (ledger.size() > MAX_TRACKED_ZOMBIES && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    /**
     * Testable abstraction of one zombie target used by the damage ledger.
     */
    interface ZombieTarget {

        /**
         * Returns the current online slot identifier.
         *
         * @return signed online slot identifier
         */
        short onlineId();

        /**
         * Returns the runtime zombie instance identifier.
         *
         * @return runtime instance identifier
         */
        int instanceId();

        /**
         * Returns a runtime identity discriminator for the zombie object.
         *
         * @return identity discriminator
         */
        int identityHash();

        /**
         * Revalidates that the exact zombie is loaded, slotted, and alive.
         *
         * @return true when the target is currently valid for damage
         */
        boolean active();

        /**
         * Returns the current real vanilla health.
         *
         * @return real current health
         */
        float health();

        /**
         * Sets the real vanilla health.
         *
         * @param health new health value
         */
        void setHealth(float health);

        /**
         * Invokes vanilla zombie death.
         */
        void die();
    }

    /**
     * Identity and generation key for one zombie ledger entry.
     *
     * @param onlineId signed online slot identifier
     * @param instanceId runtime zombie instance identifier
     * @param identityHash runtime identity discriminator
     */
    private record ZombieKey(short onlineId, int instanceId, int identityHash) {
    }

    private static final class LedgerEntry {

        private final float remaining;
        private final long updatedAt;

        private LedgerEntry(float remaining, long updatedAt) {
            this.remaining = remaining;
            this.updatedAt = updatedAt;
        }
    }

    private static final class GameZombieTarget implements ZombieTarget {

        private final IsoZombie zombie;

        private GameZombieTarget(IsoZombie zombie) {
            this.zombie = zombie;
        }

        /**
         * Returns the zombie online slot identifier.
         *
         * @return signed online slot identifier
         */
        @Override
        public short onlineId() {
            return zombie.getOnlineID();
        }

        /**
         * Returns the zombie runtime instance identifier.
         *
         * @return runtime instance identifier
         */
        @Override
        public int instanceId() {
            return zombie.getID();
        }

        /**
         * Returns the runtime identity discriminator of the zombie object.
         *
         * @return identity discriminator
         */
        @Override
        public int identityHash() {
            return System.identityHashCode(zombie);
        }

        /**
         * Revalidates that the exact zombie is loaded, slotted, alive, and not invulnerable.
         *
         * @return true when the zombie may be damaged
         */
        @Override
        public boolean active() {
            ServerMap map = ServerMap.instance;
            if (map == null || map.zombieMap == null) {
                return false;
            }
            short onlineId = zombie.getOnlineID();
            return onlineId != -1
                    && zombie.isAlive()
                    && !zombie.isDead()
                    && !zombie.isFakeDead()
                    && !zombie.isInvulnerable()
                    && map.zombieMap.get(onlineId) == zombie
                    && LocalPerception.validZombie(zombie, map);
        }

        /**
         * Returns the current vanilla zombie health.
         *
         * @return current vanilla health
         */
        @Override
        public float health() {
            return zombie.getHealth();
        }

        /**
         * Sets the vanilla zombie health.
         *
         * @param health new vanilla health value
         */
        @Override
        public void setHealth(float health) {
            zombie.setHealth(health);
        }

        /**
         * Invokes vanilla zombie death.
         */
        @Override
        public void die() {
            zombie.die();
        }
    }
}
