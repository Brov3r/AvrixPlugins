package io.github.brov3r.citizens.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.chat.ChatBase;
import zombie.network.chat.ChatServer;
import zombie.network.chat.ChatType;

import java.util.HashMap;

/**
 * Accessor mixin exposing the default chat channel map of {@link ChatServer}.
 */
@Mixin(value = ChatServer.class, remap = false)
public interface ChatChannelsAccessor {

    /**
     * Returns the server default chat channels indexed by chat type.
     *
     * @return live map of default chat channels, or null before the chat server is initialized
     * @throws AssertionError if the mixin has not been applied
     */
    @Accessor(value = "defaultChats", remap = false)
    static HashMap<ChatType, ChatBase> getDefaultChats() {
        throw new AssertionError("Mixin accessor has not been applied");
    }
}
