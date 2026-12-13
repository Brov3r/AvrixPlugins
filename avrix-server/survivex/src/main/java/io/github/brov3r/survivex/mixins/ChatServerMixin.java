package io.github.brov3r.survivex.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brov3r.survivex.moderation.Restrictions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import zombie.chat.ChatMessage;
import zombie.network.chat.ChatServer;

/**
 * Blocks player chat in {@link ChatServer#processMessageFromPlayerPacket} for text-restricted users.
 * <p>
 * The wrapper covers the private {@code sendMessage} call that broadcasts an already authenticated
 * player message, so the restriction applies only after the vanilla sender, membership and chat
 * settings checks have passed. A blocked attempt sends one personal notice to its author.
 */
@Mixin(value = ChatServer.class, remap = false)
public class ChatServerMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private ChatServerMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Skips the broadcast when the message author has an active text restriction and notifies them.
     *
     * @param server   chat server that would route the message
     * @param message  authenticated chat message about to be broadcast
     * @param original original broadcast invocation
     */
    @WrapOperation(
            method = "processMessageFromPlayerPacket"
                    + "(Lzombie/core/network/ByteBufferReader;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/chat/ChatServer;sendMessage(Lzombie/chat/ChatMessage;)V"),
            require = 1,
            allow = 1
    )
    private void survivex$skipGaggedChatMessage(
            final ChatServer server, final ChatMessage message, final Operation<Void> original
    ) {
        if (message != null && Restrictions.isGagged(message.getAuthor())) {
            Restrictions.notifyGaggedAttempt(message.getAuthor());
            return;
        }
        original.call(server, message);
    }
}
