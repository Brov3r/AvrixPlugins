package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.WorldEnvironmentUtils;
import io.github.brov3r.citizens.movement.WorldInteraction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Food;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.areas.SafeHouse;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoWindow;
import zombie.iso.weather.ClimateManager;
import zombie.network.ServerMap;

import java.util.List;
import java.util.Locale;

/**
 * Loaded server world adapter for autonomous wanderer goals.
 * <p>
 * Every query inspects only already loaded squares, never forces chunk loading, and limits object,
 * container and item inspection per tile. Failures of optional world queries are logged at debug
 * level and reported as unavailable or unsafe instead of propagating into the autonomy loop.
 */
final class GameGoalWorld implements GoalWorld {

    private static final Logger LOGGER = LoggerFactory.getLogger(GameGoalWorld.class);
    private static final int MAX_OBJECTS_PER_SQUARE = 8;
    private static final int MAX_CONTAINERS_PER_OBJECT = 2;
    private static final int MAX_ITEMS_PER_CONTAINER = 16;
    private final boolean allowDoors;
    private final int activationRadius;
    private final boolean checkClaims;

    GameGoalWorld(boolean allowDoors, int activationRadius) {
        this(allowDoors, activationRadius, true);
    }

    private GameGoalWorld(boolean allowDoors, int activationRadius, boolean checkClaims) {
        this.allowDoors = allowDoors;
        this.activationRadius = activationRadius;
        this.checkClaims = checkClaims;
    }

    /**
     * Bounds the next outdoor waypoint to the current observer's activation area.
     *
     * @param citizen member choosing the waypoint
     * @return a snapshot of the travel bounds without any player references
     */
    @Override
    public LocalRoutes travelArea(Citizen citizen) {
        return Wanderers.travelArea(citizen, activationRadius);
    }

    /**
     * Checks local connectivity through loaded terrain and permitted doors.
     *
     * @param x starting tile x coordinate
     * @param y starting tile y coordinate
     * @param z current floor
     * @param radius goal scan radius in tiles
     * @return reachable stand tiles for this selection
     */
    @Override
    public LocalRoutes routesFrom(int x, int y, int z, int radius) {
        // Avoid walking the full safehouse list for every edge of a claim-free search.
        int reach = radius + LocalRoutes.DETOUR_MARGIN;
        if (SafeHouse.getSafehouseOverlapping(x - reach, y - reach, x + reach + 1, y + reach + 1) == null) {
            return LocalRoutes.scan(new GameGoalWorld(allowDoors, activationRadius, false), x, y, z, radius);
        }
        return LocalRoutes.scan(this, x, y, z, radius);
    }

    /**
     * Checks whether a same-floor server tile is currently loaded.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return true when the exact loaded server tile exists
     */
    @Override
    public boolean loaded(int x, int y, int z) {
        return square(x, y, z) != null;
    }

    /**
     * Checks whether a loaded tile is walkable and free of fire and occupants.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return true when the loaded square is safe to stand on
     */
    @Override
    public boolean walkable(int x, int y, int z) {
        IsoGridSquare square = square(x, y, z);
        if (square == null) {
            return false;
        }
        try {
            return WorldInteraction.walkable(square)
                    && square.isFree(true)
                    && !square.haveFire()
                    && !square.hasFireObject()
                    && !square.hasLitCampfire();
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect walkability at ({},{},{})", x, y, z, e);
            return false;
        }
    }

    /**
     * Checks whether a loaded tile belongs to a room.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return true when the loaded tile is inside a room
     */
    @Override
    public boolean interior(int x, int y, int z) {
        IsoGridSquare square = square(x, y, z);
        if (square == null) {
            return false;
        }
        try {
            return square.isInARoom();
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect room state at ({},{},{})", x, y, z, e);
            return false;
        }
    }

    /**
     * Returns a stable non-zero key for a loaded interior tile.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return room key, or zero for a missing or exterior tile
     */
    @Override
    public long roomKey(int x, int y, int z) {
        IsoGridSquare square = square(x, y, z);
        if (square == null || !interior(x, y, z)) {
            return 0L;
        }
        try {
            long roomId = square.getRoomID();
            if (roomId != -1L) {
                return roomId + 1L;
            }
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect room identifier at ({},{},{})", x, y, z, e);
        }
        long fx = x & 0xffffffffL;
        long fy = y & 0xffffffffL;
        long fallback = ((fx << 32) | fy) | Long.MIN_VALUE;
        return fallback == 0L ? Long.MIN_VALUE : fallback;
    }

