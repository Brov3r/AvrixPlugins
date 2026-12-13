package com.avrix.api.mixins.server;

import com.avrix.api.database.DatabaseRuntime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.ZomboidFileSystem;
import zombie.network.GameServer;
import zombie.savefile.ServerPlayerDB;

import java.nio.file.Path;
import java.sql.SQLException;

/**
 * Mixin for {@link ServerPlayerDB} that registers the server players database with
 * {@link DatabaseRuntime} once the native connection is open and releases it when the database closes.
 */
@Mixin(ServerPlayerDB.class)
public abstract class ServerPlayerDBMixin {
    @Unique
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerPlayerDBMixin.class);

    /**
     * Registers the players database after the native {@code create()} method has opened the SQLite
     * connection. Runs only on a live server, before any soft reset, and only with an open connection.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "create()V", at = @At("TAIL"))
    private void injectRegisterPlayersDatabase(CallbackInfo callback) {
        if (!GameServer.server || GameServer.softReset) {
            return;
        }

        ServerPlayerDB database = (ServerPlayerDB) (Object) this;
        try {
            if (database.conn == null || database.conn.isClosed()) {
                return;
            }
            DatabaseRuntime.playersReady(
                    Path.of(ZomboidFileSystem.instance.getCurrentSaveDir(), "players.db"));
        } catch (SQLException | RuntimeException e) {
            LOGGER.error("Failed to register the players database runtime", e);
        }
    }

    /**
     * Releases the players database runtime before {@link ServerPlayerDB#close()} clears the native state.
     *
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(method = "close()V", at = @At("HEAD"))
    private void injectClosePlayersDatabase(CallbackInfo callback) {
        try {
            DatabaseRuntime.closePlayers();
        } catch (RuntimeException e) {
            LOGGER.error("Failed to close the players database runtime", e);
        }
    }
}
