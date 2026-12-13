package io.github.brov3r.survivex.vehicle;

import io.github.brov3r.survivex.command.CommandBook;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.core.physics.Transform;
import zombie.core.physics.WorldSimulation;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.network.ServerMap;
import zombie.scripting.objects.VehicleScript;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehiclesDB2;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implements the vehicle actions executed by the vehicle commands.
 * <p>
 * The class owns only the game-side operations and their messages. Parsing, permissions, vehicle
 * lookup and command registration belong to the command layer. Every action returns a localized
 * reply and never throws for a rejected action.
 */
final class VehicleActions {

    private static final int SPAWN_Z = 0;
    private static final int SPAWN_RADIUS = 4;
    private static final float MOVING_SPEED_KMH = 0.8f;
    private static final float MIN_UPRIGHT_DOT = 0.5f;
    private static final float MAX_BODY_EXTENT = 12.0f;
    private static final int MAX_BODY_TILES = 64;
    private static final List<GridOffset> SPAWN_OFFSETS = buildSpawnOffsets();

    /**
     * Prevents instantiation of the static action helper.
     *
     * @throws UnsupportedOperationException always
     */
    private VehicleActions() {
        throw new UnsupportedOperationException("This is an action helper class and cannot be instantiated.");
    }

    /**
     * Adds the vehicle action messages to the command book and its configuration.
     *
     * @param book command book that owns the message catalog
     */
    static void messages(CommandBook book) {
        book.messages(defaults());
    }

    /**
     * Builds the message defaults used by the vehicle actions.
     *
     * @return ordered message key to default text mapping
     */
    static Map<String, String> defaults() {
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("vehicle-action-unavailable", "The vehicle is no longer available.");
        messages.put("vehicle-action-spawn-player", "A living player is required to spawn a vehicle.");
        messages.put("vehicle-action-spawn-model", "The selected vehicle script is not available.");
        messages.put("vehicle-action-spawn-success",
                "Vehicle {0} spawned with SQL ID {1} at {2}, {3}, {4}.");
        messages.put("vehicle-action-spawn-failed",
                "No free loaded position was found near {0}. Try again in an open area.");
        messages.put("vehicle-action-spawn-floor", "Vehicles can only be spawned on the ground floor.");
        messages.put("vehicle-action-spawn-size",
                "The vehicle model has invalid or oversized dimensions.");
        messages.put("vehicle-action-repair-success", "Vehicle restored to full condition.");
        messages.put("vehicle-action-refuel-success", "Vehicle fuel tank filled to {0} units.");
        messages.put("vehicle-action-refuel-no-tank", "The vehicle has no installed fuel tank.");
        messages.put("vehicle-action-flip-success", "Vehicle set upright with its heading preserved.");
        messages.put("vehicle-action-flip-failed", "The vehicle could not be set upright.");
        messages.put("vehicle-action-flip-occupied", "The vehicle is occupied and cannot be flipped.");
        messages.put("vehicle-action-flip-animals", "The vehicle carries animals and cannot be flipped.");
        messages.put("vehicle-action-flip-towed",
                "The vehicle is attached to another vehicle and cannot be flipped.");
        messages.put("vehicle-action-flip-moving", "The vehicle is moving and cannot be flipped.");
        messages.put("vehicle-action-flip-client",
                "The vehicle is controlled by a client and cannot be flipped.");
        messages.put("vehicle-action-remove-success",
                "Vehicle removed: {0} passenger(s) exited, {1} item(s) dropped.");
        messages.put("vehicle-action-remove-animals",
                "The vehicle carries animals and cannot be removed.");
        messages.put("vehicle-action-remove-towed",
                "The vehicle is attached to another vehicle and cannot be removed.");
        messages.put("vehicle-action-remove-moving", "The vehicle is moving and cannot be removed.");
        messages.put("vehicle-action-exit-failed",
                "The vehicle was not removed because its passengers could not be safely ejected. "
                        + "Some passengers may already be outside the vehicle.");
        messages.put("vehicle-action-drop-failed",
                "The vehicle was not removed because its cargo could not be safely unloaded. "
                        + "The vehicle is preserved; some items may already be outside.");
        return messages;
    }

