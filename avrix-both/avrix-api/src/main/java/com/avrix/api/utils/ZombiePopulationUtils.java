package com.avrix.api.utils;

import com.avrix.api.mixins.common.ZombiePopulationAccess;
import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoCell;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.popman.ZombiePopulationManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Helpers for querying and controlling the zombie population.
 * <p>
 * Actor-aware overloads require {@link Capability#CreateHorde},
 * {@link Capability#PopmanManage} or {@link Capability#ManipulateZombie}
 * depending on the operation. Mutations must run on the server or single-player
 * world thread after native population initialization.
 */
public final class ZombiePopulationUtils {

    private ZombiePopulationUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns the loaded zombie entities in the current cell.
     *
     * @return immutable zombie snapshot
     */
    public static List<IsoZombie> getLoadedZombies() {
        IsoCell cell = getCell();
        if (cell == null) {
            return List.of();
        }

        List<IsoZombie> snapshot = new ArrayList<>();
        for (IsoZombie zombie : cell.getZombieList()) {
            if (zombie != null) {
                snapshot.add(zombie);
            }
        }
        return List.copyOf(snapshot);
    }

    /**
     * Returns the number of loaded zombie entities.
     *
     * @return loaded zombie count
     */
    public static int getLoadedZombieCount() {
        IsoCell cell = getCell();
        return cell == null ? 0 : cell.getZombieList().size();
    }

    /**
     * Checks whether zombies are enabled on this world.
     *
     * @return {@code true} if zombies are enabled
     */
    public static boolean isZombiesEnabled() {
        return IsoWorld.getZombiesEnabled();
    }

    /**
     * Sets the minimum zombie count per chunk.
     *
     * @param count finite non-negative minimum, no greater than the current maximum
     * @return {@code true} if the limit was stored and submitted to the native manager
     */
    public static boolean setMinPerChunk(float count) {
        return withPopulation((manager, access, grid) -> applyChunkLimit(manager, access, count, true));
    }

    /**
     * Sets the minimum zombie count per chunk after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param count minimum count
     * @return {@code true} if the actor is allowed and the limit was submitted to the native manager
     */
    public static boolean setMinPerChunk(IsoPlayer actor, float count) {
        return PermissionsManager.hasCapability(actor, Capability.PopmanManage)
                && setMinPerChunk(count);
    }

    /**
     * Sets the maximum zombie count per chunk.
     *
     * @param count finite non-negative maximum, no smaller than the current minimum
     * @return {@code true} if the limit was stored and submitted to the native manager
     */
    public static boolean setMaxPerChunk(float count) {
        return withPopulation((manager, access, grid) -> applyChunkLimit(manager, access, count, false));
    }

    static boolean applyChunkLimit(
            ZombiePopulationManager manager, ZombiePopulationAccess access, float count, boolean minimum
    ) {
        float min = minimum ? count : access.avrixGetMinPerChunk();
        float max = minimum ? access.avrixGetMaxPerChunk() : count;
        if (!Float.isFinite(min) || !Float.isFinite(max) || min < 0.0f || min > max) {
            return false;
        }
        if (minimum) {
            manager.setZombiesMinPerChunk(count);
        } else {
            manager.setZombiesMaxPerChunk(count);
        }
        manager.onConfigReloaded();
        return true;
    }

    /**
     * Sets the maximum zombie count per chunk after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param count maximum count
     * @return {@code true} if the actor is allowed and the limit was submitted to the native manager
     */
    public static boolean setMaxPerChunk(IsoPlayer actor, float count) {
        return PermissionsManager.hasCapability(actor, Capability.PopmanManage)
                && setMaxPerChunk(count);
    }

    /**
     * Requests a horde moving from a spawn point to a target point.
     *
     * @param spawnX  spawn X
     * @param spawnY  spawn Y
     * @param targetX target X
     * @param targetY target Y
     * @param count   positive requested zombie count
     * @return {@code true} if the request was submitted, without confirmation of the horde or count
     */
    public static boolean createHorde(int spawnX, int spawnY, int targetX, int targetY, int count) {
        return count > 0 && withPopulation((manager, access, grid) -> {
            if (!grid.isValidSquare(spawnX, spawnY) || !grid.isValidSquare(targetX, targetY)) {
                return false;
            }
            manager.createHordeFromTo(spawnX, spawnY, targetX, targetY, count);
            return true;
        });
    }

    /**
     * Requests a horde after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param spawnX  spawn X
     * @param spawnY  spawn Y
     * @param targetX target X
     * @param targetY target Y
     * @param count   zombie count
     * @return {@code true} if the actor is allowed and the request was submitted
     */
    public static boolean createHorde(
            IsoPlayer actor, int spawnX, int spawnY, int targetX, int targetY, int count
    ) {
        return PermissionsManager.hasCapability(actor, Capability.CreateHorde)
                && createHorde(spawnX, spawnY, targetX, targetY, count);
    }

    /**
     * Requests a horde moving from a rectangular spawn area to a target point.
     *
     * @param spawnX  spawn area X
     * @param spawnY  spawn area Y
     * @param spawnW  spawn area width
     * @param spawnH  spawn area height
     * @param targetX target X
     * @param targetY target Y
     * @param count   positive requested zombie count
     * @return {@code true} if the request was submitted, without confirmation of the horde or count
     */
    public static boolean createHordeInArea(
            int spawnX, int spawnY, int spawnW, int spawnH, int targetX, int targetY, int count
    ) {
        return count > 0 && withPopulation((manager, access, grid) -> {
            if (!isValidSpawnArea(grid, spawnX, spawnY, spawnW, spawnH) || !grid.isValidSquare(targetX, targetY)) {
                return false;
            }
            manager.createHordeInAreaTo(spawnX, spawnY, spawnW, spawnH, targetX, targetY, count);
            return true;
        });
    }

    /**
     * Requests a horde from an area after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param spawnX  spawn area X
     * @param spawnY  spawn area Y
     * @param spawnW  spawn area width
     * @param spawnH  spawn area height
     * @param targetX target X
     * @param targetY target Y
     * @param count   zombie count
     * @return {@code true} if the actor is allowed and the request was submitted
     */
    public static boolean createHordeInArea(
            IsoPlayer actor, int spawnX, int spawnY, int spawnW, int spawnH,
            int targetX, int targetY, int count
    ) {
        return PermissionsManager.hasCapability(actor, Capability.CreateHorde)
                && createHordeInArea(spawnX, spawnY, spawnW, spawnH, targetX, targetY, count);
    }

    /**
     * Requests clearing the zombie population data for a population cell.
     *
     * @param cellX population cell X
     * @param cellY population cell Y
     * @return {@code true} if the request was submitted, without confirmation of the effect
     */
    public static boolean clearCell(int cellX, int cellY) {
        return withPopulation((manager, access, grid) -> {
            if (!isValidPopulationCell(grid, cellX, cellY)) {
                return false;
            }
            manager.dbgClearZombies(cellX, cellY);
            return true;
        });
    }

    /**
     * Requests clearing a population cell after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param cellX population cell X
     * @param cellY population cell Y
     * @return {@code true} if the actor is allowed and the request was submitted
     */
    public static boolean clearCell(IsoPlayer actor, int cellX, int cellY) {
        return PermissionsManager.hasCapability(actor, Capability.ManipulateZombie)
                && clearCell(cellX, cellY);
    }

    /**
     * Requests immediate spawning of the queued zombie population for a population cell.
     *
     * @param cellX population cell X
     * @param cellY population cell Y
     * @return {@code true} if the request was submitted, without confirmation of the effect
     */
    public static boolean spawnNow(int cellX, int cellY) {
        return withPopulation((manager, access, grid) -> {
            if (!isValidPopulationCell(grid, cellX, cellY)) {
                return false;
            }
            manager.dbgSpawnNow(cellX, cellY);
            return true;
        });
    }

    /**
     * Requests spawning the population cell immediately after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param cellX population cell X
     * @param cellY population cell Y
     * @return {@code true} if the actor is allowed and the request was submitted
     */
    public static boolean spawnNow(IsoPlayer actor, int cellX, int cellY) {
        return PermissionsManager.hasCapability(actor, Capability.ManipulateZombie)
                && spawnNow(cellX, cellY);
    }

    /**
     * Resolves the current world cell.
     *
     * @return current cell, or {@code null}
     */
    private static IsoCell getCell() {
        return IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
    }

    static boolean isValidSpawnArea(IsoMetaGrid grid, int x, int y, int width, int height) {
        long lastX = (long) x + width - 1;
        long lastY = (long) y + height - 1;
        return width > 0 && height > 0 && lastX <= Integer.MAX_VALUE && lastY <= Integer.MAX_VALUE
                && grid.isValidSquare(x, y) && grid.isValidSquare((int) lastX, (int) lastY);
    }

    static boolean isValidPopulationCell(IsoMetaGrid grid, int cellX, int cellY) {
        return cellX >= grid.getMinX() && cellX <= grid.getMaxX()
                && cellY >= grid.getMinY() && cellY <= grid.getMaxY();
    }

    private static boolean withPopulation(PopulationRequest request) {
        if (!WorldEnvironmentUtils.isOnAuthoritativeWorldThread()) {
            return false;
        }
        ZombiePopulationManager manager = ZombiePopulationManager.instance;
        if (!((Object) manager instanceof ZombiePopulationAccess access)) {
            return false;
        }
        return withInitializedPopulation(manager, access, IsoWorld.instance.getMetaGrid(), request);
    }

    static boolean withInitializedPopulation(
            ZombiePopulationManager manager, ZombiePopulationAccess access, IsoMetaGrid grid, PopulationRequest request
    ) {
        if (grid == null) {
            return false;
        }
        // The lifecycle mixin also holds this monitor during engine startup and shutdown.
        synchronized (manager) {
            return access.avrixIsPopulationReady() && request.submit(manager, access, grid);
        }
    }

    @FunctionalInterface
    interface PopulationRequest {
        boolean submit(ZombiePopulationManager manager, ZombiePopulationAccess access, IsoMetaGrid grid);
    }
}
