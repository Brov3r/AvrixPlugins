package io.github.brov3r.bettermap.map;

import static io.github.brov3r.bettermap.map.MapLocale.tr;

import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.utils.SafehouseUtils;
import org.joml.Vector3f;
import zombie.characters.Capability;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMetaCell;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.iso.RoomDef;
import zombie.iso.areas.NonPvpZone;
import zombie.iso.areas.SafeHouse;
import zombie.network.GameClient;
import zombie.vehicles.BaseVehicle;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Captures detailed world layers for BetterMap on the game thread.
 */
final class WorldDetails {
    private static final double ROOM_RADIUS = 256.0;
    private static final double ROOM_MAX_SPAN = 1200.0;
    private static final long ROOM_CACHE_NANOS = 1_000_000_000L;
    private static final double ROOM_CACHE_CENTER_EPSILON = 24.0;
    private static final int META_CELL_SIZE = 256;

    private List<MapDetails.Vehicle> vehicles = List.of();
    private List<MapDetails.Room> roomCache = List.of();
    private double roomCacheCenterX;
    private double roomCacheCenterY;
    private long roomCacheNanos;
    private boolean roomCacheValid;

    /**
     * Creates a new details collector with an empty room cache.
     */
    WorldDetails() {
    }

    /**
     * Captures rooms, visible vehicles and accessible multiplayer zones at the current viewport.
     *
     * @param player active local player whose floor and ownership rules are applied
     * @param center viewport center in world coordinates
     * @param span viewport diagonal span in tiles
     * @param fog current fog snapshot used to hide unknown content
     * @param profile current layer preferences, if available
     * @return immutable detail snapshot for the current game state
     */
    MapDetails capture(IsoPlayer player, MapScene.Point center, double span, WorldFog fog, MapProfile profile) {
        if (player == null) {
            return MapDetails.empty();
        }
        int floor = (int) Math.floor(player.getZ());
        Set<MapSession.Layer> layers = profile == null ? MapSession.Layer.defaults() : profile.layers();
        List<MapDetails.Room> rooms = layers.contains(MapSession.Layer.ROOMS)
                ? captureRooms(center, span, fog) : List.of();
        List<MapDetails.Zone> zones = layers.contains(MapSession.Layer.ZONES)
                ? captureZones(player, fog) : List.of();
        List<MapDetails.Vehicle> cars = layers.contains(MapSession.Layer.VEHICLES)
                ? vehicles.stream().filter(car -> fog.contains(car.point())).toList() : List.of();
        return new MapDetails(rooms, cars, zones, floor, creatures(player, profile));
    }

    private static List<MapDetails.Creature> creatures(IsoPlayer player, MapProfile profile) {
        if (profile == null) {
            return List.of();
        }
        boolean zombies = profile.layers().contains(MapSession.Layer.ZOMBIES);
        boolean animals = profile.layers().contains(MapSession.Layer.ANIMALS);
        if (!zombies && !animals) {
            return List.of();
        }
        IsoCell cell = player.getCell();
        if (cell == null) {
            return List.of();
        }
        List<MapDetails.Creature> result = new ArrayList<>();
        if (zombies) {
            collect(result, cell.getZombieList(), false);
        }
        if (animals) {
            collect(result, cell.getAnimals(), true);
        }
        return result;
    }

    private static void collect(List<MapDetails.Creature> result,
            Iterable<? extends IsoGameCharacter> characters, boolean animal) {
        for (IsoGameCharacter character : characters) {
            if (character == null || character.isDead() || character.isInvisible()) {
                continue;
            }
            IsoGridSquare square = character.getCurrentSquare();
            if (square != null && square.isCanSee(0)) {
                result.add(new MapDetails.Creature(new MapScene.Point(character.getX(), character.getY()), animal));
            }
        }
    }

