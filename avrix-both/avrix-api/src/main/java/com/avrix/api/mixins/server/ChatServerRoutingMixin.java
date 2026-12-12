package com.avrix.api.mixins.server;

import com.avrix.api.chat.ChatRoutingEvents;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import zombie.chat.ChatBase;
import zombie.chat.ChatMessage;
import zombie.chat.ServerChatMessage;
import zombie.chat.defaultChats.ServerChat;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.chat.ChatServer;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Observes completed player chat and server broadcasts in {@link ChatServer}.
 */
@Mixin(ChatServer.class)
public class ChatServerRoutingMixin {
    @Shadow
    @Final
    private static ConcurrentHashMap<Integer, ChatBase> chats;

    private ChatServerRoutingMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @WrapMethod(method = "processMessageFromPlayerPacket"
            + "(Lzombie/core/network/ByteBufferReader;Lzombie/core/raknet/UdpConnection;)V")
    private void avrix$observePlayerPacket(
            ByteBufferReader buffer, UdpConnection connection, Operation<Void> original
    ) {
        if (EventManager.hasListeners(AvrixEvents.CHAT_MESSAGE_ROUTED)) {
            ChatRoutingEvents.observePlayerPacket(chats, () -> original.call(buffer, connection));
        } else {
            original.call(buffer, connection);
        }
    }

    @WrapOperation(
            method = "processMessageFromPlayerPacket"
                    + "(Lzombie/core/network/ByteBufferReader;Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE",
                    target = "Lzombie/network/chat/ChatServer;sendMessage(Lzombie/chat/ChatMessage;)V")
    )
    private void avrix$markPlayerMessage(ChatServer server, ChatMessage message, Operation<Void> original) {
        if (EventManager.hasListeners(AvrixEvents.CHAT_MESSAGE_ROUTED)) {
            ChatRoutingEvents.forwardPlayerMessage(message, () -> original.call(server, message));
        } else {
            original.call(server, message);
        }
    }

    @WrapOperation(
            method = "sendServerAlertMessageToServerChat(Ljava/lang/String;Ljava/lang/String;)V",
            at = @At(value = "INVOKE", target = "Lzombie/chat/defaultChats/ServerChat;sendMessageToChatMembers"
                    + "(Lzombie/chat/ChatMessage;)V")
    )
    private void avrix$observeNamedAnnouncement(ServerChat channel, ChatMessage message, Operation<Void> original) {
        original.call(channel, message);
        ChatRoutingEvents.announcementRouted(chats, message);
    }

    @WrapOperation(
            method = {"sendServerAlertMessageToServerChat(Ljava/lang/String;)V",
                "sendMessageToServerChat(Ljava/lang/String;)V"},
            at = @At(value = "INVOKE", target = "Lzombie/chat/defaultChats/ServerChat;sendMessageToChatMembers"
                    + "(Lzombie/chat/ServerChatMessage;)V")
    )
    private void avrix$observeAnnouncement(ServerChat channel, ServerChatMessage message, Operation<Void> original) {
        original.call(channel, message);
        ChatRoutingEvents.announcementRouted(chats, message);
    }
}
