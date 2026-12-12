package com.avrix.api.mixins.server;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.chat.defaultChats.SafehouseChat;
import zombie.network.chat.ChatServer;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Provides access to the {@link ChatServer} registry for safehouse chat cleanup.
 */
@Mixin(value = ChatServer.class, remap = false)
public interface SafehouseChatAccessor {

    /**
     * Gets the native registry used to resolve and remove a safehouse chat.
     *
     * @return the live safehouse chat registry
     * @throws AssertionError if the mixin has not been applied
     */
    @Accessor("safehouseChats")
    static ConcurrentHashMap<String, SafehouseChat> avrix$getSafehouseChats() {
        throw new AssertionError("Mixin accessor has not been applied");
    }
}