    private List<MapDetails.Room> captureRooms(MapScene.Point center, double span, WorldFog fog) {
        if (center == null || !Double.isFinite(center.x()) || !Double.isFinite(center.y())
                || Double.isNaN(span) || span > ROOM_MAX_SPAN) {
            return List.of();
        }
        double centerX = center.x();
        double centerY = center.y();
        long now = System.nanoTime();
        List<MapDetails.Room> rooms;
        if (roomCacheValid && now - roomCacheNanos < ROOM_CACHE_NANOS
                && Math.abs(centerX - roomCacheCenterX) <= ROOM_CACHE_CENTER_EPSILON
                && Math.abs(centerY - roomCacheCenterY) <= ROOM_CACHE_CENTER_EPSILON) {
            rooms = roomCache;
        } else {
            rooms = scanRooms(centerX, centerY);
            roomCache = rooms;
            roomCacheCenterX = centerX;
            roomCacheCenterY = centerY;
            roomCacheNanos = now;
            roomCacheValid = true;
        }
        if (rooms.isEmpty() || fog == null) {
            return List.of();
        }
        List<MapDetails.Room> known = new ArrayList<>();
        for (MapDetails.Room room : rooms) {
            double maxX = (double) room.x() + room.width() - 1.0;
            double maxY = (double) room.y() + room.height() - 1.0;
            if (fog.intersectsKnown(room.x(), room.y(), maxX, maxY)) {
                known.add(room);
            }
        }
        if (known.size() == rooms.size()) {
            return rooms;
        }
        return List.copyOf(known);
    }

