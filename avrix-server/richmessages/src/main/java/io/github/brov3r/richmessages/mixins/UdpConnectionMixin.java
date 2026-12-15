package io.github.brov3r.richmessages.mixins;

import com.avrix.api.events.EventManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.raknet.UdpConnection;

/**
 * Forwards connection disconnection descriptions to the RichMessages event pipeline.
 * <p>
 * Captures the description at the start of {@link UdpConnection#forceDisconnect(String)},
 * before vanilla cleanup or logging replaces or discards it, and publishes it as a
 * synchronous internal event for the plugin listener.
 */
@Mixin(value = UdpConnection.class, remap = false)
abstract class UdpConnectionMixin {

    /**
     * Publishes the disconnection description when a connection is force-disconnected.
     *
     * @param description disconnection reason provided by vanilla or a plugin
     * @param callback    mixin callback
     */
    @Inject(method = "forceDisconnect(Ljava/lang/String;)V", at = @At("HEAD"), require = 1, remap = false)
    private void richmessages$onForceDisconnect(String description, CallbackInfo callback) {
        EventManager.publish("RichMessages_ForceDisconnect", (UdpConnection) (Object) this, description);
    }
}
