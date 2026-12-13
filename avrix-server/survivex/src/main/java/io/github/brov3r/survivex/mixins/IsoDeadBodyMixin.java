package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.world.CleanupCommands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import se.krka.kahlua.vm.KahluaTable;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.iso.objects.IsoDeadBody;

/**
 * Mixin for {@link IsoDeadBody} that confirms the origin of a new corpse.
 * <p>
 * The hook runs at the return of {@code IsoDeadBody(IsoGameCharacter, boolean, boolean)}, after the
 * body copied the mod data of the dying character. A marker is written only when the character is a
 * zombie that is not a reanimated player and the body is not rebuilt from an existing corpse.
 * A body created with {@code wasCorpseAlready} comes from a corpse item or a randomized story body
 * and may carry arbitrary mod data keys, so it is never confirmed. For every other case the marker
 * is removed, so a reanimated player corpse keeps the copied marker of its former body only until
 * the next death and can never be removed by the corpse cleanup command.
 */
@Mixin(value = IsoDeadBody.class, remap = false)
public class IsoDeadBodyMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private IsoDeadBodyMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Marks or unmarks a freshly constructed dead body.
     *
     * @param character            character whose corpse is being created
     * @param wasCorpseAlready     whether the character was already a corpse
     * @param addToSquareAndWorld  whether the body is added to its square and the world
     * @param callback             injection callback provided by the mixin framework
     */
    @Inject(
            method = "<init>(Lzombie/characters/IsoGameCharacter;ZZ)V",
            at = @At("RETURN"),
            require = 1,
            allow = 1
    )
    private void survivex$confirmCorpseOrigin(IsoGameCharacter character, boolean wasCorpseAlready,
                                              boolean addToSquareAndWorld, CallbackInfo callback) {
        IsoDeadBody body = (IsoDeadBody) (Object) this;
        KahluaTable modData = body.getModData();
        if (character instanceof IsoZombie zombie && !zombie.isReanimatedPlayer() && !wasCorpseAlready) {
            modData.rawset(CleanupCommands.ZOMBIE_CORPSE_MARKER, Boolean.TRUE);
        } else {
            modData.rawset(CleanupCommands.ZOMBIE_CORPSE_MARKER, null);
        }
    }
}
