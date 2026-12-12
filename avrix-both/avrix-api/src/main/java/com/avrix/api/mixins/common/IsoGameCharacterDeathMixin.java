package com.avrix.api.mixins.common;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.characters.CharacterDiedListener;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.types.HandWeapon;
import zombie.network.GameClient;

/**
 * Publishes player death attribution when {@link IsoGameCharacter} commits its kill flag.
 */
@Mixin(value = IsoGameCharacter.class, remap = false)
public class IsoGameCharacterDeathMixin {

    private IsoGameCharacterDeathMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapOperation(
            method = "Kill(Lzombie/characters/IsoGameCharacter;Lzombie/inventory/types/HandWeapon;"
                    + "ZLzombie/characters/CharacterDiedListener;)V",
            at = @At(value = "INVOKE", target = "Lzombie/characters/IsoGameCharacter;setOnKillDone(Z)V"),
            require = 1,
            allow = 1
    )
    void avrix$attributeDeath(
            IsoGameCharacter character, boolean done, Operation<Void> original, IsoGameCharacter killer,
            HandWeapon weapon, boolean gory, CharacterDiedListener diedListener
    ) {
        if (!done || GameClient.client || !EventManager.hasListeners(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
                || !(character instanceof IsoPlayer victim) || victim instanceof IsoAnimal || victim.isOnKillDone()) {
            original.call(character, done);
            return;
        }

        original.call(character, done);
        if (victim.isOnKillDone() && victim.isDead()) {
            EventManager.publish(AvrixEvents.PLAYER_DEATH_ATTRIBUTED, victim, killer);
        }
    }
}