    /**
     * Checks which bounded supply kinds exist in static containers on a loaded tile.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z integer floor
     * @return supply bitmask, or zero when no matching item was found
     */
    @Override
    public int containerMask(int x, int y, int z) {
        IsoGridSquare square = square(x, y, z);
        if (square == null) {
            return 0;
        }
        try {
            List<IsoObject> objects = square.getObjects();
            if (objects == null) {
                return 0;
            }
            int mask = 0;
            int objectLimit = Math.min(objects.size(), MAX_OBJECTS_PER_SQUARE);
            for (int objectIndex = 0; objectIndex < objectLimit; objectIndex++) {
                IsoObject object = objects.get(objectIndex);
                if (object == null) {
                    continue;
                }
                int containerLimit = Math.min(object.getContainerCount(),
                        MAX_CONTAINERS_PER_OBJECT);
                for (int containerIndex = 0; containerIndex < containerLimit;
                        containerIndex++) {
                    ItemContainer container = object.getContainerByIndex(containerIndex);
                    if (!validContainer(container, object, square)) {
                        continue;
                    }
                    mask |= containerItemsMask(container, x, y, z);
                }
            }
            return mask;
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect containers at ({},{},{})", x, y, z, e);
            return 0;
        }
    }

    /**
     * Checks whether one stand tile can approach a target tile.
     *
     * @param sourceX source stand tile x coordinate
     * @param sourceY source stand tile y coordinate
     * @param targetX target tile x coordinate
     * @param targetY target tile y coordinate
     * @param z integer floor shared by both tiles
     * @return true when normal approach across the shared edge is allowed
     */
    @Override
    public boolean approachable(int sourceX, int sourceY, int targetX, int targetY, int z) {
        try {
            return WorldInteraction.approachable(sourceX, sourceY, targetX, targetY, z);
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect approach from ({},{},{}) to ({},{},{})",
                    sourceX, sourceY, z, targetX, targetY, z, e);
            return false;
        }
    }

    /**
     * Checks whether a cardinal neighbor can finish an autonomous route beside a target tile,
     * including door edges that the autonomous navigator may open.
     *
     * @param sourceX source neighbor tile x coordinate
     * @param sourceY source neighbor tile y coordinate
     * @param targetX target tile x coordinate
     * @param targetY target tile y coordinate
     * @param z integer floor shared by both tiles
     * @return true when the neighbor can be chosen as an autonomous route goal beside the target
     */
    @Override
    public boolean routeAccessible(int sourceX, int sourceY, int targetX, int targetY, int z) {
        if (Math.abs(targetX - sourceX) + Math.abs(targetY - sourceY) != 1) {
            return false;
        }
        IsoGridSquare source = square(sourceX, sourceY, z);
        IsoGridSquare target = square(targetX, targetY, z);
        if (source == null || target == null) {
            return false;
        }
        try {
            if (!WorldInteraction.walkable(source) || !WorldInteraction.walkable(target)) {
                return false;
            }
            if (approachable(sourceX, sourceY, targetX, targetY, z)) {
                return !source.testCollideAdjacentAdvanced(targetX - sourceX, targetY - sourceY, 0, false);
            }
            return source.getDoorTo(target) instanceof IsoDoor door
                    && !door.isDestroyed() && !door.isBarricaded() && !door.isForceLocked()
                    && !door.isGarageDoor() && IsoDoor.getDoubleDoorIndex(door) == -1
                    && !door.isHoppable()
                    && (door.isOpen() ? !source.isDoorBlockedTo(target)
                    : allowDoors && !door.isLocked() && !door.isLockedByKey() && !door.isObstructed()
                    && (!door.hasModData() || !Boolean.TRUE.equals(door.getModData().rawget("CustomLock"))));
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect route access from ({},{},{}) to ({},{},{})",
                    sourceX, sourceY, z, targetX, targetY, z, e);
            return false;
        }
    }

    /**
     * Returns the current fractional world hour.
     *
     * @return finite fractional hour, or zero when the world clock is unavailable
     */
    @Override
    public float timeOfDay() {
        try {
            float time = WorldEnvironmentUtils.getTimeOfDay();
            return Float.isFinite(time) ? time : 0f;
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to read world time of day", e);
            return 0f;
        }
    }

    /**
     * Checks whether it is currently raining.
     *
     * @return true when precipitation is active, false when clear or unavailable
     */
    @Override
    public boolean raining() {
        try {
            return WorldEnvironmentUtils.isRaining();
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to read world rain state", e);
            return false;
        }
    }

    /**
     * Checks outdoor temperature against the cold-weather shelter threshold.
     *
     * @return true when the air temperature is at most five degrees Celsius
     */
    @Override
    public boolean cold() {
        ClimateManager climate = ClimateManager.getInstance();
        return climate != null && climate.getTemperature() <= 5f;
    }

    /**
     * Checks a loaded square for a corpse or signs of forced entry.
     *
     * @param x tile x coordinate
     * @param y tile y coordinate
     * @param z current floor
     * @return true when a disturbance is visible
     */
    @Override
    public boolean clue(int x, int y, int z) {
        IsoGridSquare square = square(x, y, z);
        if (square == null) {
            return false;
        }
        IsoWindow window = square.getWindow();
        return square.getDeadBody() != null || square.getBrokenGlass() != null
                || window != null && window.isSmashed();
    }

    private int containerItemsMask(ItemContainer container, int x, int y, int z) {
        try {
            List<InventoryItem> items = container.getItems();
            if (items == null) {
                return 0;
            }
            int mask = 0;
            int itemLimit = Math.min(items.size(), MAX_ITEMS_PER_CONTAINER);
            for (int index = 0; index < itemLimit; index++) {
                InventoryItem item = items.get(index);
                if (item != null) {
                    mask |= classify(item);
                }
            }
            return mask;
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to inspect container items at ({},{},{})", x, y, z, e);
            return 0;
        }
    }

    private static int classify(InventoryItem item) {
        int mask = 0;
        String category = item.getCategory();
        String type = item.getType();
        String fullType = item.getFullType();
        if (item instanceof Food || item.IsFood() || "Food".equalsIgnoreCase(category)) {
            mask |= GoalWorld.SUPPLY_FOOD;
        }
        if (item.isWaterSource() || "Water".equalsIgnoreCase(category)
                || containsWater(type) || containsWater(fullType)) {
            mask |= GoalWorld.SUPPLY_WATER;
        }
        if ("First Aid".equalsIgnoreCase(category) || "Medical".equalsIgnoreCase(category)
                || containsMedical(type) || containsMedical(fullType)) {
            mask |= GoalWorld.SUPPLY_MEDICAL;
        }
        return mask;
    }

    private static boolean containsWater(String value) {
        return value != null && value.toLowerCase(Locale.ROOT).contains("water");
    }

    private static boolean containsMedical(String value) {
        if (value == null) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("bandage") || lower.contains("pills")
                || lower.contains("firstaid") || lower.contains("medical");
    }

    private static boolean validContainer(ItemContainer container, IsoObject object,
                                          IsoGridSquare square) {
        if (container == null || object == null || container.getParent() != object) {
            return false;
        }
        if (container.getSquare() != square || container.getCharacter() != null
                || container.getContainingItem() != null
                || container.getOutermostContainer() != container
                || container.getWorldItem() != null
                || container.getVehicle() != null
                || container.getVehiclePart() != null
                || container.isVehiclePart() || container.isVehicleSeat()) {
            return false;
        }
        if (!container.isExplored()) {
            return false;
        }
        String type = container.getType();
        return type != null && !"floor".equalsIgnoreCase(type);
    }

    static boolean entersSafehouse(Citizen from, Citizen to) {
        int x = (int) Math.floor(from.x());
        int y = (int) Math.floor(from.y());
        int nx = (int) Math.floor(to.x());
        int ny = (int) Math.floor(to.y());
        if (x == nx && y == ny) {
            return false;
        }
        for (SafeHouse house : SafeHouse.getSafehouseList()) {
            if (crossesBoundary(x, y, nx, ny, house.getX(), house.getY(), house.getX2(), house.getY2())) {
                return true;
            }
        }
        return false;
    }

    static boolean crossesBoundary(int x, int y, int nx, int ny, int left, int top, int right, int bottom) {
        return nx >= left && nx < right && ny >= top && ny < bottom
                && (x < left || x >= right || y < top || y >= bottom);
    }

    private IsoGridSquare square(int x, int y, int z) {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return null;
        }
        IsoGridSquare square = map.getGridSquare(x, y, z);
        if (square == null || square.getX() != x || square.getY() != y || square.getZ() != z) {
            return null;
        }
        return !checkClaims || SafeHouse.getSafeHouse(square) == null ? square : null;
    }
}
