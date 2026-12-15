package io.github.brov3r.bettermap.map;

import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.utils.SafehouseUtils;
import org.joml.Vector3f;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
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
     * @return immutable detail snapshot for the current game state
     */
    MapDetails capture(IsoPlayer player, MapScene.Point center, double span, WorldFog fog) {
        if (player == null) {
            return MapDetails.empty();
        }
        int floor = (int) Math.floor(player.getZ());
        List<MapDetails.Room> rooms = captureRooms(center, span, fog);
        List<MapDetails.Vehicle> vehicles = captureVehicles(player, fog);
        List<MapDetails.Zone> zones = captureZones(player, fog);
        return new MapDetails(rooms, vehicles, zones, floor);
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

    private static List<MapDetails.Vehicle> captureVehicles(IsoPlayer player, WorldFog fog) {
        if (fog == null) {
            return List.of();
        }
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return List.of();
        }
        IsoCell cell = world.getCell();
        if (cell == null) {
            return List.of();
        }
        Set<BaseVehicle> source = cell.getVehicles();
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        BaseVehicle ownVehicle = player.getVehicle();
        List<MapDetails.Vehicle> vehicles = new ArrayList<>();
        for (BaseVehicle vehicle : source) {
            if (vehicle == null || vehicle == ownVehicle) {
                continue;
            }
            IsoGridSquare square = vehicle.getSquare();
            if (square == null || !square.isCanSee(0)) {
                continue;
            }
            double x = vehicle.getX();
            double y = vehicle.getY();
            if (!Double.isFinite(x) || !Double.isFinite(y)) {
                continue;
            }
            MapScene.Point point = new MapScene.Point(x, y);
            if (!fog.known(point)) {
                continue;
            }
            String name = vehicle.getScriptName();
            vehicles.add(new MapDetails.Vehicle(point, name == null ? "" : name,
                    vehicleHeading(vehicle)));
        }
        return List.copyOf(vehicles);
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
