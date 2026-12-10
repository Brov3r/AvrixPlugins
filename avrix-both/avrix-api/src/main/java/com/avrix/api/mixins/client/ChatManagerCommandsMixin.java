package com.avrix.api.mixins.client;

import com.avrix.api.commands.CommandManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatBase;
import zombie.chat.ChatManager;
import zombie.chat.ChatMessage;
import zombie.network.GameClient;

/**
 * Client mixin that executes custom-prefixed client commands locally.
 * <p>
 * Commands registered on the client are never sent to the server. Lines that are not
 * registered locally continue through the normal chat stream and may still be handled
 * by the server-side interceptor. Vanilla clients do not need this mixin.
 */
@Mixin(ChatManager.class)
public class ChatManagerCommandsMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private ChatManagerCommandsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Executes a locally registered custom-prefixed command instead of sending it as chat.
     *
     * @param chat     target chat
     * @param message  outgoing message
     * @param callback injection callback used to stop vanilla chat processing
     */
    @Inject(
            method = "sendMessageToChat(Lzombie/chat/ChatBase;Lzombie/chat/ChatMessage;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void dispatchCustomPrefixCommand(
            ChatBase chat, ChatMessage message, CallbackInfo callback
    ) {
        if (message == null || GameClient.connection == null) {
            return;
        }

        String text = message.getText();
        String prefix = CommandManager.getLeadingPrefix(text);
        if (prefix == null || CommandManager.DEFAULT_PREFIX.equals(prefix)) {
            return;
        }

        if (!CommandManager.isCommandRegistered(text)) {
            return;
        }

        String command = text.stripLeading();
        if (command.length() <= prefix.length()) {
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
