package com.avrix.api.mixins.client;

import com.avrix.api.ui.AvrixUi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.opengl.RenderThread;

/**
 * Closes the overlay before {@link RenderThread} releases its current OpenGL context at exit.
 */
@Mixin(RenderThread.class)
abstract class RenderThreadMixin {
    @Inject(
            method = "renderLoop()V",
            at = @At(value = "INVOKE", target = "Lzombie/core/opengl/RenderThread;releaseContextReentrant()V"),
            require = 1,
            allow = 1
    )
    private static void avrixCloseOverlay(CallbackInfo callback) {
        AvrixUi.shutdown();
    }
}