    /**
     * Spawns a repaired and unlocked vehicle next to a living player.
     * <p>
     * The search starts around the player's square and tries a bounded ring of loaded, free
     * positions on level {@code 0}. Every tile of the model footprint must be walkable and free of
     * players, fire, water, stairs, walls, windows, doors and other vehicles. The center tile is
     * validated even when a model offset puts it outside the footprint. A candidate is accepted only
     * when the vanilla {@link IsoChunk#doSpawnedVehiclesInInvalidPosition(BaseVehicle)} check allows
     * it; that check also registers the vehicle in the checked-vehicle list. The vehicle coordinates,
     * square and chunk are kept consistent, and the vanilla world and database registration order is
     * used.
     *
     * @param book   command book used for translations
     * @param model  vehicle script to spawn
     * @param player living player used as the search origin
     * @return localized success or failure reply
     */
    static String spawn(CommandBook book, VehicleScript model, IsoPlayer player) {
        if (model == null) {
            return book.text("vehicle-action-spawn-model");
        }
        if (player == null || !player.isAlive()) {
            return book.text("vehicle-action-spawn-player");
        }
        if (PZMath.fastfloor(player.getZ()) != SPAWN_Z) {
            return book.text("vehicle-action-spawn-floor");
        }
        IsoWorld world = IsoWorld.instance;
        if (world == null || world.currentCell == null) {
            return book.text("vehicle-action-spawn-failed", player.getUsername());
        }
        TileArea footprint = modelFootprint(model);
        if (footprint == null) {
            return book.text("vehicle-action-spawn-size");
        }

        int playerX = PZMath.fastfloor(player.getX());
        int playerY = PZMath.fastfloor(player.getY());
        BaseVehicle vehicle = new BaseVehicle(world.currentCell);
        vehicle.setScriptName(model.getFullName());
        for (GridOffset offset : spawnOffsets()) {
            int x = playerX + offset.dx();
            int y = playerY + offset.dy();
            TileArea body = footprint.translate(x, y);
            if (body.contains(playerX, playerY) || !isSpawnAreaReady(body)) {
                continue;
            }
            IsoGridSquare square = squareAt(x, y);
            if (!body.contains(x, y) && !isFreeSpawnSquare(square)) {
                continue;
            }
            vehicle.setX(x + 0.5f);
            vehicle.setY(y + 0.5f);
            vehicle.setZ(SPAWN_Z);
            vehicle.setSquare(square);
            vehicle.jniTransform.origin.set(vehicle.getX() - WorldSimulation.instance.offsetX,
                    vehicle.getZ(), vehicle.getY() - WorldSimulation.instance.offsetY);
            if (!IsoChunk.doSpawnedVehiclesInInvalidPosition(vehicle)) {
                continue;
            }
            registerSpawned(square, vehicle);
            return book.text("vehicle-action-spawn-success", model.getFullName(), vehicle.getSqlId(),
                    x, y, SPAWN_Z);
        }
        return book.text("vehicle-action-spawn-failed", player.getUsername());
    }

    /**
     * Returns the precomputed bounded offset search order used for spawning.
     * <p>
     * The player's own square is excluded and the offsets are ordered by distance, then by the
     * vertical and horizontal offset for a deterministic result.
     *
     * @return immutable offset list ordered from nearest to farthest
     */
    static List<GridOffset> spawnOffsets() {
        return SPAWN_OFFSETS;
    }

    private static List<GridOffset> buildSpawnOffsets() {
        List<GridOffset> offsets = new ArrayList<>();
        for (int dy = -SPAWN_RADIUS; dy <= SPAWN_RADIUS; dy++) {
            for (int dx = -SPAWN_RADIUS; dx <= SPAWN_RADIUS; dx++) {
                if (dx != 0 || dy != 0) {
                    offsets.add(new GridOffset(dx, dy));
                }
            }
        }
        offsets.sort(Comparator.comparingInt(GridOffset::distanceSquared)
                .thenComparingInt(GridOffset::dy)
                .thenComparingInt(GridOffset::dx));
        return List.copyOf(offsets);
    }

    /**
     * Restores a loaded vehicle to full condition with the vanilla repair routine.
     *
     * @param book    command book used for translations
     * @param vehicle loaded vehicle to repair
     * @return localized success or failure reply
     */
    static String repair(CommandBook book, BaseVehicle vehicle) {
        if (vehicle == null) {
            return book.text("vehicle-action-unavailable");
        }
        vehicle.repair();
        return book.text("vehicle-action-repair-success");
    }

