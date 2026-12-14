package io.github.brov3r.citizens.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.network.fields.hit.Hit;
import zombie.network.packets.hit.PlayerHit;

import java.util.List;

/**
 * Accessor mixin exposing the mutable hit list of {@link PlayerHit}.
 */
@Mixin(value = PlayerHit.class, remap = false)
public interface PlayerHitAccessor {

    /**
     * Returns the mutable hit list carried by this player hit packet.
     *
     * @return mutable hit list of the player hit packet
     */
    @Accessor(value = "hits", remap = false)
    List<Hit> getHits();
}
