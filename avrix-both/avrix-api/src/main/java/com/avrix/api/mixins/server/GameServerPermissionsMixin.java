package com.avrix.api.mixins.server;

import com.avrix.api.database.DatabaseRuntime;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.permissions.PermissionEvents;
import com.avrix.api.permissions.PermissionsManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.characters.IsoPlayer;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.IConnection;

/**
 * Mixin for {@link GameServer} injecting permission synchronization hooks and a fallback
 * {@link DatabaseRuntime#shutdown()} call when the server main method returns.
 */
@Mixin(GameServer.class)
public class GameServerPermissionsMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private GameServerPermissionsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Injects into {@link GameServer#receivePlayerConnect(ByteBufferReader, IConnection, String)}
     * right after the player is marked as fully connected and added to the world.
     *
     * @param reader     packet payload reader
     * @param connection issuing connection
     * @param username   name of the connecting player
     * @param callback   injection callback provided by the mixin framework
     * @param player     player created for this connection slot
     */
    @Inject(
            method = "receivePlayerConnect(Lzombie/core/network/ByteBufferReader;"
                    + "Lzombie/network/IConnection;Ljava/lang/String;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/IConnection;setFullyConnected()V",
                    shift = At.Shift.AFTER
            ),
            require = 1,
            allow = 1
    )
    private static void onPlayerFullyConnected(
            ByteBufferReader reader, IConnection connection, String username, CallbackInfoReturnable<Boolean> callback,
            @Local(name = "player") IsoPlayer player
    ) {
        if (connection instanceof UdpConnection udpConnection) {
            PermissionsManager.syncPlayerLoginRole(player, udpConnection);
        }
    }

    /**
     * Observes a vanilla online role assignment once the original operation has finished.
     *
     * @param adminName name of the administrator supplied by the game
     * @param adminConnection issuing connection, or {@code null} for the local server
     * @param user username whose role is changing
     * @param roleName requested role name
     * @param original original game operation
     * @return the original result
     */
    @WrapMethod(method = "changeRole(Ljava/lang/String;Lzombie/core/raknet/UdpConnection;"
            + "Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;")
    private static String observeRoleAssignment(String adminName, UdpConnection adminConnection,
                                                String user, String roleName, Operation<String> original) {
        if (GameServer.udpEngine == null || user == null
                || !EventManager.hasListeners(AvrixEvents.PLAYER_ROLE_ASSIGNED)) {
            return original.call(adminName, adminConnection, user, roleName);
        }
        return PermissionEvents.observeNativeAssignment(GameServer.getPlayerByUserName(user), adminName,
                () -> original.call(adminName, adminConnection, user, roleName));
    }

    /**
     * Releases permissions state if the server main method returns without closing the world database,
     * and shuts down the database runtime as a fallback.
     *
     * @param arguments server launch arguments
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "main([Ljava/lang/String;)V", at = @At("RETURN"))
    private static void onServerExit(String[] arguments, CallbackInfo callback) {
        PermissionsManager.shutdown();
        DatabaseRuntime.shutdown();
    }
}
