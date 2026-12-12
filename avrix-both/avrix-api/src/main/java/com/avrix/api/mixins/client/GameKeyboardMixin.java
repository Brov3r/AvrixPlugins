package com.avrix.api.mixins.client;

import com.avrix.api.ui.AvrixUi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.input.GameKeyboard;
import zombie.input.Mouse;

/**
 * Suppresses held keyboard bindings on {@link GameKeyboard} as soon as the overlay gains focus.
 * The GLFW and keyboard snapshot hooks handle event ownership and paired releases.
 */
@Mixin(GameKeyboard.class)
public class GameKeyboardMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private GameKeyboardMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Reports raw key states as released while the overlay owns keyboard focus.
     *
     * @param key      key code
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "isKeyDownRaw(I)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void avrixBlockRawKey(int key, CallbackInfoReturnable<Boolean> callback) {
        if (AvrixUi.isKeyboardCaptured()) {
            callback.setReturnValue(false);
        }
    }

    /**
     * Reports bound key states as released while the overlay owns keyboard focus.
     *
     * @param key      key code
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "isKeyDown(I)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void avrixBlockKey(int key, CallbackInfoReturnable<Boolean> callback) {
        if (key < Mouse.BTN_OFFSET && AvrixUi.isKeyboardCaptured()) {
            callback.setReturnValue(false);
        }
    }
}