    /**
     * Fills the installed fuel tank of a loaded vehicle to its current capacity.
     * <p>
     * A vehicle without an installed tank, or with a tank that reports no capacity, is rejected.
     * The part modification data is transmitted after the fill so clients see the new fuel level.
     *
     * @param book    command book used for translations
     * @param vehicle loaded vehicle to refuel
     * @return localized success or failure reply
     */
    static String refuel(CommandBook book, BaseVehicle vehicle) {
        if (vehicle == null) {
            return book.text("vehicle-action-unavailable");
        }
        VehiclePart gasTank = vehicle.getGasTank();
        if (gasTank == null || gasTank.isInventoryItemUninstalled()) {
            return book.text("vehicle-action-refuel-no-tank");
        }
        int capacity = gasTank.getContainerCapacity();
        if (capacity <= 0) {
            return book.text("vehicle-action-refuel-no-tank");
        }
        gasTank.setContainerContentAmount(capacity);
        vehicle.transmitPartModData(gasTank);
        return book.text("vehicle-action-refuel-success", capacity);
    }

    /**
     * Places a loaded vehicle upright while preserving its horizontal heading.
     * <p>
     * Occupied, attached, moving and client-controlled vehicles are rejected. The heading is taken
     * from the forward vector with {@code atan2(x, z)}, applied as a world transform, stored in the
     * saved rotation and published through the full update flag and the vehicle database.
     *
     * @param book    command book used for translations
     * @param vehicle loaded vehicle to set upright
     * @return localized success or failure reply
     */
    static String flip(CommandBook book, BaseVehicle vehicle) {
        if (vehicle == null) {
            return book.text("vehicle-action-unavailable");
        }
        if (vehicle.hasPassenger()) {
            return book.text("vehicle-action-flip-occupied");
        }
        if (vehicle.getAnimals() != null && !vehicle.getAnimals().isEmpty()) {
            return book.text("vehicle-action-flip-animals");
        }
        if (vehicle.getTowingPartner() != null || vehicle.isWaitingToReattachTowingPartner()) {
            return book.text("vehicle-action-flip-towed");
        }
        if (isMoving(vehicle)) {
            return book.text("vehicle-action-flip-moving");
        }
        if (isClientControlled(vehicle)) {
            return book.text("vehicle-action-flip-client");
        }

        float heading = horizontalHeading(vehicle.getForwardVector(new Vector3f()));
        Quaternionf rotation = new Quaternionf().setAngleAxis(heading, 0.0f, 1.0f, 0.0f);
        Quaternionf previousRotation = new Quaternionf(vehicle.savedRot);
        Transform previousTransform = vehicle.getWorldTransform(new Transform());
        Transform upright = new Transform(previousTransform);
        upright.setRotation(rotation);
        applyTransform(vehicle, upright, rotation);
        if (vehicle.getUpVectorDot() < MIN_UPRIGHT_DOT) {
            applyTransform(vehicle, previousTransform, previousRotation);
            return book.text("vehicle-action-flip-failed");
        }
        return book.text("vehicle-action-flip-success");
    }

    /**
     * Removes a loaded vehicle after safely ejecting its passengers and dropping its cargo.
     * <p>
     * Vehicles carrying animals, attached vehicles and moving vehicles are rejected. Cargo is
     * prepared before any passenger leaves the vehicle, so the removal is kept untouched when no
     * safe drop can be planned. Passengers are then ejected through
     * {@link VehiclePassengers#eject(BaseVehicle)} and the prepared cargo is dropped before the
     * vanilla permanent removal. The vehicle is kept when either step fails or when a passenger is
     * still present.
     *
     * @param book    command book used for translations
     * @param vehicle loaded vehicle to remove
     * @return localized success or failure reply
     */
    static String remove(CommandBook book, BaseVehicle vehicle) {
        if (vehicle == null) {
            return book.text("vehicle-action-unavailable");
        }
        if (vehicle.getAnimals() != null && !vehicle.getAnimals().isEmpty()) {
            return book.text("vehicle-action-remove-animals");
        }
        if (vehicle.getTowingPartner() != null || vehicle.isWaitingToReattachTowingPartner()) {
            return book.text("vehicle-action-remove-towed");
        }
        if (isMoving(vehicle)) {
            return book.text("vehicle-action-remove-moving");
        }

        VehicleCargo cargo = VehicleCargo.prepare(vehicle);
        if (cargo == null) {
            return book.text("vehicle-action-drop-failed");
        }
        int passengers = VehiclePassengers.eject(vehicle);
        if (passengers < 0 || vehicle.hasPassenger()) {
            return book.text("vehicle-action-exit-failed");
        }
        int dropped = cargo.drop();
        if (dropped < 0) {
            return book.text("vehicle-action-drop-failed");
        }
        if (vehicle.hasPassenger()) {
            return book.text("vehicle-action-exit-failed");
        }
        vehicle.permanentlyRemove();
        return book.text("vehicle-action-remove-success", passengers, dropped);
    }

