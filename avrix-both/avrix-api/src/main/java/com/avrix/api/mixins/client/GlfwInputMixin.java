package com.avrix.api.mixins.client;

import com.avrix.api.ui.UiRuntime;
import com.lixui.glfw.GlfwInput;
import com.lixui.input.InputState;
import org.lwjgl.glfw.GLFW;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes events from {@link GlfwInput} before it forwards them to the host GLFW callbacks.
 */
@Mixin(value = GlfwInput.class, remap = false)
abstract class GlfwInputMixin {
    // LixUI 1.1 wraps the original queue in a predicate shared with the filtered adapter API.
    @Unique
    private InputState avrixInput;

    @Inject(
            method = "install(JLcom/lixui/input/InputState;)Lcom/lixui/glfw/GlfwInput;",
            at = @At("RETURN"),
            require = 1,
            allow = 1
    )
    private static void avrixRememberInput(long window, InputState input, CallbackInfoReturnable<GlfwInput> callback) {
        ((GlfwInputMixin) (Object) callback.getReturnValue()).avrixInput = input;
    }

    @Inject(
            method = "onMouseButton(JIII)V",
            at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
                    target = "Lcom/lixui/glfw/GlfwInput;previousMouseButton:Lorg/lwjgl/glfw/GLFWMouseButtonCallback;"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private void avrixRouteButton(long window, int button, int action, int modifiers, CallbackInfo callback) {
        if (button >= GLFW.GLFW_MOUSE_BUTTON_1 && button <= GLFW.GLFW_MOUSE_BUTTON_LAST
                && (action == GLFW.GLFW_PRESS || action == GLFW.GLFW_RELEASE)
                && UiRuntime.routeInput(avrixInput, -1)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "onScroll(JDD)V",
            at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
                    target = "Lcom/lixui/glfw/GlfwInput;previousScroll:Lorg/lwjgl/glfw/GLFWScrollCallback;"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private void avrixRouteScroll(long window, double x, double y, CallbackInfo callback) {
        if (UiRuntime.routeInput(avrixInput, -1)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "onKey(JIIII)V",
            at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
                    target = "Lcom/lixui/glfw/GlfwInput;previousKey:Lorg/lwjgl/glfw/GLFWKeyCallback;"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private void avrixRouteKey(long window, int key, int scanCode, int action, int modifiers, CallbackInfo callback) {
        if ((action == GLFW.GLFW_PRESS || action == GLFW.GLFW_RELEASE || action == GLFW.GLFW_REPEAT)
                && UiRuntime.routeInput(avrixInput, key)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "onChar(JI)V",
            at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
                    target = "Lcom/lixui/glfw/GlfwInput;previousChar:Lorg/lwjgl/glfw/GLFWCharCallback;"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private void avrixRouteChar(long window, int codepoint, CallbackInfo callback) {
        if (UiRuntime.routeInput(avrixInput, -1)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "onPreedit(JIJIJII)V",
            at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
                    target = "Lcom/lixui/glfw/GlfwInput;previousPreedit:Lorg/lwjgl/glfw/GLFWPreeditCallback;"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private void avrixRoutePreedit(CallbackInfo callback) {
        if (UiRuntime.routeInput(avrixInput, -1)) {
            callback.cancel();
        }
    }
}
