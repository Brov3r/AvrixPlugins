package io.github.brov3r.bettermap.map;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Builds the deterministic fictional town used for the interactive map preview.
 */
final class PreviewScene {
    private static final double CENTER_X = 10600.0;
    private static final double CENTER_Y = 9800.0;
    private static final double EXTENT_X = 1800.0;
    private static final double EXTENT_Y = 1250.0;
    private static final double MIN_X = CENTER_X - EXTENT_X;
    private static final double MAX_X = CENTER_X + EXTENT_X;
    private static final double MIN_Y = CENTER_Y - EXTENT_Y;
    private static final double MAX_Y = CENTER_Y + EXTENT_Y;

    private static final double BLOCK_MARGIN = 12.0;
    private static final double WEST_OUTER_X = 9915.0;
    private static final double EAST_OUTER_X = 11285.0;
    private static final double SOUTH_OUTER_Y = 10470.0;
    private static final double ORCHARD_JUNCTION_Y = 9020.0;
    private static final double QUARRY_JUNCTION_Y = 10540.0;

    private static final double[] ROAD_X = {
        10125.0, 10220.0, 10315.0, 10410.0, 10505.0, 10600.0,
        10695.0, 10790.0, 10885.0, 10980.0, 11075.0
    };

    private static final double[] ROAD_Y = {
        9630.0, 9715.0, 9800.0, 9885.0, 9970.0, 10055.0, 10140.0, 10225.0, 10310.0
    };

    private static final String[] EAST_WEST_NAMES = {
        "River St", "Elm St", "Main St", "Washington St", "Park Ave",
        "Jackson St", "Lincoln St", "Highland St", "South St"
    };

    private static final String[] NORTH_SOUTH_NAMES = {
        "Willow Ave", "Cherry Ave", "Pine Ave", "Birch Ave", "Maple Ave", "Oak Ave",
        "Spruce Ave", "Chestnut Ave", "Walnut Ave", "Cedar Ave", "Union Ave"
    };

    private PreviewScene() {
        throw new UnsupportedOperationException("PreviewScene is a utility class and cannot be instantiated.");
    }

    /**
     * Creates the deterministic preview scene with a fictional demo town.
     *
     * @return immutable map scene containing areas, roads, places and people
     */
    static MapScene create() {
        return new MapScene(createAreas(), createRoads(), createPlaces(), createPeople());
    }

    private static List<MapScene.Area> createAreas() {
        List<MapScene.Area> areas = new ArrayList<>();
        addRiver(areas);
        addForests(areas);
        addRiversidePark(areas);
        addCommercialBlocks(areas);
        addCivicBlocks(areas);
        addFoundersPark(areas);
        addIndustrialDistrict(areas);
        addRuralLandmarks(areas);
        addResidentialBlocks(areas);
        addFog(areas);
        return areas;
    }

    private static void addRiver(List<MapScene.Area> areas) {
        int segments = 56;
        List<MapScene.Point> points = new ArrayList<>((segments + 1) * 2);
        for (int i = 0; i <= segments; i++) {
            double x = MIN_X + (MAX_X - MIN_X) * i / segments;
            points.add(new MapScene.Point(x, riverNorthY(x)));
        }
        for (int i = segments; i >= 0; i--) {
            double x = MIN_X + (MAX_X - MIN_X) * i / segments;
            points.add(new MapScene.Point(x, riverSouthY(x)));
        }
        areas.add(new MapScene.Area(MapScene.Kind.WATER, points));
    }

    private static double riverCenterY(double x) {
        double t = (x - MIN_X) / (MAX_X - MIN_X);
        double broadMeander = 30.0 * Math.sin(t * Math.PI * 3.4 + 0.4);
        double fineMeander = 8.0 * Math.sin(t * Math.PI * 8.2 - 0.7);
        return 9435.0 + broadMeander + fineMeander;
    }

    private static double riverHalfWidth(double x) {
        return 58.0 + 7.0 * Math.sin((x - MIN_X) / 290.0 + 0.9);
    }

    private static double riverNorthY(double x) {
        return riverCenterY(x) - riverHalfWidth(x);
    }

    private static double riverSouthY(double x) {
        return riverCenterY(x) + riverHalfWidth(x);
    }

