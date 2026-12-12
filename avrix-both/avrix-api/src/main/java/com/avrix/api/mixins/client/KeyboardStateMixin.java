package com.avrix.api.mixins.client;

import com.avrix.api.ui.UiRuntime;
import org.lwjglx.input.KeyCodes;
import org.lwjglx.input.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import zombie.input.KeyboardState;

/**
 * Filters overlay-owned keys out of {@link KeyboardState}'s native input snapshot.
 */
@Mixin(KeyboardState.class)
abstract class KeyboardStateMixin {
    @Redirect(
            method = "poll()V",
            at = @At(value = "INVOKE", target = "Lorg/lwjglx/input/Keyboard;isKeyDown(I)Z"),
            require = 1,
            allow = 1
    )
    private boolean avrixSampleUnownedKey(int key) {
        return Keyboard.isKeyDown(key) && !UiRuntime.ownsKey(KeyCodes.toGlfwKey(key));
    }
}
