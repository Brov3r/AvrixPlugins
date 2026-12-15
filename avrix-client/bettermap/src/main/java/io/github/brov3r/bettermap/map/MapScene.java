package io.github.brov3r.bettermap.map;

import java.util.List;

/**
 * Immutable snapshot of the map content for both the test preview district and the live world.
 *
 * @param areas map polygons such as water, green spaces and building footprints
 * @param roads road polylines with shared intersection points
 * @param places named points of interest
 * @param people player and remote people markers
 */
record MapScene(List<Area> areas, List<Road> roads, List<Place> places, List<Person> people) {
    MapScene {
        areas = List.copyOf(areas);
        roads = List.copyOf(roads);
        places = List.copyOf(places);
        people = List.copyOf(people);
    }

    /**
     * A point in map coordinates.
     *
     * @param x horizontal coordinate, increasing eastward
     * @param y vertical coordinate, increasing southward
     */
    record Point(double x, double y) {
    }

    /**
     * Semantic category of a map area or place marker.
     */
    enum Kind {
        /** Water bodies such as rivers and ponds. */
        WATER,
        /** Wooded areas outside the dense town. */
        FOREST,
        /** Public green spaces and parks. */
        PARK,
        /** Residential houses and farm dwellings. */
        HOUSE,
        /** Commercial shops and retail buildings. */
        SHOP,
        /** Civic and public service buildings. */
        CIVIC,
        /** Industrial buildings, warehouses and quarry sites. */
        INDUSTRY,
        /** Road surface polygons for regular streets. */
        ROAD,
        /** Road surface polygons for arterial highways. */
        HIGHWAY,
        /** Unvisited areas obscured by fog. */
        FOG
    }

    /**
     * A closed polygon in map coordinates.
     *
     * @param kind semantic category of the area
     * @param points polygon vertices in order
     */
    record Area(Kind kind, List<Point> points) {
        Area {
            points = List.copyOf(points);
        }
    }

    /**
     * A named road polyline.
     *
     * @param name display name of the road
     * @param major whether the road is an arterial road
     * @param points polyline vertices in order, including shared intersections
     */
    record Road(String name, boolean major, List<Point> points) {
        Road {
            points = List.copyOf(points);
        }
    }

    /**
     * A named place marker anchored at a map site.
     *
     * @param name display name of the place
     * @param kind semantic category of the place marker
     * @param point anchor point in map coordinates
     */
    record Place(String name, Kind kind, Point point) {
    }

    /**
     * A person marker on the map.
     *
     * @param name display name of the person
     * @param point position in map coordinates
     * @param heading direction angle in radians from east
     * @param local whether this person is the local player
     * @param speedKph speed in kilometers per hour, or zero when unknown
     */
    record Person(String name, Point point, double heading, boolean local, double speedKph) {
        /**
         * Creates a person marker with unknown speed.
         *
         * @param name display name of the person
         * @param point position in map coordinates
         * @param heading direction angle in radians from east
         * @param local whether this person is the local player
         */
        Person(String name, Point point, double heading, boolean local) {
            this(name, point, heading, local, 0.0);
        }
    }
}
