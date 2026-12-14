package io.github.brov3r.citizens.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.characters.IsoGameCharacter;
import zombie.network.fields.character.CharacterID;

/**
 * Accessor mixin exposing character type and character binding fields of {@link CharacterID}.
 */
@Mixin(value = CharacterID.class, remap = false)
public interface CharacterIdAccessor {

    /**
     * Returns the encoded character type of this identifier.
     *
     * @return encoded character type
     */
    @Accessor(value = "type", remap = false)
    CharacterID.CharacterType getType();

    /**
     * Binds a resolved character instance to this identifier.
     *
     * @param character character instance to bind, or null to clear the binding
     */
    @Accessor(value = "character", remap = false)
    void setCharacter(IsoGameCharacter character);
}
