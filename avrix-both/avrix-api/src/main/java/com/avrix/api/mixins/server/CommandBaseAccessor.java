package com.avrix.api.mixins.server;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import zombie.commands.CommandBase;
import zombie.core.raknet.UdpConnection;

/**
 * Accessor mixin exposing the command issuer connection for native help filtering.
 */
@Mixin(CommandBase.class)
public interface CommandBaseAccessor {

    /**
     * Returns the connection that issued the command.
     *
     * @return issuer connection, or {@code null} for the server console
     */
    @Accessor("connection")
    UdpConnection getAvrixConnection();
}
