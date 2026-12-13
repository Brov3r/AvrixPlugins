package io.github.brov3r.survivex.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brov3r.survivex.player.KillCounters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.characters.CharacterDiedListener;
import zombie.characters.IsoGameCharacter;
import zombie.inventory.types.HandWeapon;

/**
 * Mixin for {@link IsoGameCharacter} that reports a zombie killed by a player.
 * <p>
 * The wrapper covers the {@code setOnKillDone(boolean)} call inside
 * {@code Kill(IsoGameCharacter, HandWeapon, boolean, CharacterDiedListener)}, after the kill itself
 * and before the flag is committed. Avrix API wraps the same call to attribute player deaths; both
 * wrappers delegate with {@code original.call} exactly once, so the two hooks chain instead of
 * replacing each other. A kill is reported only when the flag was not committed before the call and
 * is committed afterwards, which skips repeated kill calls on a character that already died.
 */
@Mixin(value = IsoGameCharacter.class, remap = false)
public class ZombieKillMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ZombieKillMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Counts the kill when the killed character becomes a zombie with a committed kill flag.
     *
     * @param character killed character whose kill flag is being changed
     * @param done      kill flag value requested by the game
     * @param original  original flag update, invoked exactly once
     * @param killer    character supplied by the kill operation, or {@code null}
     * @param weapon    weapon supplied by the kill operation, or {@code null}
     * @param gory      whether the kill uses gore
     * @param listener  death listener supplied by the kill operation, or {@code null}
     */
    @WrapOperation(
            method = "Kill(Lzombie/characters/IsoGameCharacter;Lzombie/inventory/types/HandWeapon;"
                    + "ZLzombie/characters/CharacterDiedListener;)V",
            at = @At(value = "INVOKE", target = "Lzombie/characters/IsoGameCharacter;setOnKillDone(Z)V"),
            require = 1,
            allow = 1
    )
    private void survivex$countZombieKill(
            IsoGameCharacter character, boolean done, Operation<Void> original, IsoGameCharacter killer,
            HandWeapon weapon, boolean gory, CharacterDiedListener listener
    ) {
        boolean wasPending = character != null && !character.isOnKillDone();
        original.call(character, done);
        if (wasPending && done && character.isOnKillDone()) {
            KillCounters.recordZombieKill(character, killer);
        }
    }
}
