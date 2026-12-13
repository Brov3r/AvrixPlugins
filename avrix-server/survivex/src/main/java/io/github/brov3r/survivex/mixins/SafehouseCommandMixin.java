package io.github.brov3r.survivex.mixins;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.ServerOptions;

/**
 * Mixin for {@link GameServer} that routes informational safehouse requests to Avrix.
 * <p>
 * The hook runs at the head of {@code handleClientCommand(String, UdpConnection)} and only
 * intercepts the bare {@code safehouse} command and its {@code info}, {@code members},
 * {@code help} and {@code ?} forms. The vanilla {@code safehouse release} command and any
 * other argument are left untouched, and the request falls through when no Avrix command is
 * registered or safehouses are disabled.
 */
@Mixin(GameServer.class)
public class SafehouseCommandMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private SafehouseCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Dispatches an informational safehouse request through the Avrix command manager.
     * <p>
     * The vanilla result is replaced only when a registered Avrix command handled the input.
     * Otherwise the original method continues and keeps the vanilla behavior.
     *
     * @param input      raw command input without the leading slash
     * @param connection connection that sent the command, or {@code null}
     * @param callback   injection callback used to replace the vanilla result
     */
    @Inject(
            method = "handleClientCommand(Ljava/lang/String;Lzombie/core/raknet/UdpConnection;)"
                    + "Ljava/lang/String;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1,
            allow = 1
    )
    private static void avrix$interceptSafehouseQuery(
            String input, UdpConnection connection, CallbackInfoReturnable<String> callback
    ) {
        if (!isInformationalSafehouseQuery(input) || safehousesDisabled()) {
            return;
        }
        String result = CommandManager.dispatchCommand(input.strip(), CommandSource.of(connection));
        if (result != null) {
            callback.setReturnValue(result);
        }
    }

    @Unique
    private static boolean isInformationalSafehouseQuery(String input) {
        if (input == null) {
            return false;
        }
        String[] tokens = input.strip().split("\\s+");
        if (tokens.length == 0 || !"safehouse".equalsIgnoreCase(clean(tokens[0]))) {
            return false;
        }
        if (tokens.length == 1) {
            return true;
        }
        if (tokens.length != 2) {
            return false;
        }
        String argument = clean(tokens[1]);
        return "info".equalsIgnoreCase(argument)
                || "members".equalsIgnoreCase(argument)
                || "help".equalsIgnoreCase(argument)
                || "?".equals(argument);
    }

    @Unique
    private static boolean safehousesDisabled() {
        ServerOptions options = ServerOptions.instance;
        return options != null
                && !options.playerSafehouse.getValue()
                && !options.adminSafehouse.getValue();
    }

    @Unique
    private static String clean(String token) {
        return token.replace("\"", "");
    }
}
