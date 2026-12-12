package com.avrix.api.mixins.server;

import com.avrix.api.chat.ChatRoutingEvents;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.chat.ChatBase;
import zombie.chat.ChatMessage;

import java.util.function.Predicate;

/**
 * Marks the completion of native member routing in {@link ChatBase} for a tracked player message.
 */
@Mixin(ChatBase.class)
public class ChatBaseRoutingMixin {
    private ChatBaseRoutingMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Inject(
            method = "sendMessageToMemberConnections"
                    + "(Lzombie/chat/ChatMessage;Lzombie/characters/IsoPlayer;Ljava/util/function/Predicate;)V",
            at = @At("RETURN")
    )
    private void avrix$observeMemberRouting(
            ChatMessage message, IsoPlayer author, Predicate<IsoPlayer> recipients, CallbackInfo callback
    ) {
        if (EventManager.hasListeners(AvrixEvents.CHAT_MESSAGE_ROUTED)) {
            ChatRoutingEvents.playerRouted(((ChatBase) (Object) this).getType(), message);
        }
    }
}
