package com.avrix.api.mixins.client;

import com.avrix.api.scheduler.SchedulerRuntime;
import com.avrix.api.ui.AvrixUi;
import com.avrix.api.ui.UiRuntime;
import org.lwjglx.opengl.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.opengl.RenderThread;

/**
 * Mixin for {@link Display} that runs render tasks and drives the LixUI overlay before each buffer swap.
 */
@Mixin(Display.class)
public class DisplayMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private DisplayMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Runs scheduled work, then advances and draws the overlay before the back buffer is swapped.
     *
     * @param processMessages whether the display also polls window messages
     * @param callback        injection callback provided by the mixin framework
     */
    @Inject(
            method = "update(Z)V",
            at = @At("HEAD")
    )
    private static void avrixRenderOverlay(boolean processMessages, CallbackInfo callback) {
        long window = Display.getWindow();
        if (Thread.currentThread() != RenderThread.renderThread || !Display.isCreated() || window == 0L) {
            return;
        }
        UiRuntime.prepareFrame(window);
        SchedulerRuntime.renderFrame();
        AvrixUi.frame();
    }

    @Inject(
            method = "processMessages()V",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwPollEvents()V", shift = At.Shift.AFTER),
            require = 1,
            allow = 1
    )
    private static void avrixFinishInput(CallbackInfo callback) {
        if (Thread.currentThread() == RenderThread.renderThread) {
            UiRuntime.finishInput();
        }
    }

    /**
     * Releases overlay resources before the game destroys its GLFW window.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "create()V",
            at = @At("HEAD")
    )
    private static void avrixBeforeDisplayRecreate(CallbackInfo callback) {
        AvrixUi.beforeDisplayRecreate();
    }

    /**
     * Releases window-bound resources during destruction, including the startup display fallback.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "destroy()V",
            at = @At("HEAD")
    )
    private static void avrixBeforeDisplayDestroy(CallbackInfo callback) {
        AvrixUi.beforeDisplayRecreate();
    }
}
