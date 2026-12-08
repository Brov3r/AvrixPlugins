package io.github.brov3r.avrixexample.mixin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Example mixin that logs Lua events triggered by {@code zombie.Lua.LuaEventManager}.
 */
@Mixin(targets = "zombie.Lua.LuaEventManager")
public class LuaEventManagerMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger(LuaEventManagerMixin.class);

    /**
     * Logs the name of every triggered Lua event at the start of the target method.
     *
     * @param eventName name of the triggered Lua event
     * @param callback  injection callback
     */
    @Inject(method = "triggerEvent(Ljava/lang/String;)V", at = @At("HEAD"))
    private void onTriggerEvent(String eventName, CallbackInfo callback) {
        LOGGER.info("Avrix example intercepted Lua event: [{}]", eventName);
    }
}
