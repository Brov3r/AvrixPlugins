package com.avrix.api.mixins.client;

import com.avrix.api.ui.UiRuntime;
import com.lixui.input.event.PointerPressed;
import com.lixui.input.event.PointerScrolled;
import com.lixui.widget.Widget;
import com.lixui.widget.WidgetManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reports LixUI's actual pointer hit and wheel consumption to the overlay input router.
 */
@Mixin(value = WidgetManager.class, remap = false)
abstract class WidgetManagerMixin {
    @Shadow
    private Widget hovered;

    @Inject(
            method = "pointerPressed(Lcom/lixui/input/event/PointerPressed;)V",
            at = @At(value = "INVOKE", target = "Lcom/lixui/widget/TooltipOverlay;hide()V"),
            require = 1,
            allow = 1
    )
    private void avrixReportPointerTarget(PointerPressed event, CallbackInfo callback) {
        UiRuntime.recordConsumption((WidgetManager) (Object) this, event, hovered != null);
    }

    @Inject(
            method = "bubblePointerScroll(Lcom/lixui/widget/Widget;Lcom/lixui/input/event/PointerScrolled;)Z",
            at = @At("RETURN"),
            require = 1,
            allow = 1
    )
    private void avrixReportScroll(Widget target, PointerScrolled event, CallbackInfoReturnable<Boolean> callback) {
        UiRuntime.recordConsumption((WidgetManager) (Object) this, event, callback.getReturnValueZ());
    }
}
