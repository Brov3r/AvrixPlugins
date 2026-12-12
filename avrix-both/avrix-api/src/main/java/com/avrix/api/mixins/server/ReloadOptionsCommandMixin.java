package com.avrix.api.mixins.server;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.commands.serverCommands.ReloadOptionsCommand;

/**
 * Mixin for {@link ReloadOptionsCommand} that announces a normal return from the native reload
 * command without exposing the command response or server settings.
 */
@Mixin(ReloadOptionsCommand.class)
public abstract class ReloadOptionsCommandMixin {

    @Inject(method = "Command()Ljava/lang/String;", at = @At("RETURN"), require = 1, allow = 1)
    void avrixOnCommandReturned(CallbackInfoReturnable<String> callback) {
        if (EventManager.hasListeners(AvrixEvents.SERVER_OPTIONS_RELOADED)) {
            EventManager.publish(AvrixEvents.SERVER_OPTIONS_RELOADED);
        }
    }
}
