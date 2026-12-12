package com.avrix.api.mixins.client;

import com.avrix.api.ui.UiRuntime;
import org.lwjglx.input.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import zombie.input.MouseState;

/**
 * Filters overlay-owned buttons out of {@link MouseState}'s native input snapshot.
 */
@Mixin(MouseState.class)
public class MouseMixin {
    private MouseMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Redirect(
            method = "poll()V",
            at = @At(value = "INVOKE", target = "Lorg/lwjglx/input/Mouse;isButtonDown(I)Z"),
            require = 1,
            allow = 1
    )
    private boolean avrixSampleUnownedButton(int button) {
        return !UiRuntime.ownsButton(button) && Mouse.isButtonDown(button);
    }
}
