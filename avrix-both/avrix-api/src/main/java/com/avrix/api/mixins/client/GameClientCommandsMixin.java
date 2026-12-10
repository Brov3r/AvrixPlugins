package com.avrix.api.mixins.client;

import com.avrix.api.commands.CommandManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatManager;
import zombie.network.GameClient;

/**
 * Client mixin that prioritizes client-registered slash commands over the server.
 * <p>
 * A command registered on the client is executed locally and never sent to the server.
 * Commands unknown to the client continue through the vanilla command packet path.
 */
@Mixin(GameClient.class)
public class GameClientCommandsMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private GameClientCommandsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Executes a locally registered slash command instead of sending it to the server.
     *
     * @param command  raw command input
     * @param callback injection callback used to stop vanilla command sending
     */
    @Inject(
            method = "SendCommandToServer(Ljava/lang/String;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void dispatchClientCommand(String command, CallbackInfo callback) {
        if (command == null || GameClient.connection == null) {
            return;
        }

        if (!CommandManager.isCommandRegistered(command)) {
            return;
        }

        IsoPlayer player = IsoPlayer.getInstance();
        if (player == null) {
            return;
        }

        String response = CommandManager.handleClientCommand(command, player);
        if (response == null) {
            return;
        }

        ChatManager.getInstance().showServerChatMessage(response);
        callback.cancel();
    }
}