    /**
     * Computes the horizontal heading of a forward vector.
     *
     * @param forward forward direction, the vertical component is ignored
     * @return heading in radians around the vertical axis
     */
    static float horizontalHeading(Vector3f forward) {
        return (float) Math.atan2(forward.x, forward.z);
    }

    /**
     * Builds the model footprint relative to a tile center.
     *
     * @param model vehicle script to measure
     * @return footprint relative to a tile center, or {@code null} when the model size is invalid
     */
    private static TileArea modelFootprint(VehicleScript model) {
        Vector3f extents = model.getExtents();
        Vector3f offset = model.getCenterOfMassOffset();
        if (!isBodySizeValid(extents, offset)) {
            return null;
        }
        TileArea footprint = coveredTiles(0.5f, 0.5f, extents.x, extents.z, offset.x, offset.z);
        return footprint.tileCount() <= MAX_BODY_TILES ? footprint : null;
    }

    /**
     * Checks that identity-rotation body dimensions are finite and reasonably bounded.
     *
     * @param extents body extents on the horizontal axes
     * @param offset  center-of-mass offset on the horizontal axes
     * @return {@code true} when the dimensions can be used for a spawn search
     */
    private static boolean isBodySizeValid(Vector3f extents, Vector3f offset) {
        if (extents == null || offset == null) {
            return false;
        }
        if (!Float.isFinite(extents.x) || !Float.isFinite(extents.z)
                || !Float.isFinite(offset.x) || !Float.isFinite(offset.z)) {
            return false;
        }
        if (extents.x <= 0.0f || extents.z <= 0.0f) {
            return false;
        }
        if (extents.x > MAX_BODY_EXTENT || extents.z > MAX_BODY_EXTENT) {
            return false;
        }
        return Math.abs(offset.x) <= MAX_BODY_EXTENT && Math.abs(offset.z) <= MAX_BODY_EXTENT;
    }

    /**
     * Computes the inclusive tile range covered by an identity-rotation body.
     *
     * @param centerX  body center on the world X axis
     * @param centerY  body center on the world Y axis
     * @param extentX  body extent on the world X axis
     * @param extentZ  body extent on the world Y axis
     * @param offsetX  center-of-mass offset on the world X axis
     * @param offsetZ  center-of-mass offset on the world Y axis
     * @return inclusive covered tile range
     */
    static TileArea coveredTiles(float centerX, float centerY, float extentX, float extentZ,
                                 float offsetX, float offsetZ) {
        float halfX = extentX / 2.0f;
        float halfZ = extentZ / 2.0f;
        return new TileArea(
                PZMath.fastfloor(centerX + offsetX - halfX),
                PZMath.fastfloor(centerX + offsetX + halfX),
                PZMath.fastfloor(centerY + offsetZ - halfZ),
                PZMath.fastfloor(centerY + offsetZ + halfZ));
    }

