package com.avrix.api.mixins.server;

import com.avrix.api.commands.CommandHelpPages;
import com.avrix.api.commands.CommandSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.commands.CommandBase;
import zombie.commands.serverCommands.HelpCommand;
import zombie.core.raknet.UdpConnection;

/**
 * Mixin that replaces the native {@code /help} listing with paginated native and Avrix help.
 * <p>
 * The injection runs at the head of {@link HelpCommand#Command()} after the native {@code Execute()}
 * authorization checks. A missing argument or an ASCII-digit page argument is replaced by the
 * paginated output; a named help target returns {@code null} from the formatter and continues
 * through the native targeted-help path.
 */
@Mixin(HelpCommand.class)
public class HelpCommandMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private HelpCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Renders the requested help page and cancels the native listing.
     *
     * @param callback injection callback carrying the native help result
     */
    @Inject(
            method = "Command()Ljava/lang/String;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void renderHelpPages(CallbackInfoReturnable<String> callback) {
        String argument = ((CommandBase) (Object) this).getCommandArg(0);
        UdpConnection connection = ((CommandBaseAccessor) (Object) this).getAvrixConnection();
        CommandSource source = connection == null
                ? CommandSource.serverConsole()
                : CommandSource.of(connection);
        String page = CommandHelpPages.render(argument, source);
        if (page != null) {
            callback.setReturnValue(page);
        }
    }
}
