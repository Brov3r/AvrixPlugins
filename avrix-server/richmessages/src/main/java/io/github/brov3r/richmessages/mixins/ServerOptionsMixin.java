package io.github.brov3r.richmessages.mixins;

import io.github.brov3r.richmessages.MixinState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.network.ServerOptions;

/**
 * Hides the vanilla {@code ServerWelcomeMessage} while RichMessages sends its own MOTD.
 * <p>
 * The server publishes public options through {@link ServerOptions#getOption(String)}.
 * Returning an empty welcome value here suppresses the client-side vanilla MOTD without
 * requiring RichMessages to be installed on every client.
 */
@Mixin(ServerOptions.class)
public final class ServerOptionsMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private ServerOptionsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Replaces the vanilla welcome message with an empty value when suppression is enabled.
     *
     * @param key      server option name
     * @param callback mixin return callback
     */
    @Inject(method = "getOption", at = @At("HEAD"), cancellable = true)
    private void richmessages$hideVanillaWelcome(String key, CallbackInfoReturnable<String> callback) {
        if (MixinState.isVanillaMotdDisabled() && "ServerWelcomeMessage".equals(key)) {
            callback.setReturnValue("");
        }
    }
}
