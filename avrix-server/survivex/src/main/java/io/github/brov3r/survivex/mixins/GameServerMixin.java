package io.github.brov3r.survivex.mixins;

import io.github.brov3r.survivex.backup.ChunkCommands;
import io.github.brov3r.survivex.travel.Places;
import io.github.brov3r.survivex.world.WipeArchive;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.network.GameServer;

/**
 * Mixin for {@link GameServer} that records teleport origins and applies scheduled world maintenance.
 * <p>
 * The teleport hook runs at the head of {@code sendTeleport(IsoPlayer, float, float, float)}, before
 * the client is told the destination and before the server moves the character. It records vanilla
 * teleports; the travel engine suppresses the hook for its own moves and records their origin only
 * after the teleport utility succeeded.
 * <p>
 * The startup hook runs in {@code main(String[])} immediately before the world version check, after
 * the cache directory and server name have been parsed. It first calls {@link ChunkCommands#beforeLoad()}
 * for a scheduled chunk reset or restore and then {@link WipeArchive#beforeLoad()} for a scheduled world
 * wipe, so both handoffs are processed before any world file is loaded.
 */
@Mixin(GameServer.class)
public class GameServerMixin {

    /**
     * Prevents instantiation of the mixin class.
     *
     * @throws UnsupportedOperationException always
     */
    private GameServerMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Remembers the current position of the player as the backtrack destination.
     * <p>
     * A teleport that keeps the player on the same tile does not replace the stored point.
     *
     * @param player   player being teleported
     * @param x        destination X coordinate
     * @param y        destination Y coordinate
     * @param z        destination Z level
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "sendTeleport(Lzombie/characters/IsoPlayer;FFF)V",
            at = @At("HEAD"),
            require = 1,
            allow = 1
    )
    private static void rememberBeforeTeleport(
            IsoPlayer player, float x, float y, float z, CallbackInfo callback
    ) {
        if (player != null && sameTile(player, x, y, z)) {
            return;
        }
        Places.remember(player);
    }

    /**
     * Checks whether the player already stands on the destination tile.
     *
     * @param player player being teleported
     * @param x      destination X coordinate
     * @param y      destination Y coordinate
     * @param z      destination Z level
     * @return {@code true} if the tile and floor level of the origin and destination match
     */
    private static boolean sameTile(IsoPlayer player, float x, float y, float z) {
        return PZMath.fastfloor(player.getX()) == PZMath.fastfloor(x)
                && PZMath.fastfloor(player.getY()) == PZMath.fastfloor(y)
                && PZMath.fastfloor(player.getZ()) == PZMath.fastfloor(z);
    }

    /**
     * Applies scheduled world maintenance before the server validates the world version.
     * <p>
     * The injection point is the call to {@code isWorldVersionUnsupported()} in the dedicated server
     * entrypoint, after the cache directory and server name have been parsed. A scheduled chunk reset
     * or restore runs first, then a scheduled world wipe.
     *
     * @param args     server command-line arguments
     * @param callback injection callback provided by the mixin framework
     */
    @Inject(
            method = "main([Ljava/lang/String;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lzombie/network/GameServer;isWorldVersionUnsupported()Ljava/lang/String;"
            ),
            require = 1,
            allow = 1
    )
    private static void beforeWorldLoad(String[] args, CallbackInfo callback) {
        ChunkCommands.beforeLoad();
        WipeArchive.beforeLoad();
    }
}
