package io.github.brov3r.citizens.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brov3r.citizens.Main;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatBase;
import zombie.chat.ChatMessage;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.chat.ChatServer;
import zombie.network.chat.ChatType;

/**
 * Mixin for {@link ChatServer} that routes local say messages to citizen dialogue and suppresses
 * reserved dialogue forms across player chat channels.
 * <p>
 * The wrapper covers the {@code sendMessage(ChatMessage)} call in
 * {@code processMessageFromPlayerPacket} after vanilla membership checks, author validation and
 * word moderation. Reserved forms start with {@code #} followed by a digit or {@code >}.
 */
@Mixin(value = ChatServer.class, remap = false)
public class CitizenChatMixin {

    private static final int PLAYER_SLOTS = 4;

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private CitizenChatMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Routes say messages to the dialogue service and suppresses reserved forms in every channel.
     *
     * @param server     chat server that would route the message
     * @param message    authenticated and moderated player message
     * @param original   original broadcast operation
     * @param reader     packet buffer supplied to the enclosing method
     * @param connection connection that sent the player packet
     */
    @WrapOperation(
            method = "processMessageFromPlayerPacket"
                    + "(Lzombie/core/network/ByteBufferReader;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/chat/ChatServer;sendMessage(Lzombie/chat/ChatMessage;)V"),
            require = 1,
            allow = 1
    )
    private void citizens$routePlayerMessage(
            ChatServer server,
            ChatMessage message,
            Operation<Void> original,
            ByteBufferReader reader,
            UdpConnection connection
    ) {
        if (message == null || connection == null) {
            original.call(server, message);
            return;
        }
        ChatBase chat = message.getChat();
        ChatType type = chat == null ? null : chat.getType();
        String text = message.getText();
        boolean reserved = Main.isReservedDialogueInput(text);
        if (type == ChatType.say) {
            IsoPlayer sender = resolveSender(connection, message.getAuthor());
            boolean consumed = sender != null && Main.chat(connection, sender, text);
            if (consumed || reserved) {
                return;
            }
            original.call(server, message);
            return;
        }
        if (reserved) {
            return;
        }
        original.call(server, message);
    }

    private static IsoPlayer resolveSender(UdpConnection connection, String author) {
        if (connection == null || author == null) {
            return null;
        }
        for (int slot = 0; slot < PLAYER_SLOTS; slot++) {
            IsoPlayer player = connection.getPlayerAt(slot);
            if (player != null && author.equals(player.getUsername())) {
                return player;
            }
        }
        return null;
    }
}