    private static void addForests(List<MapScene.Area> areas) {
        areas.add(blob(MapScene.Kind.FOREST, 9130.0, 8890.0, 280.0, 300.0, 0.3));
        areas.add(blob(MapScene.Kind.FOREST, 11740.0, 8920.0, 330.0, 270.0, 1.7));
        areas.add(blob(MapScene.Kind.FOREST, 9210.0, 10140.0, 280.0, 235.0, 2.9));
        areas.add(blob(MapScene.Kind.FOREST, 9460.0, 10720.0, 370.0, 195.0, 4.1));
        areas.add(blob(MapScene.Kind.FOREST, 11650.0, 10250.0, 240.0, 205.0, 5.6));
    }

    private static MapScene.Area blob(MapScene.Kind kind, double centerX, double centerY,
            double radiusX, double radiusY, double phase) {
        int vertexCount = 14;
        List<MapScene.Point> points = new ArrayList<>(vertexCount);
        for (int i = 0; i < vertexCount; i++) {
            double angle = 2.0 * Math.PI * i / vertexCount;
            double waveA = 0.08 * Math.sin(3.0 * angle + phase);
            double waveB = 0.04 * Math.cos(5.0 * angle - phase);
            double wobble = 0.88 + waveA + waveB;
            double x = centerX + Math.cos(angle) * radiusX * wobble;
            double y = centerY + Math.sin(angle) * radiusY * wobble;
            points.add(new MapScene.Point(x, y));
        }
        return new MapScene.Area(kind, points);
    }

    private static void addRiversidePark(List<MapScene.Area> areas) {
        double startX = 10260.0;
        double endX = 10540.0;
        int samples = 8;
        List<MapScene.Point> points = new ArrayList<>(samples + 3);
        for (int i = 0; i <= samples; i++) {
            double x = startX + (endX - startX) * i / samples;
            points.add(new MapScene.Point(x, riverSouthY(x) + 18.0));
        }
        points.add(new MapScene.Point(endX, 9614.0));
        points.add(new MapScene.Point(startX, 9614.0));
        areas.add(new MapScene.Area(MapScene.Kind.PARK, points));
    }

    private static void addCommercialBlocks(List<MapScene.Area> areas) {
        // Storefronts west of Town Hall.
        addBlockRect(areas, MapScene.Kind.SHOP, 3, 1, 1.0, 3.0, 30.0, 22.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 3, 1, 35.0, 3.0, 34.0, 20.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 3, 1, 6.0, 31.0, 24.0, 24.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 3, 1, 36.0, 29.0, 30.0, 26.0);

        // Market block north-east of Main St and Oak Ave.
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 1, 2.0, 4.0, 38.0, 28.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 1, 44.0, 4.0, 25.0, 22.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 1, 2.0, 37.0, 24.0, 20.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 1, 30.0, 36.0, 39.0, 21.0);

        // Diner block south-west of Main St and Oak Ave.
        addBlockRect(areas, MapScene.Kind.SHOP, 4, 2, 3.0, 5.0, 30.0, 24.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 4, 2, 37.0, 4.0, 31.0, 23.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 4, 2, 8.0, 35.0, 25.0, 22.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 4, 2, 38.0, 32.0, 29.0, 25.0);

