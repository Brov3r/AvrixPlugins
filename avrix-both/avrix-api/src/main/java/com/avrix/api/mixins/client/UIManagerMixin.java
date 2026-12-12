package com.avrix.api.mixins.client;

import com.avrix.api.ui.UiRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import zombie.ui.UIManager;

/**
 * Suppresses {@link UIManager}'s hover callbacks and world picking under the overlay.
 */
@Mixin(UIManager.class)
public class UIManagerMixin {
    private UIManagerMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @ModifyArg(
            method = "update()V",
            at = @At(value = "INVOKE", target = "Lzombie/ui/UIManager;updateMouseMove(IIZ)Z"),
            index = 2,
            require = 1,
            allow = 1
    )
    private static boolean avrixConsumeHover(boolean consumed) {
        if (UiRuntime.blocksGameHover()) {
            UIManager.setPicked(null);
            return true;
        }
        return consumed;
    }
}