    /**
     * Checks that every tile of the body is loaded, walkable and free of obstacles.
     *
     * @param area inclusive body tile range
     * @return {@code true} when the whole body can be placed on the area
     */
    private static boolean isSpawnAreaReady(TileArea area) {
        for (int y = area.minY(); y <= area.maxY(); y++) {
            for (int x = area.minX(); x <= area.maxX(); x++) {
                IsoGridSquare square = squareAt(x, y);
                if (!isFreeSpawnSquare(square)) {
                    return false;
                }
                if (x < area.maxX()) {
                    IsoGridSquare east = squareAt(x + 1, y);
                    if (east == null || square.isSomethingTo(east) || east.isSomethingTo(square)) {
                        return false;
                    }
                }
                if (y < area.maxY()) {
                    IsoGridSquare south = squareAt(x, y + 1);
                    if (south == null || square.isSomethingTo(south) || south.isSomethingTo(square)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Checks that a square is loaded, on the spawn level and free for a vehicle body.
     *
     * @param square candidate square, may be {@code null}
     * @return {@code true} when the square can be covered by a spawned vehicle
     */
    private static boolean isFreeSpawnSquare(IsoGridSquare square) {
        if (square == null || square.getZ() != SPAWN_Z) {
            return false;
        }
        IsoChunk chunk = square.getChunk();
        if (chunk == null || !chunk.loaded) {
            return false;
        }
        if (!square.hasFloor() || square.HasStairs() || !square.isFree(true)) {
            return false;
        }
        if (square.haveFire() || square.hasFireObject()) {
            return false;
        }
        if (square.isWaterSquare() && !square.hasFloorOverWater()) {
            return false;
        }
        return !square.isVehicleIntersecting();
    }

    /**
     * Resolves a loaded server square.
     *
     * @param x tile X coordinate
     * @param y tile Y coordinate
     * @return square on the spawn level, or {@code null} when it is not loaded
     */
    private static IsoGridSquare squareAt(int x, int y) {
        return ServerMap.instance.getGridSquare(x, y, SPAWN_Z);
    }

    /**
     * Registers a vehicle that passed the vanilla position check.
     * <p>
     * The vehicle is added to the world first, which allocates its SQL identifier. The key creation,
     * repair and door unlock run next, and the database snapshot is queued in a {@code finally} block
     * so the already loaded vehicle is persisted even when one of those steps fails.
     *
     * @param square  loaded square that matches the vehicle coordinates
     * @param vehicle checked vehicle with coordinates set inside the square
     */
    private static void registerSpawned(IsoGridSquare square, BaseVehicle vehicle) {
        vehicle.setSquare(square);
        vehicle.setCurrent(square);
        square.chunk.vehicles.add(vehicle);
        vehicle.chunk = square.chunk;
        vehicle.addToWorld();
        try {
            InventoryItem key = vehicle.createVehicleKey();
            if (key != null) {
                vehicle.setCurrentKey(key);
            }
            vehicle.repair();
            VehiclePart door = vehicle.getPassengerDoor(0);
            if (door != null && door.getDoor() != null) {
                door.getDoor().setLocked(false);
            }
        } finally {
            VehiclesDB2.instance.addVehicle(vehicle);
        }
    }

    /**
     * Applies an upright transform and publishes it to clients and the vehicle database.
     *
     * @param vehicle    vehicle to update
     * @param transform  world transform to apply
     * @param rotation   saved rotation that matches the transform
     */
    private static void applyTransform(BaseVehicle vehicle, Transform transform, Quaternionf rotation) {
        vehicle.setWorldTransform(transform);
        vehicle.savedRot.set(rotation);
        vehicle.polyDirty = true;
        vehicle.updateFlags |= BaseVehicle.UpdateFlags.Full;
        VehiclesDB2.instance.updateVehicle(vehicle);
    }

    /**
     * Checks whether a vehicle is moving faster than the idle threshold.
     *
     * @param vehicle vehicle to inspect
     * @return {@code true} when the vehicle is moving
     */
    private static boolean isMoving(BaseVehicle vehicle) {
        return vehicle.getCurrentAbsoluteSpeedKmHour() >= MOVING_SPEED_KMH;
    }

    /**
     * Checks whether a vehicle is not simulated by the server itself.
     *
     * @param vehicle vehicle to inspect
     * @return {@code true} when a client owns the vehicle simulation
     */
    private static boolean isClientControlled(BaseVehicle vehicle) {
        return !vehicle.isNetPlayerAuthorization(BaseVehicle.Authorization.Server);
    }

    /**
     * Inclusive tile range covered by a vehicle body.
     *
     * @param minX lowest covered tile X coordinate
     * @param maxX highest covered tile X coordinate
     * @param minY lowest covered tile Y coordinate
     * @param maxY highest covered tile Y coordinate
     */
    record TileArea(int minX, int maxX, int minY, int maxY) {

        /**
         * Returns the number of covered tile columns.
         *
         * @return covered width in tiles
         */
        int width() {
            return maxX - minX + 1;
        }

        /**
         * Returns the number of covered tile rows.
         *
         * @return covered height in tiles
         */
        int height() {
            return maxY - minY + 1;
        }

        /**
         * Returns the total number of covered tiles.
         *
         * @return covered tile count
         */
        int tileCount() {
            return width() * height();
        }

        /**
         * Checks whether a tile is inside the covered range.
         *
         * @param x tile X coordinate
         * @param y tile Y coordinate
         * @return {@code true} when the tile is covered
         */
        boolean contains(int x, int y) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY;
        }

        /**
         * Moves the covered range by a tile offset.
         *
         * @param dx tile X offset
         * @param dy tile Y offset
         * @return translated covered range
         */
        TileArea translate(int dx, int dy) {
            return new TileArea(minX + dx, maxX + dx, minY + dy, maxY + dy);
        }
    }

    /**
     * Grid offset from a player square used by the spawn search.
     *
     * @param dx horizontal offset in squares
     * @param dy vertical offset in squares
     */
    record GridOffset(int dx, int dy) {

        /**
         * Returns the squared distance of the offset from the origin.
         *
         * @return squared distance in squares
         */
        int distanceSquared() {
            return dx * dx + dy * dy;
        }
    }
}