        // Shops south-east of Main St and Oak Ave.
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 2, 2.0, 4.0, 30.0, 22.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 2, 35.0, 4.0, 34.0, 24.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 5, 2, 10.0, 32.0, 48.0, 24.0);

        // Gas station on the eastern stretch of Main St.
        addBlockRect(areas, MapScene.Kind.SHOP, 8, 2, 6.0, 6.0, 42.0, 24.0);
        addBlockRect(areas, MapScene.Kind.SHOP, 8, 2, 51.0, 36.0, 16.0, 19.0);
    }

    private static void addCivicBlocks(List<MapScene.Area> areas) {
        // Town Hall north-west of Main St and Oak Ave.
        addBlockRect(areas, MapScene.Kind.CIVIC, 4, 1, 7.0, 8.0, 57.0, 30.0);

        // Clinic east of Oak Ave along Main St.
        addBlockRect(areas, MapScene.Kind.CIVIC, 6, 2, 9.0, 5.0, 53.0, 34.0);

        // School east of the clinic along Main St.
        addBlockRect(areas, MapScene.Kind.CIVIC, 7, 2, 5.0, 6.0, 61.0, 25.0);
        addBlockRect(areas, MapScene.Kind.CIVIC, 7, 2, 14.0, 37.0, 43.0, 18.0);
    }

    private static void addFoundersPark(List<MapScene.Area> areas) {
        double minX = ROAD_X[5] + BLOCK_MARGIN;
        double maxX = ROAD_X[6] - BLOCK_MARGIN;
        double minY = ROAD_Y[4] + BLOCK_MARGIN;
        double maxY = ROAD_Y[5] - BLOCK_MARGIN;
        areas.add(chamferedRectangle(MapScene.Kind.PARK, minX, minY, maxX, maxY, 8.0));
    }

    private static void addIndustrialDistrict(List<MapScene.Area> areas) {
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 1, 7, 4.0, 7.0, 62.0, 28.0);
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 1, 7, 8.0, 41.0, 26.0, 16.0);

        // Warehouse site on Pine Ave.
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 2, 7, 3.0, 8.0, 44.0, 38.0);
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 2, 7, 51.0, 12.0, 17.0, 30.0);

        addBlockRect(areas, MapScene.Kind.INDUSTRY, 3, 7, 5.0, 5.0, 28.0, 24.0);
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 3, 7, 38.0, 5.0, 28.0, 24.0);
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 3, 7, 10.0, 34.0, 52.0, 22.0);

        addBlockRect(areas, MapScene.Kind.INDUSTRY, 8, 7, 5.0, 6.0, 60.0, 30.0);
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 8, 7, 18.0, 41.0, 36.0, 15.0);

        addBlockRect(areas, MapScene.Kind.INDUSTRY, 9, 7, 8.0, 5.0, 55.0, 24.0);
        addBlockRect(areas, MapScene.Kind.INDUSTRY, 9, 7, 14.0, 35.0, 43.0, 22.0);
    }

    private static void addRuralLandmarks(List<MapScene.Area> areas) {
        // Hilltop Farm complex north-west of town.
        areas.add(rectangle(MapScene.Kind.HOUSE, 9500.0, 8830.0, 34.0, 28.0));
        areas.add(rectangle(MapScene.Kind.INDUSTRY, 9560.0, 8818.0, 52.0, 34.0));
        areas.add(rectangle(MapScene.Kind.HOUSE, 9506.0, 8882.0, 24.0, 22.0));

        // Quarry yard south-east of town.
        areas.add(polygon(MapScene.Kind.INDUSTRY,
                11580.0, 10815.0,
                11725.0, 10782.0,
                11850.0, 10835.0,
                11845.0, 10925.0,
                11655.0, 10948.0,
                11588.0, 10885.0));
    }

    private static void addResidentialBlocks(List<MapScene.Area> areas) {
        for (int col = 0; col < ROAD_X.length - 1; col++) {
            for (int row = 0; row < ROAD_Y.length - 1; row++) {
                if (isSpecialBlock(col, row)) {
                    continue;
                }
                double minX = ROAD_X[col] + BLOCK_MARGIN;
                double maxX = ROAD_X[col + 1] - BLOCK_MARGIN;
                double minY = ROAD_Y[row] + BLOCK_MARGIN;
                double maxY = ROAD_Y[row + 1] - BLOCK_MARGIN;
                Random random = new Random(73_001L + col * 97L + row * 1_003L);
                addResidentialBlock(areas, minX, minY, maxX, maxY, random);
            }
        }
    }

    private static boolean isSpecialBlock(int col, int row) {
        if (row == 1 && col >= 3 && col <= 5) {
            return true;
        }
        if (row == 2 && col >= 4 && col <= 8) {
            return true;
        }
        if (row == 4 && col == 5) {
            return true;
        }
        return row == 7 && ((col >= 1 && col <= 3) || col >= 8);
    }

    private static void addResidentialBlock(List<MapScene.Area> areas, double minX, double minY,
            double maxX, double maxY, Random random) {
        double gapX = 7.0;
        double gapY = 7.0;
        double cellWidth = (maxX - minX - gapX) / 2.0;
        double cellHeight = (maxY - minY - gapY) / 2.0;
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 2; col++) {
                double width = 19.0 + random.nextDouble() * 8.0;
                double height = 14.0 + random.nextDouble() * 6.0;
                double cellX = minX + col * (cellWidth + gapX);
                double cellY = minY + row * (cellHeight + gapY);
                double x = cellX + random.nextDouble() * (cellWidth - width);
                double y = cellY + random.nextDouble() * (cellHeight - height);
                areas.add(rectangle(MapScene.Kind.HOUSE, x, y, width, height));
            }
        }
    }

    private static void addFog(List<MapScene.Area> areas) {
        // Unvisited bottom-right and bottom-left corners.
        areas.add(polygon(MapScene.Kind.FOG,
                11980.0, MAX_Y,
                MAX_X, MAX_Y,
                MAX_X, 10655.0,
                12285.0, 10675.0,
                12195.0, 10770.0,
                12135.0, 10905.0,
                12035.0, 10955.0));
        areas.add(polygon(MapScene.Kind.FOG,
                MIN_X, MAX_Y,
                9045.0, MAX_Y,
                9030.0, 10925.0,
                8950.0, 10875.0,
                8845.0, 10905.0,
                MIN_X, 10930.0));

        // Unvisited top-right corner.
        areas.add(polygon(MapScene.Kind.FOG,
                12140.0, MIN_Y,
                MAX_X, MIN_Y,
                MAX_X, 8935.0,
                12310.0, 8890.0,
                12260.0, 8735.0,
                12175.0, 8685.0));
    }

    private static void addBlockRect(List<MapScene.Area> areas, MapScene.Kind kind, int col, int row,
            double offsetX, double offsetY, double width, double height) {
        double x = ROAD_X[col] + BLOCK_MARGIN + offsetX;
        double y = ROAD_Y[row] + BLOCK_MARGIN + offsetY;
        areas.add(rectangle(kind, x, y, width, height));
    }

    private static MapScene.Area rectangle(MapScene.Kind kind, double x, double y,
            double width, double height) {
        return new MapScene.Area(kind, List.of(
                new MapScene.Point(x, y),
                new MapScene.Point(x + width, y),
                new MapScene.Point(x + width, y + height),
                new MapScene.Point(x, y + height)));
    }

    private static MapScene.Area chamferedRectangle(MapScene.Kind kind, double minX, double minY,
            double maxX, double maxY, double chamfer) {
        return new MapScene.Area(kind, List.of(
                new MapScene.Point(minX + chamfer, minY),
                new MapScene.Point(maxX - chamfer, minY),
                new MapScene.Point(maxX, minY + chamfer),
                new MapScene.Point(maxX, maxY - chamfer),
                new MapScene.Point(maxX - chamfer, maxY),
                new MapScene.Point(minX + chamfer, maxY),
                new MapScene.Point(minX, maxY - chamfer),
                new MapScene.Point(minX, minY + chamfer)));
    }

    private static MapScene.Area polygon(MapScene.Kind kind, double... coordinates) {
        List<MapScene.Point> points = new ArrayList<>(coordinates.length / 2);
        for (int i = 0; i < coordinates.length; i += 2) {
            points.add(new MapScene.Point(coordinates[i], coordinates[i + 1]));
        }
        return new MapScene.Area(kind, points);
    }

    private static List<MapScene.Road> createRoads() {
        List<MapScene.Road> roads = new ArrayList<>();
        addEastWestRoads(roads);
        addNorthSouthRoads(roads);
        addOuterRoads(roads);
        addRuralRoads(roads);
        return roads;
    }

    private static void addEastWestRoads(List<MapScene.Road> roads) {
        for (int row = 0; row < EAST_WEST_NAMES.length; row++) {
            double y = ROAD_Y[row];
            List<MapScene.Point> points = new ArrayList<>();
            if (row == 2) {
                points.add(new MapScene.Point(8830.0, y));
                points.add(new MapScene.Point(WEST_OUTER_X, y));
            } else if (row == 0) {
                points.add(new MapScene.Point(WEST_OUTER_X, y));
            }
            for (double x : ROAD_X) {
                points.add(new MapScene.Point(x, y));
            }
            if (row == 2) {
                points.add(new MapScene.Point(EAST_OUTER_X, y));
                points.add(new MapScene.Point(12370.0, y));
            } else if (row == 0) {
                points.add(new MapScene.Point(EAST_OUTER_X, y));
            }
            roads.add(new MapScene.Road(EAST_WEST_NAMES[row], row == 2, points));
        }
    }

    private static void addNorthSouthRoads(List<MapScene.Road> roads) {
        for (int col = 0; col < NORTH_SOUTH_NAMES.length; col++) {
            double x = ROAD_X[col];
            boolean arterial = col == 5;
            List<MapScene.Point> points = new ArrayList<>();
            if (arterial) {
                points.add(new MapScene.Point(x, 8580.0));
                points.add(new MapScene.Point(x, 8800.0));
                points.add(new MapScene.Point(x, ORCHARD_JUNCTION_Y));
                points.add(new MapScene.Point(x, 9300.0));
                points.add(new MapScene.Point(x, riverCenterY(x)));
            }
            for (double y : ROAD_Y) {
                points.add(new MapScene.Point(x, y));
            }
            if (arterial) {
                points.add(new MapScene.Point(x, SOUTH_OUTER_Y));
                points.add(new MapScene.Point(x, QUARRY_JUNCTION_Y));
                points.add(new MapScene.Point(x, 10955.0));
            }
            roads.add(new MapScene.Road(NORTH_SOUTH_NAMES[col], arterial, points));
        }
    }

    private static void addOuterRoads(List<MapScene.Road> roads) {
        roads.add(new MapScene.Road("West Outer Rd", false, List.of(
                new MapScene.Point(WEST_OUTER_X, ROAD_Y[0]),
                new MapScene.Point(WEST_OUTER_X, ROAD_Y[2]),
                new MapScene.Point(WEST_OUTER_X, SOUTH_OUTER_Y))));
        roads.add(new MapScene.Road("East Outer Rd", false, List.of(
                new MapScene.Point(EAST_OUTER_X, ROAD_Y[0]),
                new MapScene.Point(EAST_OUTER_X, ROAD_Y[2]),
                new MapScene.Point(EAST_OUTER_X, SOUTH_OUTER_Y))));
        roads.add(new MapScene.Road("South Outer Rd", false, List.of(
                new MapScene.Point(WEST_OUTER_X, SOUTH_OUTER_Y),
                new MapScene.Point(CENTER_X, SOUTH_OUTER_Y),
                new MapScene.Point(EAST_OUTER_X, SOUTH_OUTER_Y))));
    }

    private static void addRuralRoads(List<MapScene.Road> roads) {
        roads.add(new MapScene.Road("Orchard Ln", false, List.of(
                new MapScene.Point(CENTER_X, ORCHARD_JUNCTION_Y),
                new MapScene.Point(10500.0, 9055.0),
                new MapScene.Point(10390.0, 9020.0),
                new MapScene.Point(10285.0, 9065.0),
                new MapScene.Point(10175.0, 9035.0),
                new MapScene.Point(10065.0, 9080.0),
                new MapScene.Point(9950.0, 9050.0),
                new MapScene.Point(9840.0, 9085.0),
                new MapScene.Point(9725.0, 9035.0),
                new MapScene.Point(9650.0, 8955.0),
                new MapScene.Point(9585.0, 8905.0),
                new MapScene.Point(9560.0, 8870.0))));
        roads.add(new MapScene.Road("Quarry Rd", false, List.of(
                new MapScene.Point(CENTER_X, QUARRY_JUNCTION_Y),
                new MapScene.Point(10685.0, 10590.0),
                new MapScene.Point(10775.0, 10578.0),
                new MapScene.Point(10855.0, 10640.0),
                new MapScene.Point(10955.0, 10650.0),
                new MapScene.Point(11035.0, 10715.0),
                new MapScene.Point(11130.0, 10700.0),
                new MapScene.Point(11215.0, 10760.0),
                new MapScene.Point(11310.0, 10742.0),
                new MapScene.Point(11390.0, 10795.0),
                new MapScene.Point(11480.0, 10788.0),
                new MapScene.Point(11562.0, 10838.0))));
    }

    private static List<MapScene.Place> createPlaces() {
        return List.of(
                new MapScene.Place("Clinic", MapScene.Kind.CIVIC, new MapScene.Point(10742.5, 9834.0)),
                new MapScene.Place("Gas Station", MapScene.Kind.SHOP, new MapScene.Point(10924.0, 9830.0)),
                new MapScene.Place("Market", MapScene.Kind.SHOP, new MapScene.Point(10633.0, 9745.0)),
                new MapScene.Place("Warehouse", MapScene.Kind.INDUSTRY, new MapScene.Point(10352.0, 10264.0)),
                new MapScene.Place("Riverside Park", MapScene.Kind.PARK, new MapScene.Point(10400.0, 9570.0)),
                new MapScene.Place("Town Hall", MapScene.Kind.CIVIC, new MapScene.Point(10552.5, 9750.0)),
                new MapScene.Place("School", MapScene.Kind.CIVIC, new MapScene.Point(10837.5, 9830.5)),
                new MapScene.Place("Diner", MapScene.Kind.SHOP, new MapScene.Point(10535.0, 9829.0)),
                new MapScene.Place("Hilltop Farm", MapScene.Kind.HOUSE, new MapScene.Point(9517.0, 8844.0)),
                new MapScene.Place("Quarry", MapScene.Kind.INDUSTRY, new MapScene.Point(11640.0, 10855.0)));
    }

    private static List<MapScene.Person> createPeople() {
        return List.of(
                new MapScene.Person("You", new MapScene.Point(CENTER_X, CENTER_Y), -Math.PI / 4.0, true),
                new MapScene.Person("Maya Chen", new MapScene.Point(10545.0, 9800.0), 0.0, false),
                new MapScene.Person("Luis Ortega", new MapScene.Point(CENTER_X, ROAD_Y[1]), Math.PI / 2.0, false));
    }
}
