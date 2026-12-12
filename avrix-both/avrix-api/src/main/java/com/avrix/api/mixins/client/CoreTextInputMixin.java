package com.avrix.api.mixins.client;

import com.avrix.api.ui.AvrixUi;
import org.lwjglx.input.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import zombie.core.Core;

/**
 * Keeps {@link Core}'s native text field from processing queued input while LixUI owns focus.
 */
@Mixin(Core.class)
abstract class CoreTextInputMixin {
    @Redirect(
            method = "updateKeyboard()V",
            at = @At(value = "INVOKE", target = "Lorg/lwjglx/input/Keyboard;getEventKeyState()Z"),
            require = 1,
            allow = 1
    )
    private boolean avrixAcceptTextInput() {
        // Core still advances its queue, so events cannot be replayed after the overlay loses focus.
        return !AvrixUi.isKeyboardCaptured() && Keyboard.getEventKeyState();
    }
}
