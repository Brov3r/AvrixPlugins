package com.avrix.api.mixins.server;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.PzEventBridge;
import com.avrix.api.lua.script.LuaScriptLoader;
import com.avrix.api.network.ConnectionRejectedEvent.Reason;
import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.avrix.api.scheduler.SchedulerRuntime;
import com.avrix.api.utils.TemporaryModerationUtils;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.characters.IsoPlayer;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.IConnection;
import zombie.network.PacketTypes;
import zombie.network.ServerWorldDatabase;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.connection.ConnectedCoopPacket;

import java.util.Optional;

/**
 * Mixin for {@link GameServer} that hooks player lifecycle events, temporary moderation, and the main server loop.
 */
@Mixin(GameServer.class)
public class GameServerEventsMixin {

    @Unique
    private static final String FORCE_DISCONNECT = "Lzombie/core/raknet/UdpConnection;"
            + "forceDisconnect(Ljava/lang/String;)V";

    /**
     * Prevents instantiation of the mixin class.
     */
    private GameServerEventsMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Inject(
            method = "startServer()V",
            at = @At(value = "INVOKE", target = "Lzombie/Lua/LuaEventManager;triggerEvent(Ljava/lang/String;)V"),
            require = 1,
            allow = 1
    )
    private static void startTemporaryModeration(CallbackInfo callback) {
        ServerConnectionEventDispatcher.bindServerThread();
        TemporaryModerationUtils.startServer();
    }

    @Inject(
            method = "receiveClientConnect(Lzombie/core/raknet/UdpConnection;"
                    + "Lzombie/network/ServerWorldDatabase$LogonResult;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void checkTemporaryBan(
            UdpConnection connection, ServerWorldDatabase.LogonResult result, CallbackInfo callback
    ) {
        TemporaryModerationUtils.admissionRejection(connection, connection.getUserName()).ifPresent(reason -> {
            callback.cancel();
            rejectBannedConnection(connection, reason);
        });
    }

    @Inject(
            method = "receivePlayerConnect(Lzombie/core/network/ByteBufferReader;"
                    + "Lzombie/network/IConnection;Ljava/lang/String;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void checkTemporarySlotBan(
            ByteBufferReader reader, IConnection connection, String username, CallbackInfoReturnable<Boolean> callback
    ) {
        if (!(connection instanceof UdpConnection udpConnection) || !reader.bb.hasRemaining()) {
            return;
        }
        Optional<String> rejection = TemporaryModerationUtils.admissionRejection(udpConnection, username);
        if (rejection.isEmpty()) {
            return;
        }
        byte slot = reader.bb.get(reader.bb.position());
        callback.setReturnValue(false);
        if (slot > 0 && slot < 4) {
            releaseRejectedSlot(udpConnection, slot, username);
            ConnectedCoopPacket packet = new ConnectedCoopPacket();
            packet.setAccessDenied(banMessage(rejection.get()), slot);
            packet.sendToClient(PacketTypes.PacketType.ConnectedCoop, connection);
            ServerConnectionEventDispatcher.temporaryLocalSlotRejected();
        } else {
            rejectBannedConnection(udpConnection, rejection.get());
        }
    }

    private static void releaseRejectedSlot(UdpConnection connection, byte slot, String username) {
        if (username != null && username.equals(connection.getUserName(slot)) && connection.getPlayerAt(slot) == null) {
            short playerId = connection.getPlayerId(slot);
            if (playerId != -1) {
                GameServer.IDToAddressMap.remove(playerId, connection.getConnectedGUID());
            }
            connection.setUserName(slot, null);
            connection.setPlayerId(slot, (short) -1);
            connection.setRelevantPos(slot, null);
            connection.setConnectArea(slot, null);
        }
    }

    private static void rejectBannedConnection(UdpConnection connection, String reason) {
        try {
            INetworkPacket.send(connection, PacketTypes.PacketType.AccessDenied, banMessage(reason));
        } finally {
            ServerConnectionEventDispatcher.requestRejection(connection, Reason.TEMPORARY_MODERATION,
                    () -> connection.forceDisconnect("avrix-temporary-ban"));
        }
    }

    private static String banMessage(String reason) {
        return reason.isBlank() ? "Banned" : "BannedReason##" + reason;
    }

    @WrapOperation(
            method = "receiveClientConnect(Lzombie/core/raknet/UdpConnection;"
                    + "Lzombie/network/ServerWorldDatabase$LogonResult;)V",
            at = @At(value = "INVOKE", target = FORCE_DISCONNECT),
            require = 1,
            allow = 1,
            remap = false
    )
    private static void observeNoFreeSlot(UdpConnection connection, String description, Operation<Void> original) {
        ServerConnectionEventDispatcher.requestRejection(connection, Reason.SERVER_FULL,
                () -> original.call(connection, description));
    }

    @WrapOperation(
            method = "main([Ljava/lang/String;)V",
            at = @At(value = "INVOKE", target = FORCE_DISCONNECT),
            require = 1,
            allow = 1,
            remap = false
    )
    private static void observeClosedAdmission(
            UdpConnection connection, String description, Operation<Void> original
    ) {
        ServerConnectionEventDispatcher.requestRejection(connection, Reason.SERVER_CLOSED,
                () -> original.call(connection, description));
    }

