package com.avrix.api.mixins.server;

import com.avrix.api.chat.ChatRoutingEvents;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.chat.ChatServer;

/**
 * Mixin prioritizing Avrix custom commands over vanilla Project Zomboid commands.
 */
@Mixin(GameServer.class)
public class GameServerCommandsMixin {
    @Unique
    private static final ThreadLocal<Boolean> AVRIX_RCON_SOURCE = new ThreadLocal<>();

    /**
     * Prevents instantiation of the mixin class.
     */
    private GameServerCommandsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapMethod(method = "rcon(Ljava/lang/String;)Ljava/lang/String;")
    private static String avrix$markRconSource(String input, Operation<String> original) {
        if (AVRIX_RCON_SOURCE.get() != null) {
            return original.call(input);
        }
        AVRIX_RCON_SOURCE.set(true);
        try {
            return original.call(input);
        } finally {
            AVRIX_RCON_SOURCE.remove();
        }
    }

    @WrapOperation(
            method = "receiveReceiveCommand"
                    + "(Lzombie/core/network/ByteBufferReader;Lzombie/core/raknet/UdpConnection;S)V",
            at = @At(value = "INVOKE", target = "Lzombie/network/chat/ChatServer;sendMessageToServerChat"
                    + "(Ljava/lang/String;)V")
    )
    private static void avrix$forwardCommandReply(ChatServer chat, String text, Operation<Void> original) {
        ChatRoutingEvents.forwardCommandReply(() -> original.call(chat, text));
    }

    /**
     * Dispatches the command to the Avrix {@link CommandManager} before the vanilla handler runs.
     * <p>
     * When the Avrix manager does not recognize the command, the vanilla Project Zomboid
     * implementation continues as usual.
     *
     * @param input      raw command input
     * @param connection issuing server connection
     * @param callback   injection callback used to return the Avrix command result
     */
    @Inject(
            method = "handleServerCommand(Ljava/lang/String;"
                    + "Lzombie/core/raknet/UdpConnection;)Ljava/lang/String;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void dispatchAvrixCommand(
            String input, UdpConnection connection, CallbackInfoReturnable<String> callback
    ) {
        if (input == null) {
            callback.setReturnValue(null);
            return;
        }

        CommandSource source = connection == null && AVRIX_RCON_SOURCE.get() != null
                ? CommandSource.rcon() : CommandSource.of(connection);
        String avrixResult = CommandManager.dispatchCommand(input, source);
        if (avrixResult == null) {
            avrixResult = CommandManager.describeTargetedHelp(input, source);
        }
        if (avrixResult != null) {
            callback.setReturnValue(avrixResult);
        }
    }
}
