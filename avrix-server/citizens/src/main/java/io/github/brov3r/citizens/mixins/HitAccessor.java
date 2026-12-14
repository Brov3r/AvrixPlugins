package io.github.brov3r.citizens.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.CombatManager;
import zombie.network.fields.hit.Hit;

/**
 * Accessor mixin exposing rolled damage flags and hit data of {@link Hit}.
 */
@Mixin(value = Hit.class, remap = false)
public interface HitAccessor {

    /**
     * Returns whether the rolled hit ignores damage.
     *
     * @return true when the hit ignores damage, false otherwise
     */
    @Accessor(value = "isIgnoreDamage", remap = false)
    boolean isIgnoreDamage();

    /**
     * Returns the server-rolled hit data attached to this hit.
     *
     * @return rolled hit data, or null before rolling or after a failed roll
     */
    @Accessor(value = "hitData", remap = false)
    CombatManager.HitData getHitData();
}