    @WrapOperation(
            method = "close()V",
            at = @At(value = "INVOKE", target = FORCE_DISCONNECT),
            require = 1,
            allow = 1,
            remap = false
    )
    private static void observeServerClose(UdpConnection connection, String description, Operation<Void> original) {
        ServerConnectionEventDispatcher.requestServerClose(connection, () -> original.call(connection, description));
    }

    /**
     * Injects into {@link GameServer#receiveClientConnect(UdpConnection, ServerWorldDatabase.LogonResult)}
     * after a free slot has been assigned to the client.
     *
     * @param connection issuing server connection
     * @param result     logon result produced by the database
     * @param callback   injection callback provided by the mixin framework
     */
    @Inject(
            method = "receiveClientConnect(Lzombie/core/raknet/UdpConnection;"
                    + "Lzombie/network/ServerWorldDatabase$LogonResult;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/core/raknet/UdpConnection;"
                            + "setPlayerDownloadServer(Lzombie/network/PlayerDownloadServer;)V",
                    shift = At.Shift.AFTER
            )
    )
    private static void onReceiveClientConnect(
            UdpConnection connection, ServerWorldDatabase.LogonResult result, CallbackInfo callback
    ) {
        EventManager.publish(AvrixEvents.CLIENT_CONNECT, connection, result);
    }

    /**
     * Injects into {@link GameServer#receivePlayerConnect(ByteBufferReader, IConnection, String)}
     * after the player has finished connecting and is available in the world.
     *
     * @param reader     packet payload reader
     * @param connection issuing connection
     * @param username   name of the connecting player
     * @param callback   injection callback provided by the mixin framework
     * @param player     the player created for this packet's slot
     */
    @Inject(
            method = "receivePlayerConnect(Lzombie/core/network/ByteBufferReader;"
                    + "Lzombie/network/IConnection;Ljava/lang/String;)Z",
            at = @At("TAIL"),
            require = 1,
            allow = 1
    )
    private static void onPlayerFullyConnected(
            ByteBufferReader reader, IConnection connection, String username, CallbackInfoReturnable<Boolean> callback,
            @Local(name = "player") IsoPlayer player
    ) {
        if (!callback.getReturnValueZ()) {
            return;
        }
        if (connection instanceof UdpConnection udpConnection) {
            TemporaryModerationUtils.onSlotsChanged(udpConnection);
            EventManager.publish(AvrixEvents.PLAYER_CONNECTED, player, udpConnection);
        }
    }

    /**
     * Injects into {@link GameServer#disconnectPlayer(IsoPlayer, IConnection)} when a player character
     * is about to be despawned and removed from the active session.
     *
     * @param player     disconnecting player
     * @param connection issuing connection
     * @param callback   injection callback provided by the mixin framework
     */
    @Inject(
            method = "disconnectPlayer(Lzombie/characters/IsoPlayer;Lzombie/network/IConnection;)V",
            at = @At("HEAD")
    )
    private static void onPlayerDisconnect(IsoPlayer player, IConnection connection, CallbackInfo callback) {
        if (player != null) {
            EventManager.publish(AvrixEvents.PLAYER_DISCONNECT, player, connection);
        }
    }

    @Inject(
            method = "disconnectPlayer(Lzombie/characters/IsoPlayer;Lzombie/network/IConnection;)V",
            at = @At("TAIL")
    )
    private static void onSlotRemoved(IsoPlayer player, IConnection connection, CallbackInfo callback) {
        if (connection instanceof UdpConnection udpConnection) {
            TemporaryModerationUtils.onSlotsChanged(udpConnection);
        }
    }

    /**
     * Injects into {@link GameServer#disconnect(UdpConnection, String)} before the connection is cleaned up.
     *
     * @param connection disconnected client connection
     * @param reason     disconnect reason
     * @param callback   injection callback provided by the mixin framework
     */
    @Inject(
            method = "disconnect(Lzombie/core/raknet/UdpConnection;Ljava/lang/String;)V",
            at = @At("HEAD")
    )
    private static void onClientDisconnect(UdpConnection connection, String reason, CallbackInfo callback) {
        if (connection != null) {
            EventManager.publish(AvrixEvents.CLIENT_DISCONNECT, connection, reason);
        }
    }

    /**
     * Runs scheduled work and drains queued Java events and late Lua loads on the server main thread.
     * The pool-cap update marks the start of every iteration, before packet handling and pause checks.
     *
     * @param args server launch arguments
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "main([Ljava/lang/String;)V",
            at = @At(value = "INVOKE", target = "Lzombie/popman/PoolCaps;updateServerCaps()V"),
            require = 1,
            allow = 1
    )
    private static void runServerTick(String[] args, CallbackInfo callback) {
        SchedulerRuntime.gameTick();
        PzEventBridge.drain();
        LuaScriptLoader.drainLate();
    }
}
