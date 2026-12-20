package io.github.brov3r.bettermap.map;

/**
 * Filtered fog coverage in world space. Only the explored side of an edge can be softened.
 */
final class FogMask {
    private static final int[] EDGE = {255, 104, 0, 0, 104, 255};
    private static final int SIDE = EDGE.length;
    private static final int LIMIT = 128;

    private final int width;
    private final int height;
    private final byte[] coverage;

    private FogMask(int columns, int rows) {
        width = columns * SIDE;
        height = rows * SIDE;
        coverage = new byte[width * height];
    }

    static FogMask create(WorldFog fog) {
        int columns = (fog.right() - fog.left()) / WorldFog.BLOCK_SIZE;
        int rows = (fog.bottom() - fog.top()) / WorldFog.BLOCK_SIZE;
        if (columns > LIMIT || rows > LIMIT) {
            return null;
        }
        FogMask mask = new FogMask(columns, rows);
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                mask.block(fog, col, row);
            }
        }
        return mask;
    }

    private void block(WorldFog fog, int col, int row) {
        int base = fog.opacity(col, row);
        int start = (row * width + col) * SIDE;
        for (int y = 0; y < SIDE; y++) {
            int nearRow = row + (y < SIDE / 2 ? -1 : 1);
            int vertical = Math.max(0, fog.opacity(col, nearRow) - base) * EDGE[y];
            for (int x = 0; x < SIDE; x++) {
                int alpha = base;
                if (base < 255) {
                    int nearCol = col + (x < SIDE / 2 ? -1 : 1);
                    int horizontal = (fog.opacity(nearCol, row) - base) * EDGE[x];
                    int corner = (fog.opacity(nearCol, nearRow) - base) * EDGE[x] * EDGE[y] / 255;
                    alpha += Math.max(vertical, Math.max(horizontal, corner)) / 255;
                }
                coverage[start + y * width + x] = (byte) alpha;
            }
        }
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    int opacity(int index) {
        return coverage[index] & 255;
    }

    int fadeOpacity(int index, FogMask previous) {
        int old = previous.opacity(index);
        int current = opacity(index);
        // Composite only the disappearing portion, keeping unchanged translucent areas stable.
        return old > current ? (old - current) * 255 / (255 - current) : 0;
    }
}