    private static List<MapDetails.Room> scanRooms(double centerX, double centerY) {
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return List.of();
        }
        IsoMetaGrid metaGrid = world.getMetaGrid();
        if (metaGrid == null) {
            return List.of();
        }
        double rawMinCellX = Math.floor((centerX - ROOM_RADIUS) / META_CELL_SIZE);
        double rawMaxCellX = Math.floor((centerX + ROOM_RADIUS) / META_CELL_SIZE);
        double rawMinCellY = Math.floor((centerY - ROOM_RADIUS) / META_CELL_SIZE);
        double rawMaxCellY = Math.floor((centerY + ROOM_RADIUS) / META_CELL_SIZE);
        int gridMinX = metaGrid.getMinX();
        int gridMinY = metaGrid.getMinY();
        int gridMaxX = metaGrid.getMaxX();
        int gridMaxY = metaGrid.getMaxY();
        if (rawMaxCellX < gridMinX || rawMinCellX > gridMaxX
                || rawMaxCellY < gridMinY || rawMinCellY > gridMaxY) {
            return List.of();
        }
        long minCellX = (long) Math.max(rawMinCellX, (double) gridMinX);
        long maxCellX = (long) Math.min(rawMaxCellX, (double) gridMaxX);
        long minCellY = (long) Math.max(rawMinCellY, (double) gridMinY);
        long maxCellY = (long) Math.min(rawMaxCellY, (double) gridMaxY);
        if (minCellX > maxCellX || minCellY > maxCellY) {
            return List.of();
        }
        double radiusSquared = ROOM_RADIUS * ROOM_RADIUS;
        List<MapDetails.Room> rooms = new ArrayList<>();
        Set<RoomDef> seen = new HashSet<>();
        for (long cellY = minCellY; cellY <= maxCellY; cellY++) {
            for (long cellX = minCellX; cellX <= maxCellX; cellX++) {
                IsoMetaCell metaCell = metaGrid.getCellData((int) cellX, (int) cellY);
                if (metaCell == null || metaCell.roomList == null) {
                    continue;
                }
                for (RoomDef room : metaCell.roomList) {
                    if (room == null || !room.isExplored() || !seen.add(room)) {
                        continue;
                    }
                    List<RoomDef.RoomRect> rects = room.getRects();
                    if (rects == null) {
                        continue;
                    }
                    for (RoomDef.RoomRect rect : rects) {
                        if (rect == null || rect.getW() <= 0 || rect.getH() <= 0) {
                            continue;
                        }
                        if (rectWithinRadius(rect.getX(), rect.getY(), rect.getW(), rect.getH(),
                                centerX, centerY, radiusSquared)) {
                            rooms.add(new MapDetails.Room(rect.getX(), rect.getY(), rect.getW(),
                                    rect.getH(), room.getZ()));
                        }
                    }
                }
            }
        }
        return List.copyOf(rooms);
    }

    private static boolean rectWithinRadius(int x, int y, int width, int height,
            double centerX, double centerY, double radiusSquared) {
        double right = (double) x + width;
        double bottom = (double) y + height;
        double closestX = Math.max(x, Math.min(centerX, right));
        double closestY = Math.max(y, Math.min(centerY, bottom));
        double dx = centerX - closestX;
        double dy = centerY - closestY;
        return dx * dx + dy * dy <= radiusSquared;
    }

    void sampleVehicles(IsoPlayer player, VehicleMemory memory) {
        IsoWorld world = IsoWorld.instance;
        IsoCell cell = world == null ? null : world.getCell();
        if (cell == null || cell.getVehicles() == null) {
            return;
        }
        BaseVehicle own = player.getVehicle();
        List<VehicleMemory.Sighting> visible = new ArrayList<>();
        for (BaseVehicle vehicle : cell.getVehicles()) {
            if (vehicle == null || vehicle == own) {
                continue;
            }
            IsoGridSquare square = vehicle.getSquare();
            if (square == null || !square.isCanSee(0)) {
                continue;
            }
            double x = vehicle.getX();
            double y = vehicle.getY();
            if (Math.hypot(player.getX() - x, player.getY() - y) <= 30) {
                visible.add(new VehicleMemory.Sighting(vehicleId(vehicle), new MapScene.Point(x, y),
                        square.getZ(), vehicleHeading(vehicle), vehicleName(vehicle)));
            }
        }
        vehicles = memory.observe(visible, own == null ? null : vehicleId(own), car -> {
            double x = car.point().x();
            double y = car.point().y();
            if (Math.hypot(player.getX() - x, player.getY() - y) > 30) {
                return false;
            }
            IsoGridSquare square = cell.getGridSquare((int) Math.floor(x), (int) Math.floor(y), car.floor());
            return square != null && square.isCanSee(0);
        });
    }

    private static String vehicleId(BaseVehicle vehicle) {
        // Network IDs are reassigned on reconnect, while the mechanical ID is serialized with the car.
        return vehicle.getMechanicalID() + ":" + vehicle.getScriptName();
    }

    private static String vehicleName(BaseVehicle vehicle) {
        var script = vehicle.getScript();
        if (script != null) {
            String model = script.getCarModelName();
            if (model == null || model.isBlank()) {
                model = script.getName();
            }
            String name = Translator.getTextOrNull("IGUI_VehicleName" + model);
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        return tr("vehicle.name");
    }

    private static double vehicleHeading(BaseVehicle vehicle) {
        Vector3f forward = vehicle.getForwardVector(new Vector3f());
        if (forward != null && Float.isFinite(forward.x) && Float.isFinite(forward.y)
                && Float.isFinite(forward.z)) {
            double horizontal = Math.hypot(forward.x, forward.z);
            if (Double.isFinite(horizontal) && horizontal > 1.0e-4) {
                return Math.atan2(forward.z, forward.x);
            }
        }
        return 0.0;
    }

    private static List<MapDetails.Zone> captureZones(IsoPlayer player, WorldFog fog) {
        if (fog == null) {
            return List.of();
        }
        List<MapDetails.Zone> zones = new ArrayList<>();
        boolean canSetupSafehouses = PermissionsManager.hasCapability(
                player, Capability.CanSetupSafehouses);
        List<SafeHouse> safehouses = SafehouseUtils.getSafehouses();
        for (SafeHouse house : safehouses) {
            if (house == null) {
                continue;
            }
            if (!canSetupSafehouses && !SafehouseUtils.isMember(house, GameClient.username)) {
                continue;
            }
            addZone(zones, house.getX(), house.getY(), house.getW(), house.getH(),
                    house.getTitle(), true, fog);
        }
        for (NonPvpZone zone : NonPvpZone.getAllZones()) {
            if (zone == null) {
                continue;
            }
            int x = zone.getX();
            int y = zone.getY();
            addZone(zones, x, y, zone.getX2() - x, zone.getY2() - y,
                    zone.getTitle(), false, fog);
        }
        return List.copyOf(zones);
    }

    private static void addZone(List<MapDetails.Zone> zones, int x, int y, int width, int height,
            String title, boolean safehouse, WorldFog fog) {
        if (width <= 0 || height <= 0) {
            return;
        }
        double maxX = (double) x + width - 1.0;
        double maxY = (double) y + height - 1.0;
        if (!fog.intersectsKnown(x, y, maxX, maxY)) {
            return;
        }
        double centerX = x + width / 2.0;
        double centerY = y + height / 2.0;
        boolean centerKnown = fog.known(new MapScene.Point(centerX, centerY));
        String name = centerKnown && title != null ? title : "";
        zones.add(new MapDetails.Zone(x, y, width, height, name, safehouse));
    }
}
