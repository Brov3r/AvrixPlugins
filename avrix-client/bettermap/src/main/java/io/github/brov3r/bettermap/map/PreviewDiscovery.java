package io.github.brov3r.bettermap.map;

import java.util.ArrayList;
import java.util.List;

/**
 * Models preview map-item discovery with block-aligned hidden rectangles and cached reveal bands.
 */
final class PreviewDiscovery {
    private static final int BLOCK_SIZE = 32;
    private static final byte UNKNOWN = 0;
    private static final byte KNOWN = 1;
    private static final byte VISITED = 2;
    private static final int TOWN_X = 10816;
    private static final int TOWN_Y = 9760;
    private static final int TOWN_WIDTH = 192;
    private static final int TOWN_HEIGHT = 160;
    private static final int STASH_X = 10304;
    private static final int STASH_Y = 10208;
    private static final int STASH_WIDTH = 128;
    private static final int STASH_HEIGHT = 96;

    private final MapState townMap;
    private final MapState stashMap;
    private List<Band> bands;

    /**
     * Immutable rectangular discovery band.
     *
     * @param x left map coordinate of the band
     * @param y top map coordinate of the band
     * @param width band width in map units
     * @param height band height in map units
     * @param known false for unknown blocks, true for known unvisited blocks
     */
    record Band(int x, int y, int width, int height, boolean known) {
    }

    /**
     * Creates unread preview discovery state with the town top-left block already visited.
     */
    PreviewDiscovery() {
        this.townMap = new MapState(TOWN_X, TOWN_Y, TOWN_WIDTH, TOWN_HEIGHT);
        this.townMap.states[0][0] = VISITED;
        this.stashMap = new MapState(STASH_X, STASH_Y, STASH_WIDTH, STASH_HEIGHT);
        this.bands = buildBands();
    }

    /**
     * Returns the cached immutable snapshot of discovery bands.
     *
     * @return unmodifiable list of current bands
     */
    List<Band> bands() {
        return bands;
    }

    /**
     * Reports whether the selected preview map item has been read.
     *
     * @param stash true for the stash map, false for the town map
     * @return true when the selected map item was read
     */
    boolean mapRead(boolean stash) {
        return select(stash).read;
    }

    /**
     * Marks all non-visited blocks of the selected preview map item as known.
     *
     * @param stash true for the stash map, false for the town map
     */
    void read(boolean stash) {
        if (select(stash).markRead()) {
            bands = buildBands();
        }
    }

    /**
     * Reports whether a world point lies in an unknown discovery block.
     *
     * @param x horizontal world coordinate
     * @param y vertical world coordinate
     * @return true when either map discovery rectangle hides the point
     */
    boolean hidden(double x, double y) {
        return townMap.hidden(x, y) || stashMap.hidden(x, y);
    }

    /**
     * Returns the horizontal center of the selected preview map rectangle.
     *
     * @param stash true for the stash map, false for the town map
     * @return rectangle center X coordinate
     */
    double centerX(boolean stash) {
        MapState map = select(stash);
        return map.x + map.width / 2.0;
    }

    /**
     * Returns the vertical center of the selected preview map rectangle.
     *
     * @param stash true for the stash map, false for the town map
     * @return rectangle center Y coordinate
     */
    double centerY(boolean stash) {
        MapState map = select(stash);
        return map.y + map.height / 2.0;
    }

    private MapState select(boolean stash) {
        return stash ? stashMap : townMap;
    }

    private List<Band> buildBands() {
        List<Band> snapshot = new ArrayList<>();
        appendBands(townMap, snapshot);
        appendBands(stashMap, snapshot);
        return List.copyOf(snapshot);
    }

    private static void appendBands(MapState map, List<Band> snapshot) {
        for (int row = 0; row < map.rows; row++) {
            int column = 0;
            while (column < map.columns) {
                byte state = map.states[row][column];
                if (state == VISITED) {
                    column++;
                    continue;
                }
                int start = column;
                while (column < map.columns && map.states[row][column] == state) {
                    column++;
                }
                snapshot.add(new Band(
                        map.x + start * BLOCK_SIZE,
                        map.y + row * BLOCK_SIZE,
                        (column - start) * BLOCK_SIZE,
                        BLOCK_SIZE,
                        state == KNOWN));
            }
        }
    }

    private static final class MapState {
        private final int x;
        private final int y;
        private final int width;
        private final int height;
        private final int rows;
        private final int columns;
        private final byte[][] states;
        private boolean read;

        private MapState(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.rows = height / BLOCK_SIZE;
            this.columns = width / BLOCK_SIZE;
            this.states = new byte[rows][columns];
        }

        private boolean markRead() {
            if (read) {
                return false;
            }
            read = true;
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    if (states[row][column] == UNKNOWN) {
                        states[row][column] = KNOWN;
                    }
                }
            }
            return true;
        }

        private boolean hidden(double pointX, double pointY) {
            if (pointX < x || pointX >= x + width || pointY < y || pointY >= y + height) {
                return false;
            }
            int column = (int) ((pointX - x) / BLOCK_SIZE);
            int row = (int) ((pointY - y) / BLOCK_SIZE);
            return states[row][column] == UNKNOWN;
        }
    }
}
