package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;

import java.util.List;

/**
 * Immutable snapshot of detailed world layers rendered over the map.
 *
 * @param rooms explored room rectangles on all captured floors
 * @param vehicles current and remembered vehicles
 * @param creatures visible zombies and animals in enabled layers
 * @param zones multiplayer safehouse and public non-PvP zones
 * @param floor active player floor
 */
record MapDetails(List<Room> rooms, List<Vehicle> vehicles, List<Zone> zones, int floor,
        List<Creature> creatures) {
    private static final MapDetails EMPTY = new MapDetails(List.of(), List.of(), List.of(), 0);

    MapDetails {
        rooms = List.copyOf(rooms);
        vehicles = List.copyOf(vehicles);
        zones = List.copyOf(zones);
        creatures = List.copyOf(creatures);
    }

    MapDetails(List<Room> rooms, List<Vehicle> vehicles, List<Zone> zones, int floor) {
        this(rooms, vehicles, zones, floor, List.of());
    }

    record Creature(Point point, boolean animal) {
    }

    /**
     * A rectangular room or room part on a single floor.
     *
     * @param x left map coordinate of the rectangle
     * @param y top map coordinate of the rectangle
     * @param width rectangle width in tiles
     * @param height rectangle height in tiles
     * @param floor floor level the room belongs to
     */
    record Room(int x, int y, int width, int height, int floor) {
    }

    /**
     * A current or last-seen vehicle marker.
     *
     * @param point map position of the vehicle
     * @param name display name of the vehicle
     * @param heading direction angle in radians from east
     * @param remembered whether the position is a past sighting outside current visibility
     */
    record Vehicle(Point point, String name, double heading, boolean remembered) {
        Vehicle(Point point, String name, double heading) {
            this(point, name, heading, false);
        }

        double radius(boolean mini) {
            return mini ? 8.0 : 13.0;
        }
    }

    /**
     * A rectangular multiplayer zone.
     *
     * @param x left map coordinate of the zone
     * @param y top map coordinate of the zone
     * @param width zone width in tiles
     * @param height zone height in tiles
     * @param name display name of the zone, or an empty string when the title is hidden
     * @param safehouse true for a safehouse zone, false for a public non-PvP zone
     */
    record Zone(int x, int y, int width, int height, String name, boolean safehouse) {
    }

    /**
     * Returns an empty detail snapshot with floor zero.
     *
     * @return immutable empty map details
     */
    static MapDetails empty() {
        return EMPTY;
    }

    /**
     * Returns deterministic demo details for the preview scene around the center of the preview town.
     *
     * @return immutable preview map details with two room floors, two vehicles and two zones
     */
    static MapDetails preview() {
        List<Room> rooms = List.of(
                new Room(10540, 9760, 48, 32, 0),
                new Room(10588, 9760, 40, 32, 0),
                new Room(10540, 9792, 88, 28, 0),
                new Room(10548, 9768, 36, 24, 1),
                new Room(10588, 9768, 32, 24, 1));
        List<Vehicle> vehicles = List.of(
                new Vehicle(new Point(10612.0, 9826.0), "Pickup Truck", Math.PI / 2.0),
                new Vehicle(new Point(10586.0, 9838.0), "Sedan", 0.0));
        List<Zone> zones = List.of(
                new Zone(10530, 9750, 110, 90, "Demo Safehouse", true),
                new Zone(10650, 9770, 70, 60, "Demo Safe Zone", false));
        return new MapDetails(rooms, vehicles, zones, 0);
    }
}
