package com.avrix.api.mixins.server;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatMessage;
import zombie.chat.ChatUtility;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.chat.ChatServer;

/**
 * Mixin that lets players invoke commands with custom prefixes through the normal chat stream.
 * <p>
 * Project Zomboid routes only slash-prefixed chat lines to its command packet handler. Messages
 * with any other prefix are delivered as ordinary chat, so they must be inspected here before
 * the server broadcasts them.
 */
@Mixin(ChatServer.class)
public class ChatServerCommandsMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private ChatServerCommandsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Dispatches a registered custom-prefixed chat message as an Avrix command and suppresses the chat broadcast.
     *
     * @param buffer     chat packet buffer
     * @param connection issuing server connection
     * @param callback   injection callback used to stop vanilla chat processing
     * @param message    unpacked chat message captured from the method locals
     */
    @Inject(
            method = "processMessageFromPlayerPacket",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/chat/ChatMessage;getAuthor()Ljava/lang/String;",
                    ordinal = 0
            ),
            cancellable = true
    )
    private static void dispatchCustomPrefixCommand(
            ByteBufferReader buffer,
            UdpConnection connection,
            CallbackInfo callback,
            @Local ChatMessage message
    ) {
        if (connection == null || message == null) {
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

        if (!connection.hasPlayer(message.getAuthor())) {
            return;
        }

        IsoPlayer player = ChatUtility.findPlayer(message.getAuthor());
        if (player == null) {
            return;
        }

        String response = CommandManager.dispatchCommand(text, CommandSource.player(connection, player));
        if (response == null) {
            return;
        }

        ChatServer.getInstance().sendMessageToServerChat(connection, response);
        callback.cancel();
    }
}
